package com.edupulse.ingeststatic.service;

import com.edupulse.ragcommon.ChunkMetadata;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@SpringBootTest(properties = {
        "spring.ai.openai.api-key=integration-test-key",
        "eureka.client.enabled=false"
})
@EnabledIfEnvironmentVariable(named = "RUN_INTEGRATION_TESTS", matches = "true")
class ChunkWriterUpdateIntegrationTest {

    private static final String OLD_FINGERPRINT = "old-fingerprint";
    private static final String NEW_FINGERPRINT = "new-fingerprint";
    private static final String OLD_CHECKSUM = "old-checksum";
    private static final String NEW_CHECKSUM = "new-checksum";

    @Autowired
    private ChunkWriter chunkWriter;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private VectorStore vectorStore;

    private String docId;

    @BeforeEach
    void setUp() {
        docId = "task2-update-test-" + UUID.randomUUID();
        doAnswer(invocation -> {
            List<Document> documents = invocation.getArgument(0);
            for (Document document : documents) {
                insertChunk(document);
            }
            return null;
        }).when(vectorStore).add(anyList());
    }

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM vector_store WHERE metadata->>'doc_id' = ?", docId);
    }

    @Test
    void firstIngestionIsStoredAsVersionOne() {
        ChunkWriter.Outcome outcome = chunkWriter.replace(docId, NEW_FINGERPRINT, NEW_CHECKSUM, List.of(
                chunk(0, NEW_FINGERPRINT, "first chunk"),
                chunk(1, NEW_FINGERPRINT, "second chunk")));

        assertEquals(new ChunkWriter.Outcome(ChunkWriter.Result.INGESTED, 1), outcome);
        assertEquals(2, chunkCount());
        assertEquals(List.of(1), storedVersions());
    }

    @Test
    void updateReplacesOldChunksWithTheExpectedChunkCount() throws JsonProcessingException {
        insertOldChunks();
        List<Document> replacement = List.of(
                chunk(0, NEW_FINGERPRINT, "new chunk zero"),
                chunk(1, NEW_FINGERPRINT, "new chunk one"),
                chunk(2, NEW_FINGERPRINT, "new chunk two"));

        ChunkWriter.Outcome outcome = chunkWriter.replace(docId, NEW_FINGERPRINT, NEW_CHECKSUM, replacement);

        assertEquals(ChunkWriter.Result.UPDATED, outcome.result());
        assertEquals(3, chunkCount());
        assertEquals(List.of("new chunk zero", "new chunk one", "new chunk two"), storedContents());
    }

    @Test
    void changedFileIsStoredAsTheNextVersion() throws JsonProcessingException {
        insertOldChunks();

        ChunkWriter.Outcome outcome = chunkWriter.replace(docId, NEW_FINGERPRINT, NEW_CHECKSUM, List.of(
                chunk(0, NEW_FINGERPRINT, "changed chunk zero"),
                chunk(1, NEW_FINGERPRINT, "changed chunk one")));

        assertEquals(new ChunkWriter.Outcome(ChunkWriter.Result.UPDATED, 2), outcome);
        assertEquals(List.of(2), storedVersions());
        assertEquals(List.of(NEW_CHECKSUM), storedChecksums());

        // a second change of the same document goes on counting
        ChunkWriter.Outcome next = chunkWriter.replace(docId, "third-fingerprint", "third-checksum",
                List.of(chunk(0, "third-fingerprint", "third content")));
        assertEquals(3, next.version());
        assertEquals(List.of(3), storedVersions());
        assertEquals(1, chunkCount());
    }

    @Test
    void sameFileReindexedForNewSettingsKeepsItsVersion() throws JsonProcessingException {
        insertChunk(chunk(0, OLD_FINGERPRINT, OLD_CHECKSUM, 4, "old chunk zero"));

        // same checksum, different fingerprint: e.g. CHUNK_SIZE changed
        ChunkWriter.Outcome outcome = chunkWriter.replace(docId, NEW_FINGERPRINT, OLD_CHECKSUM, List.of(
                chunk(0, NEW_FINGERPRINT, "re-split chunk zero"),
                chunk(1, NEW_FINGERPRINT, "re-split chunk one")));

        assertEquals(new ChunkWriter.Outcome(ChunkWriter.Result.UPDATED, 4), outcome);
        assertEquals(List.of(4), storedVersions());
        assertEquals(2, chunkCount());
    }

    @Test
    void unchangedFingerprintSkipsTheWriteAndKeepsTheExistingChunkCount() throws JsonProcessingException {
        insertOldChunks();

        ChunkWriter.Outcome outcome = chunkWriter.replace(
                docId,
                OLD_FINGERPRINT,
                OLD_CHECKSUM,
                List.of(chunk(0, OLD_FINGERPRINT, "should not be stored")));

        assertEquals(new ChunkWriter.Outcome(ChunkWriter.Result.UNCHANGED, 1), outcome);
        assertEquals(2, chunkCount());
        assertEquals(List.of(1), storedVersions());
        verify(vectorStore, never()).add(anyList());
    }

    @Test
    void failedInsertRollsBackTheDeleteAndAnyPartialInsert() throws JsonProcessingException {
        insertOldChunks();
        doAnswer(invocation -> {
            List<Document> documents = invocation.getArgument(0);
            insertChunk(documents.get(0));
            throw new IllegalStateException("simulated vector-store failure");
        }).when(vectorStore).add(anyList());

        assertThrows(IllegalStateException.class, () -> chunkWriter.replace(
                docId,
                NEW_FINGERPRINT,
                NEW_CHECKSUM,
                List.of(
                        chunk(0, NEW_FINGERPRINT, "partial new chunk"),
                        chunk(1, NEW_FINGERPRINT, "second new chunk"))));

        assertEquals(2, chunkCount());
        assertEquals(List.of("old chunk zero", "old chunk one"), storedContents());
        assertEquals(List.of(1), storedVersions());
        assertEquals(List.of(OLD_CHECKSUM), storedChecksums());
    }

    /** Version 1 of the document: two chunks. */
    private void insertOldChunks() throws JsonProcessingException {
        insertChunk(chunk(0, OLD_FINGERPRINT, OLD_CHECKSUM, 1, "old chunk zero"));
        insertChunk(chunk(1, OLD_FINGERPRINT, OLD_CHECKSUM, 1, "old chunk one"));
    }

    /** A chunk as the service hands it to ChunkWriter: without a version, which ChunkWriter adds. */
    private Document chunk(int index, String fingerprint, String content) {
        String checksum = NEW_FINGERPRINT.equals(fingerprint) ? NEW_CHECKSUM : OLD_CHECKSUM;
        return new Document(content, Map.of(
                ChunkMetadata.DOC_ID, docId,
                ChunkMetadata.CHUNK_INDEX, index,
                ChunkMetadata.CHECKSUM, checksum,
                ChunkMetadata.INGEST_FINGERPRINT, fingerprint));
    }

    /** A chunk as it is already stored, with its version. */
    private Document chunk(int index, String fingerprint, String checksum, int version, String content) {
        return new Document(content, Map.of(
                ChunkMetadata.DOC_ID, docId,
                ChunkMetadata.VERSION, version,
                ChunkMetadata.CHUNK_INDEX, index,
                ChunkMetadata.CHECKSUM, checksum,
                ChunkMetadata.INGEST_FINGERPRINT, fingerprint));
    }

    private void insertChunk(Document document) throws JsonProcessingException {
        jdbcTemplate.update(
                "INSERT INTO vector_store (content, metadata) VALUES (?, CAST(? AS json))",
                document.getText(),
                objectMapper.writeValueAsString(document.getMetadata()));
    }

    private int chunkCount() {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM vector_store WHERE metadata->>'doc_id' = ?",
                Integer.class,
                docId);
    }

    /** Distinct versions of the stored chunks: exactly one value when the document is consistent. */
    private List<Integer> storedVersions() {
        return jdbcTemplate.queryForList(
                "SELECT DISTINCT (metadata->>'version')::int FROM vector_store WHERE metadata->>'doc_id' = ?",
                Integer.class,
                docId);
    }

    private List<String> storedChecksums() {
        return jdbcTemplate.queryForList(
                "SELECT DISTINCT metadata->>'checksum' FROM vector_store WHERE metadata->>'doc_id' = ?",
                String.class,
                docId);
    }

    private List<String> storedContents() {
        return jdbcTemplate.queryForList(
                "SELECT content FROM vector_store WHERE metadata->>'doc_id' = ? "
                        + "ORDER BY (metadata->>'chunk_index')::int",
                String.class,
                docId);
    }
}
