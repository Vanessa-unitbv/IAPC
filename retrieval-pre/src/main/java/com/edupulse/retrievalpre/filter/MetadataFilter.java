package com.edupulse.retrievalpre.filter;

import java.util.List;
import java.util.Objects;

/**
 * A validated metadata filter: conditions combined with AND ({@link Match#ALL}) or OR ({@link Match#ANY}).
 * It is built only by {@link MetadataFilterParser} (or by code), never from a raw string, and turned into a
 * vector-store filter by {@link FilterExpressionMapper}. A request without filters has no MetadataFilter at all
 * ({@code null}): the search then runs its standard flow.
 */
public record MetadataFilter(List<FilterCondition> conditions, Match match) {

    /** How the conditions are combined: {@code match=all} (AND, the default) or {@code match=any} (OR). */
    public enum Match {
        ALL("AND"),
        ANY("OR");

        private final String operator;

        Match(String operator) {
            this.operator = operator;
        }

        public String operator() {
            return operator;
        }
    }

    public MetadataFilter {
        conditions = List.copyOf(conditions);
        Objects.requireNonNull(match, "match");
        if (conditions.isEmpty()) {
            throw new IllegalArgumentException("a filter needs at least one condition; use null for no filter");
        }
    }

    public static MetadataFilter all(FilterCondition... conditions) {
        return new MetadataFilter(List.of(conditions), Match.ALL);
    }

    public static MetadataFilter any(FilterCondition... conditions) {
        return new MetadataFilter(List.of(conditions), Match.ANY);
    }

    /** True when the request chose the document version itself ({@code version} or {@code is_latest}). */
    public boolean selectsVersion() {
        return conditions.stream().anyMatch(c -> c.field() == FilterField.VERSION || c.field() == FilterField.IS_LATEST);
    }
}
