package com.edupulse.retrievalpost.rerank;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TeiRerankerTest {

    private static final String MODEL = "BAAI/bge-reranker-base";
    private static final String REVISION = "2cfc18c9415c912f9d8155881c133215df768a70";

    /** Answers like TEI: one score per text, best first, with the text's index in the batch. */
    private static final class FakeTei implements TeiReranker.Transport {
        final List<Map<String, Object>> requests = new ArrayList<>();
        Map<String, Object> info = Map.of("model_id", MODEL, "model_sha", REVISION, "version", "1.9.0");

        @Override
        @SuppressWarnings("unchecked")
        public List<Map<String, Object>> rerank(Map<String, Object> body) {
            requests.add(body);
            List<String> texts = (List<String>) body.get("texts");
            List<Map<String, Object>> scores = new ArrayList<>();
            for (int i = texts.size() - 1; i >= 0; i--) {
                scores.add(Map.of("index", i, "score", texts.get(i).length() / 100.0));
            }
            return scores;
        }

        @Override
        public Map<String, Object> info() {
            return info;
        }
    }

    @Test
    void sendsTheQueryAndTextsWithTruncationAndReturnsOneScorePerText() {
        FakeTei tei = new FakeTei();
        List<Reranker.RerankScore> scores = new TeiReranker(tei, 32, MODEL, REVISION)
                .rerank("deposit guarantee", List.of("a", "bbb", "cc"));

        assertEquals(1, tei.requests.size());
        assertEquals("deposit guarantee", tei.requests.get(0).get("query"));
        assertEquals(List.of("a", "bbb", "cc"), tei.requests.get(0).get("texts"));
        assertEquals(true, tei.requests.get(0).get("truncate"));
        assertEquals(false, tei.requests.get(0).get("raw_scores"));
        assertEquals(3, scores.size());
        assertTrue(scores.contains(new Reranker.RerankScore(1, 0.03)));
    }

    @Test
    void largeCandidateListsAreSentInBatchesWithShiftedIndices() {
        FakeTei tei = new FakeTei();
        List<Reranker.RerankScore> scores = new TeiReranker(tei, 2, MODEL, REVISION)
                .rerank("q", List.of("t0", "t1", "t2", "t3", "t4"));

        assertEquals(3, tei.requests.size());
        assertEquals(List.of("t4"), tei.requests.get(2).get("texts"));
        assertEquals(List.of(0, 1, 2, 3, 4),
                scores.stream().map(Reranker.RerankScore::index).sorted().toList());
    }

    @Test
    void longChunksAreSentAsTheirMostRelevantWindow() {
        FakeTei tei = new FakeTei();
        String longChunk = "General terms of the account. ".repeat(40) + "Token replacement costs 50 LEI. "
                + "Other services and conditions. ".repeat(40);

        new TeiReranker(tei, 32, MODEL, REVISION, new PassageSelector(300))
                .rerank("How much does it cost to replace the token?", List.of(longChunk, "short text"));

        @SuppressWarnings("unchecked")
        List<String> sent = (List<String>) tei.requests.get(0).get("texts");
        assertTrue(sent.get(0).length() <= 300, "length " + sent.get(0).length());
        assertTrue(sent.get(0).contains("Token replacement costs 50 LEI."), sent.get(0));
        assertEquals("short text", sent.get(1));
    }

    @Test
    void aMissingScoreIsAnError() {
        assertThrows(RerankException.class, () -> TeiReranker.parse(List.of(Map.of("index", 0, "score", 0.5)), 2, 0));
    }

    @Test
    void anOutOfRangeOrDuplicateIndexIsAnError() {
        assertThrows(RerankException.class, () -> TeiReranker.parse(
                List.of(Map.of("index", 0, "score", 0.5), Map.of("index", 5, "score", 0.4)), 2, 0));
        assertThrows(RerankException.class, () -> TeiReranker.parse(
                List.of(Map.of("index", 1, "score", 0.5), Map.of("index", 1, "score", 0.4)), 2, 0));
        assertThrows(RerankException.class, () -> TeiReranker.parse(
                List.of(Map.of("index", "x", "score", 0.5)), 1, 0));
    }

    @Test
    void aTransportFailureBecomesARerankException() {
        TeiReranker.Transport down = new TeiReranker.Transport() {
            @Override
            public List<Map<String, Object>> rerank(Map<String, Object> body) {
                throw new IllegalStateException("I/O error: Connection refused");
            }

            @Override
            public Map<String, Object> info() {
                throw new IllegalStateException("I/O error: Connection refused");
            }
        };
        TeiReranker reranker = new TeiReranker(down, 32, MODEL, REVISION);

        RerankException e = assertThrows(RerankException.class, () -> reranker.rerank("q", List.of("a")));
        assertTrue(e.getMessage().contains("Connection refused"));
        assertEquals(false, reranker.info().get("reachable"));
        assertTrue(reranker.describeModel().endsWith("(not reachable)"));
    }

    @Test
    void infoReportsWhetherTheServedModelIsThePinnedOne() {
        FakeTei tei = new FakeTei();
        Map<String, Object> pinned = new TeiReranker(tei, 32, MODEL, REVISION).info();
        assertEquals(true, pinned.get("pinned"));
        assertEquals(MODEL + "@" + REVISION, pinned.get("served_model"));

        tei.info = Map.of("model_id", MODEL, "model_sha", "another-revision");
        assertFalse((Boolean) new TeiReranker(tei, 32, MODEL, REVISION).info().get("pinned"));
    }
}
