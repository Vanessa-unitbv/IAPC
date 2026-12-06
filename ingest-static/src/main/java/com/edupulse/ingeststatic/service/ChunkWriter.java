package com.edupulse.ingeststatic.service;

import com.edupulse.ragcommon.ChunkMetadata;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Writes the chunks of one document inside a single database transaction.
 * It is a separate bean on purpose: {@code @Transactional} only works when the method is called
 * through the Spring proxy, which does not happen for calls inside the same class.
 *
 * <p>Requirement: the VectorStore must use the same DataSource as the JdbcTemplate (the default
 * Spring Boot setup), so that delete + insert share one transaction.
 */
@Component
public class ChunkWriter {

    private static final Logger log = LoggerFactory.getLogger(ChunkWriter.class);

    /** Outcome of a write attempt. */
    public enum Result { INGESTED, UPDATED, UNCHANGED }

    /** Another instance/request is already ingesting the same document. */
    public static class DocumentBusyException extends RuntimeException {
        public DocumentBusyException(String docId) {
            super("Document is being ingested by another request: " + docId);
        }
    }

    private final VectorStore vectorStore;
    private final JdbcTemplate jdbcTemplate;

    public ChunkWriter(VectorStore vectorStore, JdbcTemplate jdbcTemplate) {
        this.vectorStore = vectorStore;
        this.jdbcTemplate = jdbcTemplate;
    }

    /** What is stored now for one document: the values {@link #replace} needs to decide what to do. */
    public record StoredState(String fingerprint, String checksum, int version) { }

    /** Outcome of {@link #replace}: what happened and the version the stored chunks now have. */
    public record Outcome(Result result, int version) { }

    /**
     * Replaces all chunks of {@code docId} with {@code chunks} atomically. If anything fails, the transaction
     * rolls back and the previous chunks stay intact.
     *
     * <p>The version is decided here, under the per-document lock, and written into every chunk:
     * see {@link #nextVersion}.
     */
    @Transactional
    public Outcome replace(String docId, String fingerprint, String checksum, List<Document> chunks) {
        Boolean locked = jdbcTemplate.queryForObject(
                "SELECT pg_try_advisory_xact_lock(hashtext(?))", Boolean.class, docId);
        if (!Boolean.TRUE.equals(locked)) {
            throw new DocumentBusyException(docId);
        }

        // re-check under the lock: a concurrent request may have just ingested the same content
        StoredState existing = currentState(docId);
        if (existing != null && fingerprint.equals(existing.fingerprint())) {
            return new Outcome(Result.UNCHANGED, existing.version());
        }

        int version = nextVersion(existing, checksum);
        int deleted = jdbcTemplate.update("DELETE FROM vector_store WHERE metadata->>'doc_id' = ?", docId);
        vectorStore.add(withVersion(chunks, version));
        log.info("doc_id={}: deleted {} old chunks, stored {} new chunks as version {}",
                docId, deleted, chunks.size(), version);
        return new Outcome(existing == null ? Result.INGESTED : Result.UPDATED, version);
    }

    /**
     * Version of the chunks about to be stored. A new document starts at 1. A changed file (different checksum)
     * gets the next version. The same file re-indexed because the settings changed (chunk size, overlap,
     * embedding model, pipeline version, layout mode) keeps its version, since its content is the same.
     * This is the same rule as in ingest-dynamic.
     */
    static int nextVersion(StoredState existing, String checksum) {
        if (existing == null) {
            return 1;
        }
        return checksum.equals(existing.checksum()) ? existing.version() : existing.version() + 1;
    }

    private static List<Document> withVersion(List<Document> chunks, int version) {
        List<Document> stamped = new ArrayList<>(chunks.size());
        for (Document chunk : chunks) {
            Map<String, Object> metadata = new HashMap<>(chunk.getMetadata());
            metadata.put(ChunkMetadata.VERSION, version);
            stamped.add(new Document(chunk.getId(), chunk.getText(), metadata));
        }
        return stamped;
    }

    /** The stored state of {@code docId}, or null when it has no chunks (or the table does not exist yet). */
    public StoredState currentState(String docId) {
        try {
            List<StoredState> rows = jdbcTemplate.query(
                    "SELECT metadata->>'" + ChunkMetadata.INGEST_FINGERPRINT + "' AS fingerprint, "
                            + "metadata->>'" + ChunkMetadata.CHECKSUM + "' AS checksum, "
                            + "COALESCE((metadata->>'" + ChunkMetadata.VERSION + "')::int, 1) AS version "
                            + "FROM vector_store WHERE metadata->>'" + ChunkMetadata.DOC_ID + "' = ? LIMIT 1",
                    (rs, i) -> new StoredState(rs.getString("fingerprint"), rs.getString("checksum"), rs.getInt("version")),
                    docId);
            return rows.isEmpty() ? null : rows.get(0);
        } catch (Exception e) {
            // the table does not exist yet on a first run
            log.warn("Could not read the stored state of {}: {}", docId, e.getMessage());
            return null;
        }
    }
}
