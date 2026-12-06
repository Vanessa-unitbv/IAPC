package com.edupulse.retrievalpost.web;

/** A request parameter is missing or out of range; answered with 400. */
public class InvalidRequestException extends RuntimeException {

    public InvalidRequestException(String message) {
        super(message);
    }
}
