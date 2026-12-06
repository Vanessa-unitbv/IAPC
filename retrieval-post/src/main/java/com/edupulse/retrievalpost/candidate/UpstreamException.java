package com.edupulse.retrievalpost.candidate;

/**
 * A service this one depends on (retrieval-pre) failed or rejected the request.
 * {@code clientError} is true when it rejected our request as invalid (for example an unknown filter), so the caller
 * gets a 400 with its explanation instead of a 502.
 */
public class UpstreamException extends RuntimeException {

    private final boolean clientError;

    public UpstreamException(String message, boolean clientError, Throwable cause) {
        super(message, cause);
        this.clientError = clientError;
    }

    public boolean isClientError() {
        return clientError;
    }
}
