package com.edupulse.retrievalpost.rerank;

import com.edupulse.retrievalpost.candidate.Candidate;

import java.util.List;

/**
 * Result of {@link RerankStep}.
 *
 * @param top            the top-k candidates in their final order
 * @param applied        true when the reranker's order was used; false when the vector-search order was kept
 * @param fallbackReason why the vector-search order was kept, or {@code null}
 * @param latencyMs      time spent in the reranker call (0 when it was not called)
 * @param candidateCount how many candidates were reranked (the wide top-N)
 */
public record RerankOutcome(List<RankedCandidate> top, boolean applied, String fallbackReason, long latencyMs,
                            int candidateCount) {

    public RerankOutcome {
        top = List.copyOf(top);
    }

    public List<Candidate> candidates() {
        return top.stream().map(RankedCandidate::candidate).toList();
    }
}
