package com.edupulse.retrievalpost.stitch;

import com.edupulse.ragcommon.ChunkMetadata;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads neighbor chunks straight from vector_store (read-only). The WHERE clause pins doc_id and version, so a
 * neighbor can never come from another document or another version of the same document.
 */
public class JdbcChunkSource implements ChunkSource {

    /** chunk_index and version are stored as JSON numbers; {@code ->>} returns them as text. */
    private static final String SQL = """
            SELECT content,
                   metadata->>'chunk_index' AS chunk_index,
                   metadata->>'page'        AS page,
                   metadata->>'page_end'    AS page_end,
                   metadata->>'source'      AS source,
                   metadata->>'source_type' AS source_type,
                   metadata->>'title'       AS title
            FROM vector_store
            WHERE metadata->>'doc_id' = ?
              AND metadata->>'version' = ?
              AND (metadata->>'chunk_index')::int BETWEEN ? AND ?
            ORDER BY (metadata->>'chunk_index')::int
            """;

    private final JdbcTemplate jdbc;

    public JdbcChunkSource(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<StoredChunk> chunks(String docId, int version, int fromIndex, int toIndex) {
        return jdbc.query(SQL, (rs, row) -> {
            Map<String, Object> fields = new LinkedHashMap<>();
            putIfPresent(fields, ChunkMetadata.PAGE, rs.getString("page"));
            putIfPresent(fields, ChunkMetadata.PAGE_END, rs.getString("page_end"));
            putIfPresent(fields, ChunkMetadata.SOURCE, rs.getString("source"));
            putIfPresent(fields, ChunkMetadata.SOURCE_TYPE, rs.getString("source_type"));
            putIfPresent(fields, ChunkMetadata.TITLE, rs.getString("title"));
            return new StoredChunk(docId, version, Integer.parseInt(rs.getString("chunk_index")),
                    rs.getString("content"), fields);
        }, docId, String.valueOf(version), fromIndex, toIndex);
    }

    private static void putIfPresent(Map<String, Object> fields, String key, String value) {
        if (value != null && !value.isBlank()) {
            fields.put(key, value);
        }
    }
}
