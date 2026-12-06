package com.edupulse.retrievalpost.stitch;

import com.edupulse.ragcommon.chunking.TokenCounter;
import com.edupulse.retrievalpost.candidate.Candidate;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NeighborStitcherTest {

    /** One token per word: easy to count by hand. */
    private static final TokenCounter WORDS = text -> text.isBlank() ? 0 : text.strip().split("\\s+").length;

    // a.pdf, version 1: three chunks; each one starts with the last sentence of the previous one (the overlap)
    private static final String A0 = "Intro paragraph about account fees.\n\nThe tail of chunk zero repeats here.";
    private static final String A1 = "The tail of chunk zero repeats here.\n\nMiddle paragraph about limits."
            + "\n\nThe tail of chunk one repeats here too.";
    private static final String A2 = "The tail of chunk one repeats here too.\n\nLast paragraph about payouts.";
    private static final String A_ALL = "Intro paragraph about account fees.\n\nThe tail of chunk zero repeats here."
            + "\n\nMiddle paragraph about limits.\n\nThe tail of chunk one repeats here too."
            + "\n\nLast paragraph about payouts.";

    private final List<StoredChunk> store = new ArrayList<>(List.of(
            stored("a.pdf", 1, 0, A0, 1),
            stored("a.pdf", 1, 1, A1, 1),
            stored("a.pdf", 1, 2, A2, 2),
            stored("single.pdf", 1, 0, "The only chunk of a one-chunk document.", 1),
            stored("b.pdf", 1, 0, "Another document, chunk zero.", 1),
            stored("b.pdf", 1, 1, "Another document, chunk one.", 1),
            stored("b.pdf", 1, 2, "Another document, chunk two.", 1)));

    private final ChunkSource source = (docId, version, from, to) -> store.stream()
            .filter(c -> c.docId().equals(docId) && c.version() == version)
            .filter(c -> c.chunkIndex() >= from && c.chunkIndex() <= to)
            .toList();

    private final NeighborStitcher stitcher = new NeighborStitcher(source, WORDS, 1, 20);

    @Test
    void aMiddleChunkGetsBothNeighborsAndEveryOverlapAppearsOnce() {
        StitchResult result = stitcher.stitch(List.of(hit("a.pdf", 1, 1, A1)), 1000);

        assertEquals(1, result.blocks().size());
        ContextBlock block = result.blocks().get(0);
        assertEquals(0, block.chunkFrom());
        assertEquals(2, block.chunkTo());
        assertEquals(A_ALL, block.text());
        assertEquals(1, count(block.text(), "The tail of chunk zero repeats here."));
        assertEquals(1, count(block.text(), "The tail of chunk one repeats here too."));
        assertEquals(List.of(1), block.hitRanks());
        assertEquals(1, block.pageStart());
        assertEquals(2, block.pageEnd());
        assertEquals(WORDS.count(A_ALL), result.tokensUsed());
    }

    @Test
    void theFirstChunkHasOnlyANextNeighbor() {
        ContextBlock block = stitcher.stitch(List.of(hit("a.pdf", 1, 0, A0)), 1000).blocks().get(0);

        assertEquals(0, block.chunkFrom());
        assertEquals(1, block.chunkTo());
        assertTrue(block.text().startsWith("Intro paragraph"));
        assertTrue(block.text().endsWith("The tail of chunk one repeats here too."));
    }

    @Test
    void theLastChunkHasOnlyAPreviousNeighbor() {
        ContextBlock block = stitcher.stitch(List.of(hit("a.pdf", 1, 2, A2)), 1000).blocks().get(0);

        assertEquals(1, block.chunkFrom());
        assertEquals(2, block.chunkTo());
        assertTrue(block.text().startsWith("The tail of chunk zero repeats here."));
        assertTrue(block.text().endsWith("Last paragraph about payouts."));
    }

    @Test
    void aSingleChunkDocumentIsReturnedAsItIs() {
        StitchResult result = stitcher.stitch(
                List.of(hit("single.pdf", 1, 0, "The only chunk of a one-chunk document.")), 1000);

        ContextBlock block = result.blocks().get(0);
        assertEquals(0, block.chunkFrom());
        assertEquals(0, block.chunkTo());
        assertEquals("The only chunk of a one-chunk document.", block.text());
    }

    @Test
    void stitchingNeverCrossesDocumentBoundaries() {
        // a broken source that also returns chunks of other documents: they must be ignored
        ChunkSource leaky = (docId, version, from, to) -> store.stream()
                .filter(c -> c.chunkIndex() >= from && c.chunkIndex() <= to)
                .toList();
        NeighborStitcher stitcherOnLeakySource = new NeighborStitcher(leaky, WORDS, 1, 20);

        StitchResult result = stitcherOnLeakySource.stitch(List.of(
                hit("single.pdf", 1, 0, "The only chunk of a one-chunk document."),
                hit("b.pdf", 1, 1, "Another document, chunk one.")), 1000);

        assertEquals(2, result.blocks().size());
        assertEquals("The only chunk of a one-chunk document.", result.blocks().get(0).text());
        ContextBlock b = result.blocks().get(1);
        assertEquals("b.pdf", b.docId());
        assertEquals("Another document, chunk zero.\nAnother document, chunk one.\nAnother document, chunk two.",
                b.text());
        assertTrue(result.blocks().stream().noneMatch(block -> block.text().contains("Intro paragraph")));
    }

    @Test
    void versionsOfTheSameDocumentAreNeverMixed() {
        store.add(stored("a.pdf", 2, 0, "Version two, chunk zero.", 1));
        store.add(stored("a.pdf", 2, 1, "Version two, chunk one.", 1));

        StitchResult result = stitcher.stitch(List.of(hit("a.pdf", 2, 1, "Version two, chunk one.")), 1000);

        assertEquals(1, result.blocks().size());
        assertEquals("Version two, chunk zero.\nVersion two, chunk one.", result.blocks().get(0).text());
        assertEquals(2, result.blocks().get(0).version());
    }

    @Test
    void hitsThatMeetAreMergedIntoOneBlock() {
        StitchResult result = stitcher.stitch(List.of(hit("a.pdf", 1, 0, A0), hit("a.pdf", 1, 2, A2)), 1000);

        assertEquals(1, result.blocks().size());
        assertEquals(A_ALL, result.blocks().get(0).text());
        assertEquals(List.of(1, 2), result.blocks().get(0).hitRanks());
    }

    @Test
    void theSameChunkRetrievedTwiceAppearsOnce() {
        StitchResult result = stitcher.stitch(List.of(
                hit("single.pdf", 1, 0, "The only chunk of a one-chunk document."),
                hit("single.pdf", 1, 0, "The only chunk of a one-chunk document.")), 1000);

        assertEquals(1, result.blocks().size());
        assertEquals(List.of(1, 2), result.blocks().get(0).hitRanks());
    }

    @Test
    void theTokenBudgetIsNeverExceededAndNeighborsGiveWayToHits() {
        int hitA = WORDS.count(A1);                                        // 19 words
        int hitB = WORDS.count("Another document, chunk one.");          // 4 words
        int budget = hitA + hitB + 2;                                     // no room for any neighbor

        StitchResult result = stitcher.stitch(List.of(
                hit("a.pdf", 1, 1, A1), hit("b.pdf", 1, 1, "Another document, chunk one.")), budget);

        assertTrue(result.tokensUsed() <= budget, result.tokensUsed() + " > " + budget);
        assertEquals(2, result.blocks().size());
        assertEquals(A1, result.blocks().get(0).text());
        assertEquals("Another document, chunk one.", result.blocks().get(1).text());
        assertEquals(List.of(), result.skippedHits());
    }

    @Test
    void aHitThatDoesNotFitIsLeftOutAndReported() {
        int budget = WORDS.count("Another document, chunk one.") + 1;

        StitchResult result = stitcher.stitch(List.of(
                hit("a.pdf", 1, 1, A1), hit("b.pdf", 1, 1, "Another document, chunk one.")), budget);

        assertEquals(List.of(1), result.skippedHits());
        assertEquals(1, result.blocks().size());
        assertEquals("b.pdf", result.blocks().get(0).docId());
        assertTrue(result.tokensUsed() <= budget);
    }

    @Test
    void ifNeighborsCannotBeReadTheHitIsStillReturned() {
        ChunkSource broken = (docId, version, from, to) -> {
            throw new IllegalStateException("database is down");
        };
        StitchResult result = new NeighborStitcher(broken, WORDS, 1, 20)
                .stitch(List.of(hit("a.pdf", 1, 1, A1)), 1000);

        assertEquals(1, result.blocks().size());
        assertEquals(A1, result.blocks().get(0).text());
        assertEquals(1, result.warnings().size());
        assertTrue(result.warnings().get(0).contains("database is down"));
    }

    @Test
    void windowZeroReturnsOnlyTheHits() {
        StitchResult result = new NeighborStitcher(source, WORDS, 0, 20)
                .stitch(List.of(hit("a.pdf", 1, 1, A1)), 1000);

        assertEquals(A1, result.blocks().get(0).text());
    }

    @Test
    void aHitWithoutChunkIndexIsKeptOnItsOwn() {
        StitchResult result = stitcher.stitch(List.of(hit("a.pdf", 1, -1, "Text without position.")), 1000);

        assertEquals(1, result.blocks().size());
        assertEquals("Text without position.", result.blocks().get(0).text());
        assertEquals(-1, result.blocks().get(0).chunkFrom());
    }

    @Test
    void anInvalidBudgetIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> stitcher.stitch(List.of(), 0));
    }

    private static Candidate hit(String docId, int version, int chunkIndex, String text) {
        return new Candidate(docId, version, chunkIndex, text, 0.5, Map.of("page", 1, "source", docId));
    }

    private static StoredChunk stored(String docId, int version, int index, String text, int page) {
        return new StoredChunk(docId, version, index, text, Map.of("page", page, "source", docId));
    }

    private static int count(String text, String part) {
        int n = 0;
        for (int i = text.indexOf(part); i >= 0; i = text.indexOf(part, i + 1)) {
            n++;
        }
        return n;
    }
}
