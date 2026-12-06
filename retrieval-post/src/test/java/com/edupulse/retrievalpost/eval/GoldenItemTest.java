package com.edupulse.retrievalpost.eval;

import com.edupulse.retrievalpost.candidate.Candidate;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GoldenItemTest {

    private final GoldenItem item = GoldenItem.fromJson(Map.of(
            "id", "dgs-limit",
            "question", "What is the coverage limit?",
            "relevant", List.of(
                    Map.of("doc_id", "deposit_guarantee_policy.pdf", "contains", List.of("EUR 100,000")),
                    Map.of("doc_id", "brd.pdf", "contains", List.of()))));

    @Test
    void aChunkIsRelevantWhenTheDocumentMatchesAndItContainsAPhrase() {
        assertTrue(item.isRelevant(chunk("deposit_guarantee_policy.pdf", "guaranteed up to a maximum of\nEUR  100,000")));
        assertTrue(item.isRelevant(chunk("deposit_guarantee_policy.pdf", "ceiling of eur 100,000 per depositor")));
        assertFalse(item.isRelevant(chunk("deposit_guarantee_policy.pdf", "temporary high balances of EUR 500,000")));
        assertFalse(item.isRelevant(chunk("other.pdf", "EUR 100,000")));
    }

    @Test
    void withoutPhrasesAnyChunkOfTheDocumentIsRelevant() {
        assertTrue(item.isRelevant(chunk("brd.pdf", "anything")));
    }

    @Test
    void firstRelevantRankIsOneBasedAndLimited() {
        List<Candidate> ranked = List.of(chunk("other.pdf", "x"), chunk("brd.pdf", "y"));
        assertEquals(2, item.firstRelevantRank(ranked, 2));
        assertNull(item.firstRelevantRank(ranked, 1));
    }

    @Test
    void invalidItemsAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> GoldenItem.fromJson(Map.of("id", "x", "question", "q?", "relevant", List.of())));
        assertThrows(IllegalArgumentException.class,
                () -> GoldenItem.fromJson(Map.of("question", "q?", "relevant", List.of(Map.of("doc_id", "a")))));
        assertThrows(IllegalArgumentException.class,
                () -> GoldenItem.fromJson(Map.of("id", "x", "question", "q?", "relevant", List.of(Map.of()))));
    }

    private static Candidate chunk(String docId, String text) {
        return new Candidate(docId, 1, 0, text, 0.5, Map.of());
    }
}
