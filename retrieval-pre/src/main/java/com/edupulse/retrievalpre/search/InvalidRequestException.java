package com.edupulse.retrievalpre.search;

/** A request parameter other than a filter ({@code q}, {@code k}) is missing or invalid. Answered with 400. */
public class InvalidRequestException extends RuntimeException {

    public InvalidRequestException(String message) {
        super(message);
    }
}
