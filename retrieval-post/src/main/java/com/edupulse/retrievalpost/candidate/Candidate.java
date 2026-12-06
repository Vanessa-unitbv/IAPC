package com.edupulse.retrievalpost.candidate;

import com.edupulse.ragcommon.ChunkMetadata;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One chunk returned by the vector search of retrieval-pre (Story 3), before reranking.
 *
 * @param docId      document id ({@code doc_id})
 * @param version    document version; neighbors are stitched only inside this version
 * @param chunkIndex position of the chunk in its document version, or -1 when unknown (no stitching then)
 * @param text       chunk text
 * @param score      cosine similarity from the vector search (0..1)
 * @param fields     the other metadata returned by the search (page, page_end, source, source_type, ...)
 */
public record Candidate(String docId, int version, int chunkIndex, String text, double score,
                        Map<String, Object> fields) {

    /** Metadata copied from a search result into {@link #fields()}. */
    static final List<String> COPIED_FIELDS = List.of(
            ChunkMetadata.PAGE, ChunkMetadata.PAGE_END, ChunkMetadata.SOURCE, ChunkMetadata.SOURCE_TYPE,
            ChunkMetadata.TITLE, ChunkMetadata.IS_LATEST);

    public Candidate {
        if (docId == null || docId.isBlank()) {
            throw new IllegalArgumentException("A candidate needs a doc_id");
        }
        text = text == null ? "" : text;
        fields = fields == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(fields));
    }

    /** Builds a candidate from one entry of the {@code results} array of GET /retrieval/search (retrieval-pre). */
    public static Candidate fromSearchResult(Map<String, Object> json) {
        Map<String, Object> fields = new LinkedHashMap<>();
        for (String key : COPIED_FIELDS) {
            Object value = json.get(key);
            if (value != null) {
                fields.put(key, value);
            }
        }
        return new Candidate(
                asString(json.get(ChunkMetadata.DOC_ID)),
                asInt(json.get(ChunkMetadata.VERSION), 1),
                asInt(json.get(ChunkMetadata.CHUNK_INDEX), -1),
                asString(json.get("text")),
                asDouble(json.get("score")),
                fields);
    }

    /** Page or other numeric field, or {@code null} when absent. */
    public Integer intField(String key) {
        Object value = fields.get(key);
        return value == null ? null : asInt(value, 0);
    }

    public String stringField(String key) {
        Object value = fields.get(key);
        return value == null ? null : value.toString();
    }

    static String asString(Object value) {
        return value == null ? null : value.toString();
    }

    static int asInt(Object value, int fallback) {
        if (value instanceof Number n) {
            return n.intValue();
        }
        if (value instanceof String s && !s.isBlank()) {
            try {
                return Integer.parseInt(s.strip());
            } catch (NumberFormatException e) {
                return fallback;
            }
        }
        return fallback;
    }

    static double asDouble(Object value) {
        if (value instanceof Number n) {
            return n.doubleValue();
        }
        if (value instanceof String s && !s.isBlank()) {
            try {
                return Double.parseDouble(s.strip());
            } catch (NumberFormatException e) {
                return 0.0;
            }
        }
        return 0.0;
    }
}
