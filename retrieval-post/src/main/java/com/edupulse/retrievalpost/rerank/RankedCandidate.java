package com.edupulse.retrievalpost.rerank;

import com.edupulse.retrievalpost.candidate.Candidate;

/**
 * A candidate in its final position.
 *
 * @param originalRank 1-based position in the vector-search order (before reranking)
 * @param rerankScore  cross-encoder score, or {@code null} when reranking was not applied
 */
public record RankedCandidate(Candidate candidate, int originalRank, Double rerankScore) {
}
