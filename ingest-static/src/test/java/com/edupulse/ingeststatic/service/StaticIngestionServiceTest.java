package com.edupulse.ingeststatic.service;

import com.edupulse.ingeststatic.config.IngestProperties;
import com.edupulse.ragcommon.ChunkMetadata;
import com.edupulse.ragcommon.chunking.PdfTextExtractor;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.document.Document;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StaticIngestionServiceTest {

    private static final String DOC_ID = "policy.pdf";
    private static final String ORIGINAL = "Temporary high balances are protected up to EUR 500,000 for 12 months.";
    private static final String CHANGED = "Temporary high balances are protected up to EUR 600,000 for 12 months.";

    @TempDir
    Path dir;

    // ---- quality flags ----

    @Test
    void longWordFlagIgnoresUrlsEmailsAndDomains() {
        assertFalse(StaticIngestionService.hasVeryLongWord(
                "Visit https://arbitrobancariofinanziario.it/contact or www.arbitrobancariofinanziario.it"));
        assertFalse(StaticIngestionService.hasVeryLongWord("Contact support@arbitrobancariofinanziario.it."));
        assertFalse(StaticIngestionService.hasVeryLongWord("arbitrobancariofinanziario.it"));
    }

    @Test
    void longWordFlagStillDetectsUnusuallyLongWords() {
        assertTrue(StaticIngestionService.hasVeryLongWord(
                "A supercalifragilisticexpialidociousword appears in this text."));
    }

    // ---- fingerprint ----

    @Test
    void legacyLayoutModePreservesTheExistingFingerprint() {
        StaticIngestionService service = serviceWith(new IngestProperties(), mock(ChunkWriter.class));

        assertEquals(sha256("checksum|800|100|text-embedding-3-small|5|true"), service.fingerprint("checksum"));
    }

    @Test
    void autoLayoutModeChangesTheFingerprint() {
        IngestProperties props = new IngestProperties();
        props.setLayoutMode(PdfTextExtractor.LayoutMode.AUTO);
        StaticIngestionService service = serviceWith(props, mock(ChunkWriter.class));

        assertNotEquals(sha256("checksum|800|100|text-embedding-3-small|5|true"), service.fingerprint("checksum"));
    }

    // ---- change detection by checksum (Task 2) ----

    @Test
    void unchangedFileIsSkippedWithoutWriting() throws IOException {
        Path pdf = writePdf(ORIGINAL);
        ChunkWriter writer = mock(ChunkWriter.class);
        StaticIngestionService service = serviceWith(new IngestProperties(), writer);
        String checksum = sha256(pdf);
        when(writer.currentState(DOC_ID)).thenReturn(
                new ChunkWriter.StoredState(service.fingerprint(checksum), checksum, 2));

        ChunkWriter.Outcome outcome = service.ingestSinglePdf(pdf, DOC_ID);

        assertEquals(new ChunkWriter.Outcome(ChunkWriter.Result.UNCHANGED, 2), outcome);
        verify(writer, never()).replace(anyString(), anyString(), anyString(), anyList());
    }

    @Test
    void fileWithOneWordChangedIsDetectedByChecksumAndReplaced() throws IOException {
        Path pdf = writePdf(ORIGINAL);
        ChunkWriter writer = mock(ChunkWriter.class);
        StaticIngestionService service = serviceWith(new IngestProperties(), writer);
        String oldChecksum = sha256(pdf);
        String oldFingerprint = service.fingerprint(oldChecksum);
        when(writer.currentState(DOC_ID)).thenReturn(new ChunkWriter.StoredState(oldFingerprint, oldChecksum, 1));

        writePdf(CHANGED); // same file name, one word different
        String newChecksum = sha256(pdf);
        when(writer.replace(eq(DOC_ID), anyString(), eq(newChecksum), anyList()))
                .thenReturn(new ChunkWriter.Outcome(ChunkWriter.Result.UPDATED, 2));

        ChunkWriter.Outcome outcome = service.ingestSinglePdf(pdf, DOC_ID);

        assertNotEquals(oldChecksum, newChecksum);
        assertEquals(new ChunkWriter.Outcome(ChunkWriter.Result.UPDATED, 2), outcome);
        List<Document> written = capturedChunks(writer, service.fingerprint(newChecksum), newChecksum);
        assertFalse(written.isEmpty());
        assertTrue(written.get(0).getText().contains("EUR 600,000"));
        assertFalse(written.get(0).getText().contains("EUR 500,000"));
        for (Document chunk : written) {
            assertEquals(newChecksum, chunk.getMetadata().get(ChunkMetadata.CHECKSUM));
            assertEquals(written.size(), chunk.getMetadata().get(ChunkMetadata.TOTAL_CHUNKS));
        }
    }

    @Test
    void newFileIsWrittenWithEveryMetadataKey() throws IOException {
        Path pdf = writePdf(ORIGINAL);
        ChunkWriter writer = mock(ChunkWriter.class);
        StaticIngestionService service = serviceWith(new IngestProperties(), writer);
        String checksum = sha256(pdf);
        when(writer.currentState(DOC_ID)).thenReturn(null);
        when(writer.replace(eq(DOC_ID), anyString(), eq(checksum), anyList()))
                .thenReturn(new ChunkWriter.Outcome(ChunkWriter.Result.INGESTED, 1));

        assertEquals(ChunkWriter.Result.INGESTED, service.ingestSinglePdf(pdf, DOC_ID).result());

        Document chunk = capturedChunks(writer, service.fingerprint(checksum), checksum).get(0);
        for (String key : List.of(ChunkMetadata.DOC_ID, ChunkMetadata.SOURCE, ChunkMetadata.PAGE,
                ChunkMetadata.CHUNK_INDEX, ChunkMetadata.CHECKSUM, ChunkMetadata.EMBEDDING_MODEL,
                ChunkMetadata.CHUNK_SIZE, ChunkMetadata.CHUNK_OVERLAP)) {
            assertTrue(chunk.getMetadata().containsKey(key), "missing " + key);
        }
        // the version is decided by ChunkWriter, under the document lock
        assertFalse(chunk.getMetadata().containsKey(ChunkMetadata.VERSION));
    }

    @Test
    void sameFileIsReindexedWhenTheChunkSettingsChange() throws IOException {
        Path pdf = writePdf(ORIGINAL);
        String checksum = sha256(pdf);
        String fingerprintWith800 = serviceWith(new IngestProperties(), mock(ChunkWriter.class)).fingerprint(checksum);

        IngestProperties props = new IngestProperties();
        props.setChunkSize(500);
        ChunkWriter writer = mock(ChunkWriter.class);
        StaticIngestionService service = serviceWith(props, writer);
        when(writer.currentState(DOC_ID)).thenReturn(new ChunkWriter.StoredState(fingerprintWith800, checksum, 3));
        when(writer.replace(eq(DOC_ID), anyString(), eq(checksum), anyList()))
                .thenReturn(new ChunkWriter.Outcome(ChunkWriter.Result.UPDATED, 3));

        assertEquals(new ChunkWriter.Outcome(ChunkWriter.Result.UPDATED, 3), service.ingestSinglePdf(pdf, DOC_ID));
        assertNotEquals(fingerprintWith800, service.fingerprint(checksum));
        verify(writer).replace(eq(DOC_ID), eq(service.fingerprint(checksum)), eq(checksum), any());
    }

    // ---- helpers ----

    @SuppressWarnings("unchecked")
    private static List<Document> capturedChunks(ChunkWriter writer, String fingerprint, String checksum) {
        ArgumentCaptor<List<Document>> chunks = ArgumentCaptor.forClass(List.class);
        verify(writer).replace(eq(DOC_ID), eq(fingerprint), eq(checksum), chunks.capture());
        return chunks.getValue();
    }

    private Path writePdf(String sentence) throws IOException {
        Path file = dir.resolve(DOC_ID);
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream content = new PDPageContentStream(doc, page)) {
                content.beginText();
                content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 11);
                content.newLineAtOffset(72, 700);
                content.showText("Deposit guarantee policy");
                content.newLineAtOffset(0, -16);
                content.showText(sentence);
                content.newLineAtOffset(0, -16);
                content.showText("The guarantee applies per depositor and per credit institution.");
                content.endText();
            }
            doc.save(file.toFile());
        }
        return file;
    }

    private static StaticIngestionService serviceWith(IngestProperties props, ChunkWriter writer) {
        return new StaticIngestionService(writer, mock(JdbcTemplate.class), props);
    }

    private static String sha256(Path file) throws IOException {
        return hex(Files.readAllBytes(file));
    }

    private static String sha256(String value) {
        return hex(value.getBytes(StandardCharsets.UTF_8));
    }

    private static String hex(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
