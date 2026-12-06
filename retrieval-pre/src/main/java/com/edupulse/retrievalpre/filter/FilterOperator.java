package com.edupulse.retrievalpre.filter;

import java.util.Arrays;
import java.util.Optional;

/**
 * The operators a filter may use. In the URL the operator is a suffix of the field name:
 * {@code page_gte=3}; a field without a suffix means {@link #EQ} ({@code source_type=static}).
 */
public enum FilterOperator {
    EQ("eq", "=="),
    NE("ne", "!="),
    GT("gt", ">"),
    GTE("gte", ">="),
    LT("lt", "<"),
    LTE("lte", "<="),
    /** Any of a comma-separated list: {@code doc_id_in=a.pdf,b.pdf}. */
    IN("in", "IN"),
    /** None of a comma-separated list. */
    NIN("nin", "NOT IN");

    private final String suffix;
    private final String symbol;

    FilterOperator(String suffix, String symbol) {
        this.suffix = suffix;
        this.symbol = symbol;
    }

    /** The name used in the URL, e.g. {@code gte}. */
    public String suffix() {
        return suffix;
    }

    /** Readable symbol, used to describe the applied filter. */
    public String symbol() {
        return symbol;
    }

    public boolean takesList() {
        return this == IN || this == NIN;
    }

    public static Optional<FilterOperator> fromSuffix(String suffix) {
        return Arrays.stream(values()).filter(op -> op.suffix.equals(suffix)).findFirst();
    }
}
