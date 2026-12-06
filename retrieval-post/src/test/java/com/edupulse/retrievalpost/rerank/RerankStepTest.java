package com.edupulse.retrievalpost.rerank;

import com.edupulse.retrievalpost.candidate.Candidate;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RerankStepTest {

    private final List<Candidate> candidates = List.of(
            candidate("a.pdf", "about card fees"),
            candidate("b.pdf", "about deposit limits"),
            candidate("c.pdf", "the deposit guarantee is EUR 100,000"),
            candidate("d.pdf", "about loans"));

    @Test
    void candidatesAreReorderedByTheRerankerAndCutToTopK() {
        Reranker reranker = (query, texts) -> List.of(
                new Reranker.RerankScore(0, 0.10), new Reranker.RerankScore(1, 0.40),
                new Reranker.RerankScore(2, 0.95), new Reranker.RerankScore(3, 0.05));

        RerankOutcome outcome = new RerankStep(reranker, true).apply("deposit guarantee", candidates, 2);

        assertTrue(outcome.applied());
        assertNull(outcome.fallbackReason());
        assertEquals(4, outcome.candidateCount());
        assertEquals(List.of("c.pdf", "b.pdf"), docIds(outcome));
        assertEquals(3, outcome.top().get(0).originalRank());
        assertEquals(0.95, outcome.top().get(0).rerankScore());
    }

    @Test
    void equalScoresKeepTheVectorSearchOrder() {
        Reranker reranker = (query, texts) -> List.of(
                new Reranker.RerankScore(0, 0.5), new Reranker.RerankScore(1, 0.9),
                new Reranker.RerankScore(2, 0.5), new Reranker.RerankScore(3, 0.9));

        RerankOutcome outcome = new RerankStep(reranker, true).apply("q", candidates, 4);

        assertEquals(List.of("b.pdf", "d.pdf", "a.pdf", "c.pdf"), docIds(outcome));
    }

    @Test
    void ifTheRerankerFailsTheOriginalOrderIsKept() {
        Reranker down = (query, texts) -> {
            throw new RerankException("Reranker request failed: Connection refused");
        };

        RerankOutcome outcome = new RerankStep(down, true).apply("q", candidates, 3);

        assertFalse(outcome.applied());
        assertTrue(outcome.fallbackReason().contains("Connection refused"), outcome.fallbackReason());
        assertEquals(List.of("a.pdf", "b.pdf", "c.pdf"), docIds(outcome));
        assertNull(outcome.top().get(0).rerankScore());
    }

    @Test
    void anIncompleteAnswerFromTheRerankerAlsoKeepsTheOriginalOrder() {
        Reranker incomplete = (query, texts) -> List.of(new Reranker.RerankScore(2, 0.9));

        RerankOutcome outcome = new RerankStep(incomplete, true).apply("q", candidates, 2);

        assertFalse(outcome.applied());
        assertEquals(List.of("a.pdf", "b.pdf"), docIds(outcome));
    }

    @Test
    void aDuplicateScoreIndexIsRejected() {
        Reranker duplicate = (query, texts) -> List.of(
                new Reranker.RerankScore(0, 0.1), new Reranker.RerankScore(0, 0.2),
                new Reranker.RerankScore(2, 0.3), new Reranker.RerankScore(3, 0.4));

        assertFalse(new RerankStep(duplicate, true).apply("q", candidates, 2).applied());
    }

    @Test
    void whenDisabledTheRerankerIsNotCalled() {
        List<String> calls = new ArrayList<>();
        Reranker spy = (query, texts) -> {
            calls.add(query);
            return List.of();
        };

        RerankOutcome outcome = new RerankStep(spy, false).apply("q", candidates, 2);

        assertTrue(calls.isEmpty());
        assertFalse(outcome.applied());
        assertEquals(List.of("a.pdf", "b.pdf"), docIds(outcome));
    }

    @Test
    void noCandidatesGiveAnEmptyResult() {
        RerankOutcome outcome = new RerankStep((q, t) -> List.of(), true).apply("q", List.of(), 5);

        assertTrue(outcome.top().isEmpty());
        assertEquals(0, outcome.candidateCount());
        assertFalse(outcome.applied());
        assertEquals("retrieval returned no candidates", outcome.fallbackReason());
    }

    @Test
    void topKLargerThanTheCandidatesReturnsThemAll() {
        Reranker reverse = (query, texts) -> {
            List<Reranker.RerankScore> scores = new ArrayList<>();
            for (int i = 0; i < texts.size(); i++) {
                scores.add(new Reranker.RerankScore(i, i));
            }
            return scores;
        };

        RerankOutcome outcome = new RerankStep(reverse, true).apply("q", candidates, 10);

        assertEquals(List.of("d.pdf", "c.pdf", "b.pdf", "a.pdf"), docIds(outcome));
    }

    private static List<String> docIds(RerankOutcome outcome) {
        return outcome.candidates().stream().map(Candidate::docId).toList();
    }

    private static Candidate candidate(String docId, String text) {
        return new Candidate(docId, 1, 0, text, 0.5, Map.of());
    }
}
