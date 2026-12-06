package com.edupulse.retrievalpost.rerank;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PassageSelectorTest {

    /** About 4,000 characters: the answer about crypto-assets is near the end, past what the model can read. */
    private static final String LONG_POLICY = "1. Purpose and scope of the deposit guarantee policy. ".repeat(30)
            + "4. Excluded deposits: cryptocurrencies, precious metals and investment securities fall under the "
            + "Investor Compensation Fund up to EUR 20,000. "
            + "5. Payout timeline and other provisions. ".repeat(30);

    @Test
    void aLongChunkIsScoredOnTheWindowThatContainsTheQuestionWords() {
        String passage = new PassageSelector(600)
                .select("Are cryptocurrencies and investment securities covered, and by which fund?", LONG_POLICY);

        assertTrue(passage.length() <= 600, "length " + passage.length());
        assertTrue(passage.contains("Investor Compensation Fund"), passage);
    }

    @Test
    void shortTextsAreSentWhole() {
        String text = "Eligible deposits are guaranteed up to EUR 100,000.";
        assertEquals(text, new PassageSelector(600).select("deposit guarantee", text));
    }

    @Test
    void withoutAnyQuestionWordTheStartIsUsed() {
        String passage = new PassageSelector(600).select("zebra", LONG_POLICY);
        assertTrue(passage.startsWith("1. Purpose and scope"), passage);
    }

    @Test
    void zeroDisablesTheSelection() {
        assertEquals(LONG_POLICY, new PassageSelector(0).select("crypto", LONG_POLICY));
    }

    @Test
    void wordsAreNotCutInHalf() {
        String passage = new PassageSelector(600).select("payout timeline", LONG_POLICY);
        int start = LONG_POLICY.indexOf(passage);
        int end = start + passage.length();

        assertTrue(start > 0, "the window should not be the start of the text");
        assertTrue(Character.isWhitespace(LONG_POLICY.charAt(start - 1)), "starts mid-word: " + passage);
        assertTrue(end == LONG_POLICY.length() || Character.isWhitespace(LONG_POLICY.charAt(end)),
                "ends mid-word: " + passage);
    }

    @Test
    void questionWordsIgnoreStopWordsAndKeepAPrefixOfLongWords() {
        assertEquals(Set.of("crypt", "inves", "secur", "cover", "fund"),
                PassageSelector.terms("Are cryptocurrencies and investment securities covered, and by which fund?"));
        assertEquals(Set.of("plafo", "garan", "depoz", "brd"),
                PassageSelector.terms("Care este plafonul de garantare a depozitelor la BRD?"));
    }
}
