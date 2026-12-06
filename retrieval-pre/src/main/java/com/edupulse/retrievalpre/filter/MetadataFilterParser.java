package com.edupulse.retrievalpre.filter;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Turns URL query parameters into a validated {@link MetadataFilter}. Syntax:
 * <ul>
 *   <li>{@code field=value}: equality, e.g. {@code source_type=static};</li>
 *   <li>{@code field_op=value} with op in eq, ne, gt, gte, lt, lte: e.g. {@code page_gte=3};</li>
 *   <li>{@code field_in=a,b} / {@code field_nin=a,b}: any / none of a comma-separated list;</li>
 *   <li>{@code match=all} (default) combines the conditions with AND, {@code match=any} with OR.</li>
 * </ul>
 * Only {@link FilterField whitelisted fields} and the operators allowed for their type are accepted, and every
 * value is converted to its field's type. Anything else is collected and reported at once in an
 * {@link InvalidFilterException}, so a raw string never reaches the vector store.
 */
public final class MetadataFilterParser {

    /** Parameters that are not filters (search text, result count, AND/OR switch). */
    public static final Set<String> RESERVED = Set.of("q", "k", "match");

    static final int MAX_VALUE_LENGTH = 500;
    static final int MAX_LIST_SIZE = 50;
    static final int MAX_CONDITIONS = 20;

    private MetadataFilterParser() {
    }

    /**
     * @param params all query parameters of the request (reserved ones are ignored)
     * @return the filter, or {@code null} when the request has no filter parameter
     * @throws InvalidFilterException listing every problem found
     */
    public static MetadataFilter parse(Map<String, List<String>> params) {
        List<String> errors = new ArrayList<>();
        List<FilterCondition> conditions = new ArrayList<>();

        for (Map.Entry<String, List<String>> param : params.entrySet()) {
            String name = param.getKey();
            if (RESERVED.contains(name)) {
                continue;
            }
            Optional<Target> target = resolve(name, errors);
            if (target.isEmpty()) {
                continue;
            }
            List<String> raw = param.getValue() == null ? List.of() : param.getValue();
            if (raw.size() > 1) {
                errors.add("'" + name + "' is given " + raw.size() + " times; give it once"
                        + (target.get().field().allows(FilterOperator.IN)
                        ? " (for several values use " + target.get().field().key() + "_in=a,b)" : ""));
                continue;
            }
            convert(target.get(), name, raw.isEmpty() ? "" : raw.get(0), errors).ifPresent(conditions::add);
        }

        MetadataFilter.Match match = parseMatch(params.get("match"), errors);
        if (conditions.size() > MAX_CONDITIONS) {
            errors.add("at most " + MAX_CONDITIONS + " filter conditions are allowed");
        }
        if (!errors.isEmpty()) {
            throw new InvalidFilterException(errors);
        }
        return conditions.isEmpty() ? null : new MetadataFilter(conditions, match);
    }

    private record Target(FilterField field, FilterOperator operator) {
    }

    /** {@code page} -> (page, eq); {@code page_end_gte} -> (page_end, gte). Field names may contain '_'. */
    private static Optional<Target> resolve(String name, List<String> errors) {
        Optional<FilterField> exact = FilterField.fromKey(name);
        if (exact.isPresent()) {
            return Optional.of(new Target(exact.get(), FilterOperator.EQ));
        }
        int cut = name.lastIndexOf('_');
        if (cut > 0) {
            Optional<FilterField> field = FilterField.fromKey(name.substring(0, cut));
            if (field.isPresent()) {
                String suffix = name.substring(cut + 1);
                Optional<FilterOperator> operator = FilterOperator.fromSuffix(suffix);
                if (operator.isEmpty()) {
                    errors.add("unknown operator '" + suffix + "' in '" + name + "'; operators for "
                            + field.get().key() + ": " + suffixes(field.get()));
                    return Optional.empty();
                }
                if (!field.get().allows(operator.get())) {
                    errors.add("operator '" + suffix + "' is not allowed on '" + field.get().key() + "' ("
                            + field.get().type().name().toLowerCase(Locale.ROOT) + "); allowed: " + suffixes(field.get()));
                    return Optional.empty();
                }
                return Optional.of(new Target(field.get(), operator.get()));
            }
        }
        errors.add("unknown filter field '" + printable(name) + "'");
        return Optional.empty();
    }

