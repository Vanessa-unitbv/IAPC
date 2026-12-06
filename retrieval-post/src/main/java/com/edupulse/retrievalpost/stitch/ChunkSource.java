package com.edupulse.retrievalpost.stitch;

import java.util.List;

/** Reads the chunks around a hit: vector_store in production, a map in tests. */
@FunctionalInterface
public interface ChunkSource {

    /**
     * Chunks of exactly this document and version whose chunk_index is between {@code fromIndex} and
     * {@code toIndex} (both inclusive), in any order. Chunks of other documents or versions are never returned,
     * which is what keeps stitching inside document boundaries.
     */
    List<StoredChunk> chunks(String docId, int version, int fromIndex, int toIndex);
}
