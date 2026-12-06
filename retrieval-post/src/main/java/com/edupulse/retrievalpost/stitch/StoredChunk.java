package com.edupulse.retrievalpost.stitch;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A chunk read from vector_store to be stitched next to a hit.
 *
 * @param fields page, page_end, source, source_type and title, when the chunk has them
 */
public record StoredChunk(String docId, int version, int chunkIndex, String text, Map<String, Object> fields) {

    public StoredChunk {
        text = text == null ? "" : text;
        fields = fields == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(fields));
    }
}
