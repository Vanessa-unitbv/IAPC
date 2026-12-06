package com.edupulse.retrievalpost.candidate;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CandidateTest {

    @Test
    void aSearchResultOfRetrievalPreBecomesACandidate() {
        Map<String, Object> json = new HashMap<>();
        json.put("doc_id", "deposit_guarantee_policy.pdf");
        json.put("source", "deposit_guarantee_policy.pdf");
        json.put("source_type", "static");
        json.put("version", 2);
        json.put("is_latest", true);
        json.put("page", 1);
        json.put("page_end", 2);
        json.put("chunk_index", 3);
        json.put("score", 0.82);
        json.put("text", "Eligible deposits are guaranteed up to EUR 100,000.");

        Candidate c = Candidate.fromSearchResult(json);

        assertEquals("deposit_guarantee_policy.pdf", c.docId());
        assertEquals(2, c.version());
        assertEquals(3, c.chunkIndex());
        assertEquals(0.82, c.score());
        assertEquals(1, c.intField("page"));
        assertEquals(2, c.intField("page_end"));
        assertEquals("static", c.stringField("source_type"));
        assertFalse(c.fields().containsKey("text"));
    }

    @Test
    void numbersSentAsTextAndMissingPositionsAreHandled() {
        Map<String, Object> json = new HashMap<>();
        json.put("doc_id", "https://en.wikipedia.org/wiki/Deposit_insurance");
        json.put("version", "3");
        json.put("score", "0.5");
        json.put("text", null);

        Candidate c = Candidate.fromSearchResult(json);

        assertEquals(3, c.version());
        assertEquals(-1, c.chunkIndex());
        assertEquals(0.5, c.score());
        assertEquals("", c.text());
    }

    @Test
    void aResultWithoutDocIdIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> Candidate.fromSearchResult(Map.of("text", "x")));
    }
}