    private static Optional<FilterCondition> convert(Target target, String name, String raw, List<String> errors) {
        List<String> parts = target.operator().takesList() ? List.of(raw.split(",", -1)) : List.of(raw);
        if (parts.size() > MAX_LIST_SIZE) {
            errors.add("'" + name + "' has " + parts.size() + " values; at most " + MAX_LIST_SIZE + " are allowed");
            return Optional.empty();
        }
        List<Object> values = new ArrayList<>(parts.size());
        int before = errors.size();
        for (String part : parts) {
            convertValue(target.field(), name, part.strip(), errors).ifPresent(values::add);
        }
        if (errors.size() > before) {
            return Optional.empty();
        }
        return Optional.of(new FilterCondition(target.field(), target.operator(), values));
    }

    private static Optional<Object> convertValue(FilterField field, String name, String value, List<String> errors) {
        if (value.isEmpty()) {
            errors.add("'" + name + "' has an empty value");
            return Optional.empty();
        }
        if (value.length() > MAX_VALUE_LENGTH) {
            errors.add("'" + name + "' value is longer than " + MAX_VALUE_LENGTH + " characters");
            return Optional.empty();
        }
        if (value.chars().anyMatch(Character::isISOControl)) {
            errors.add("'" + name + "' value contains control characters");
            return Optional.empty();
        }
        switch (field.type()) {
            case INTEGER -> {
                try {
                    return Optional.of(Integer.valueOf(value));
                } catch (NumberFormatException e) {
                    errors.add("'" + name + "' must be a whole number, got '" + printable(value) + "'");
                    return Optional.empty();
                }
            }
            case BOOLEAN -> {
                if (value.equals("true") || value.equals("false")) {
                    return Optional.of(Boolean.valueOf(value));
                }
                errors.add("'" + name + "' must be true or false, got '" + printable(value) + "'");
                return Optional.empty();
            }
            default -> {
                if (!field.allowedValues().isEmpty() && !field.allowedValues().contains(value)) {
                    errors.add("'" + name + "' must be one of " + field.allowedValues() + ", got '" + printable(value) + "'");
                    return Optional.empty();
                }
                return Optional.of(value);
            }
        }
    }

    private static MetadataFilter.Match parseMatch(List<String> raw, List<String> errors) {
        if (raw == null || raw.isEmpty()) {
            return MetadataFilter.Match.ALL;
        }
        if (raw.size() > 1) {
            errors.add("'match' is given " + raw.size() + " times; give it once");
            return MetadataFilter.Match.ALL;
        }
        return switch (raw.get(0).strip().toLowerCase(Locale.ROOT)) {
            case "all", "and" -> MetadataFilter.Match.ALL;
            case "any", "or" -> MetadataFilter.Match.ANY;
            default -> {
                errors.add("'match' must be 'all' (AND) or 'any' (OR), got '" + printable(raw.get(0)) + "'");
                yield MetadataFilter.Match.ALL;
            }
        };
    }

    private static List<String> suffixes(FilterField field) {
        return field.type().operators().stream().map(FilterOperator::suffix).toList();
    }

    /** Echoes user input in an error message: shortened, and without control characters. */
    private static String printable(String value) {
        String clean = value.replaceAll("\\p{Cntrl}", "?");
        return clean.length() > 60 ? clean.substring(0, 60) + "..." : clean;
    }

    /** Description of the whitelist, for the 400 answer and GET /retrieval/filters. */
    public static Map<String, Object> describeWhitelist() {
        Map<String, Object> fields = new LinkedHashMap<>();
        for (FilterField field : FilterField.values()) {
            Map<String, Object> spec = new LinkedHashMap<>();
            spec.put("type", field.type().name().toLowerCase(Locale.ROOT));
            spec.put("operators", suffixes(field));
            if (!field.allowedValues().isEmpty()) {
                spec.put("values", field.allowedValues());
            }
            fields.put(field.key(), spec);
        }
        Map<String, Object> whitelist = new LinkedHashMap<>();
        whitelist.put("valid_fields", fields);
        whitelist.put("syntax", List.of(
                "field=value (equals), e.g. source_type=static",
                "field_<op>=value with op in eq, ne, gt, gte, lt, lte, e.g. page_gte=3",
                "field_in=a,b / field_nin=a,b (any / none of a comma-separated list)",
                "match=all (default) combines the conditions with AND, match=any with OR",
                "without version or is_latest, only the latest version of each document is searched"));
        return whitelist;
    }
}
