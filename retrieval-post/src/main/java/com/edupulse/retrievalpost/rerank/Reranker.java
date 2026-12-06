package com.edupulse.retrievalpost.rerank;

import java.util.List;

/** Scores how well each text answers the query (a cross-encoder reads the query and the text together). */
public interface Reranker {

    /**
     * @return one score per text, identified by its position in {@code texts}; a higher score means more relevant
     * @throws RerankException if the reranker is unavailable or answers with something unusable
     */
    List<RerankScore> rerank(String query, List<String> texts);

    /** Model and version actually served, for the status endpoint and the evaluation report. */
    default String describeModel() {
        return "unknown";
    }

    /** Relevance score of the text at position {@code index}. */
    record RerankScore(int index, double score) {
    }
}
