package com.edupulse.retrievalpost.candidate;

import java.util.List;
import java.util.Map;

/** Where the candidates come from: the vector search of retrieval-pre (Story 3), or a fake in tests. */
@FunctionalInterface
public interface CandidateSource {

    /**
     * @param query   the user's question (retrieval-pre normalizes it)
     * @param count   how many candidates to return, best first (the wide top-N that the reranker narrows down)
     * @param filters Story 3 metadata filters, passed through unchanged (for example {@code source_type=static})
     */
    List<Candidate> search(String query, int count, Map<String, List<String>> filters);
}
