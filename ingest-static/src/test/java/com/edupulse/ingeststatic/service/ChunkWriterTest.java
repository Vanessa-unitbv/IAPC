package com.edupulse.ingeststatic.service;

import com.edupulse.ingeststatic.service.ChunkWriter.StoredState;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The version rule, without a database. The writes themselves are covered by ChunkWriterUpdateIntegrationTest. */
class ChunkWriterTest {

    @Test
    void newDocumentStartsAtVersionOne() {
        assertEquals(1, ChunkWriter.nextVersion(null, "checksum"));
    }

    @Test
    void changedFileGetsTheNextVersion() {
        assertEquals(2, ChunkWriter.nextVersion(new StoredState("fp-old", "checksum-old", 1), "checksum-new"));
        assertEquals(8, ChunkWriter.nextVersion(new StoredState("fp-old", "checksum-old", 7), "checksum-new"));
    }

    @Test
    void sameFileReindexedForNewSettingsKeepsItsVersion() {
        assertEquals(3, ChunkWriter.nextVersion(new StoredState("fp-old-settings", "checksum", 3), "checksum"));
    }

    @Test
    void chunksStoredBeforeChecksumsExistedCountAsChanged() {
        assertEquals(2, ChunkWriter.nextVersion(new StoredState("fp", null, 1), "checksum"));
    }
}
