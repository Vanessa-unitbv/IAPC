package com.edupulse.retrievalpre.filter;

import com.edupulse.ragcommon.ChunkMetadata;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder.Op;

import java.util.stream.Collectors;

/**
 * Turns a validated {@link MetadataFilter} into a Spring AI filter expression, built with
 * {@link FilterExpressionBuilder} from typed values (never by concatenating strings). The vector store converts it
 * to its own query language and escapes the values.
 *
 * <p>Standard flow: unless the request selects a version itself ({@code version} or {@code is_latest}), only the
 * latest version of each document is searched (the default of {@code VersionSelector} in rag-common). A request
 * without a filter ({@code null}) gets just that rule.
 */
public final class FilterExpressionMapper {

    private FilterExpressionMapper() {
    }

    public static Filter.Expression toExpression(MetadataFilter filter) {
        FilterExpressionBuilder b = new FilterExpressionBuilder();
        Op latestOnly = b.eq(ChunkMetadata.IS_LATEST, true);
        if (filter == null) {
            return latestOnly.build();
        }
        Op combined = null;
        for (FilterCondition condition : filter.conditions()) {
            Op op = toOp(b, condition);
            combined = combined == null ? op
                    : filter.match() == MetadataFilter.Match.ALL ? b.and(combined, op) : b.or(combined, op);
        }
        if (filter.selectsVersion()) {
            return combined.build();
        }
        // group: without parentheses "a OR b AND latest" would mean "a OR (b AND latest)"
        return b.and(b.group(combined), latestOnly).build();
    }

    private static Op toOp(FilterExpressionBuilder b, FilterCondition c) {
        String key = c.field().key();
        return switch (c.operator()) {
            case EQ -> b.eq(key, c.value());
            case NE -> b.ne(key, c.value());
            case GT -> b.gt(key, c.value());
            case GTE -> b.gte(key, c.value());
            case LT -> b.lt(key, c.value());
            case LTE -> b.lte(key, c.value());
            case IN -> b.in(key, c.values());
            case NIN -> b.nin(key, c.values());
        };
    }

    /** Human-readable form of the filter that {@link #toExpression} applies, returned with the results. */
    public static String describe(MetadataFilter filter) {
        String latest = ChunkMetadata.IS_LATEST + " == true";
        if (filter == null) {
            return latest;
        }
        String joined = filter.conditions().stream()
                .map(FilterExpressionMapper::describe)
                .collect(Collectors.joining(" " + filter.match().operator() + " "));
        if (filter.selectsVersion()) {
            return joined;
        }
        return (filter.conditions().size() > 1 ? "(" + joined + ")" : joined) + " AND " + latest;
    }

    private static String describe(FilterCondition c) {
        String value = c.operator().takesList()
                ? c.values().stream().map(FilterExpressionMapper::literal).collect(Collectors.joining(", ", "[", "]"))
                : literal(c.value());
        return c.field().key() + " " + c.operator().symbol() + " " + value;
    }

    private static String literal(Object value) {
        return value instanceof String s ? "'" + s.replace("'", "\\'") + "'" : String.valueOf(value);
    }
}
