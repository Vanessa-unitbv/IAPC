package com.edupulse.retrievalpost.stitch;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class OverlapDedupTest {

    @Test
    void theOverlapRepeatedByTheSplitterIsKeptOnce() {
        String first = "Eligible deposits are protected.\n\nThe limit applies per depositor and per bank.";
        String second = "The limit applies per depositor and per bank.\n\nJoint accounts are counted per holder.";

        assertEquals(45, OverlapDedup.overlap(first, second, 20));
        assertEquals("Eligible deposits are protected.\n\nThe limit applies per depositor and per bank."
                        + "\n\nJoint accounts are counted per holder.",
                OverlapDedup.join(first, second, 20));
    }

    @Test
    void chunksWithoutOverlapAreJoinedWithANewline() {
        assertEquals("First chunk ends here.\nSecond chunk starts here.",
                OverlapDedup.join("First chunk ends here.", "Second chunk starts here.", 20));
    }

    @Test
    void aShortCoincidentalMatchIsNotTreatedAsOverlap() {
        // "the" ends the first text and starts the second one, but that is not a repeated segment
        assertEquals(0, OverlapDedup.overlap("Fees are listed in the", "the annex below.", 20));
        assertEquals("Fees are listed in the\nthe annex below.",
                OverlapDedup.join("Fees are listed in the", "the annex below.", 20));
    }

    @Test
    void theLongestRepeatedTextWins() {
        String first = "intro abcabcabcabcabcabc";
        String second = "abcabcabcabcabcabc tail";
        assertEquals(18, OverlapDedup.overlap(first, second, 3));
        assertEquals("intro abcabcabcabcabcabc tail", OverlapDedup.join(first, second, 3));
    }

    @Test
    void aSecondChunkThatIsEntirelyRepeatedAddsNothing() {
        String first = "Paragraph one.\n\nA tail that is long enough to count.";
        assertEquals(first, OverlapDedup.join(first, "A tail that is long enough to count.", 20));
    }

    @Test
    void emptyTextsAreHandled() {
        assertEquals("only", OverlapDedup.join("", "only", 20));
        assertEquals("only", OverlapDedup.join("only", "", 20));
        assertEquals(0, OverlapDedup.overlap("", "", 20));
    }
}
