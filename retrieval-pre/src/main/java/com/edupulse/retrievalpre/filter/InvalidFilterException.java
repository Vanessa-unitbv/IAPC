package com.edupulse.retrievalpre.filter;

import java.util.List;

/** The request's filter parameters are not valid. Answered with 400 and the list of valid fields. */
public class InvalidFilterException extends RuntimeException {

    private final List<String> errors;

    public InvalidFilterException(List<String> errors) {
        super(String.join("; ", errors));
        this.errors = List.copyOf(errors);
    }

    public List<String> errors() {
        return errors;
    }
}
