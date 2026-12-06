package com.edupulse.retrievalpre.filter;

import java.util.List;
import java.util.Objects;

/**
 * One validated condition: a whitelisted field, an operator allowed for it and typed values
 * ({@code String}, {@code Integer} or {@code Boolean}). {@code values} has one element except for IN / NIN.
 */
public record FilterCondition(FilterField field, FilterOperator operator, List<Object> values) {

    public FilterCondition {
        Objects.requireNonNull(field, "field");
        Objects.requireNonNull(operator, "operator");
        values = List.copyOf(values);
        if (!field.allows(operator)) {
            throw new IllegalArgumentException(operator.suffix() + " is not allowed on " + field.key());
        }
        if (values.isEmpty() || (!operator.takesList() && values.size() != 1)) {
            throw new IllegalArgumentException("wrong number of values for " + field.key() + "_" + operator.suffix());
        }
    }

    public static FilterCondition of(FilterField field, FilterOperator operator, Object... values) {
        return new FilterCondition(field, operator, List.of(values));
    }

    /** The single value of a non-list operator. */
    public Object value() {
        return values.get(0);
    }
}
