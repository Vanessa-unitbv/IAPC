package com.edupulse.retrievalpost.rerank;

/** The reranker could not score the candidates; the pipeline then keeps the vector-search order. */
public class RerankException extends RuntimeException {

    public RerankException(String message) {
        super(message);
    }

    public RerankException(String message, Throwable cause) {
        super(message, cause);
    }
}
