package com.edupulse.retrievalpre.normalize;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Story 3, Task 2: normalizes the search text before it is embedded. The rules ({@link QueryRules#RULES}) run in a
 * fixed order and are precompiled. Normalization is idempotent: {@code normalize(normalize(q)) == normalize(q)}.
 *
 * <p>If the rules would leave nothing to search (e.g. "Please?"), the query keeps only the character cleanup
 * (Unicode, invisible and control characters, whitespace).
 *
 * <p>The original query is logged next to the normalized one, escaped so that it fits on one log line and cannot
 * forge log entries.
 */
@Component
public class QueryNormalizer {

    private static final Logger log = LoggerFactory.getLogger(QueryNormalizer.class);

    /** The rules that only clean characters; their result is the fallback when the text would become empty. */
    private static final int CLEANUP_RULES = 5;

    public NormalizedQuery normalize(String original) {
        NormalizedQuery result = apply(original);
        log.info("query normalized: original=\"{}\" normalized=\"{}\" rules={}",
                escape(result.original()), escape(result.normalized()), result.appliedRules());
        return result;
    }

    /** The normalization without logging. */
    public static NormalizedQuery apply(String original) {
        String query = original == null ? "" : original;
        List<String> applied = new ArrayList<>();
        String cleaned = null;
        for (int i = 0; i < QueryRules.RULES.size(); i++) {
            NormalizationRule rule = QueryRules.RULES.get(i);
            String next = rule.apply(query);
            if (!next.equals(query) && !applied.contains(rule.name())) {
                applied.add(rule.name());
            }
            query = next;
            if (i == CLEANUP_RULES - 1) {
                cleaned = query;
            }
        }
        if (query.isEmpty() && cleaned != null && !cleaned.isEmpty()) {
            // nothing but courtesy words: search the cleaned text rather than nothing
            applied.removeIf(name -> name.equals(QueryRules.STRIP_POLITE_PREFIXES.name())
                    || name.equals(QueryRules.STRIP_TRAILING.name()));
            query = cleaned;
        }
        return new NormalizedQuery(original == null ? "" : original, query, applied);
    }

    /** One-line, reversible form of user text for the log: quotes, backslashes and control characters escaped. */
    static String escape(String text) {
        StringBuilder sb = new StringBuilder(text.length() + 16);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '"' -> sb.append("\\\"");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (Character.isISOControl(c) || Character.getType(c) == Character.FORMAT
                            || c == ' ' || c == ' ') {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }
}
