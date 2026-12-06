package com.edupulse.retrievalpost.stitch;

import java.util.List;

/**
 * Consecutive chunks of one document version, merged into a single passage for the prompt.
 *
 * @param chunkFrom first chunk_index in the block
 * @param chunkTo   last chunk_index in the block (equal to chunkFrom for a single chunk)
 * @param pageStart first page, or {@code null} for sources without pages
 * @param pageEnd   last page, or {@code null}
 * @param hitRanks  ranks (1-based, after reranking) of the retrieved chunks inside this block; the other chunks are
 *                  neighbors added for context
 * @param tokens    tokens of {@link #text()} (cl100k_base), counted against the token budget
 */
public record ContextBlock(String docId, int version, String source, String sourceType, String title,
                           int chunkFrom, int chunkTo, Integer pageStart, Integer pageEnd,
                           List<Integer> hitRanks, int tokens, String text) {

    public ContextBlock {
        hitRanks = List.copyOf(hitRanks);
    }

    /** Best (lowest) hit rank in the block; blocks are ordered by it. */
    public int bestRank() {
        return hitRanks.stream().mapToInt(Integer::intValue).min().orElse(Integer.MAX_VALUE);
    }
}
