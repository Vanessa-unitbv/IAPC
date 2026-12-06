package com.edupulse.retrievalpost.eval;

import com.edupulse.retrievalpost.candidate.Candidate;
import com.edupulse.retrievalpost.candidate.CandidateSource;
import com.edupulse.retrievalpost.rerank.RerankException;
import com.edupulse.retrievalpost.rerank.RerankStep;
import com.edupulse.retrievalpost.rerank.Reranker;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RerankEvaluatorTest {

    /** Same candidates for every question; the answer chunk ("ANSWER") is third in vector order. */
    private final CandidateSource search = (query, count, filters) -> List.of(
            new Candidate("x.pdf", 1, 0, "unrelated one", 0.7, Map.of()),
            new Candidate("x.pdf", 1, 1, "unrelated two", 0.6, Map.of()),
            new Candidate("dgs.pdf", 1, 3, "the ANSWER is EUR 100,000", 0.5, Map.of()),
            new Candidate("x.pdf", 1, 2, "unrelated three", 0.4, Map.of()));

    /** Puts any text with "ANSWER" first. */
    private final Reranker good = (query, texts) -> {
        List<Reranker.RerankScore> scores = new ArrayList<>();
        for (int i = 0; i < texts.size(); i++) {
            scores.add(new Reranker.RerankScore(i, texts.get(i).contains("ANSWER") ? 1.0 : 0.0));
        }
        return scores;
    };

    private final GoldenItem answerable = new GoldenItem("q1", "What is the coverage limit?",
            List.of(new GoldenItem.Relevant("dgs.pdf", List.of("100,000"))));
    private final GoldenItem notRetrieved = new GoldenItem("q2", "Something not in the candidates?",
            List.of(new GoldenItem.Relevant("missing.pdf", List.of())));

    @Test
    void comparesRecallAndMrrWithAndWithoutReranking() {
        EvalReport report = new RerankEvaluator(search, new RerankStep(good, true))
                .evaluate(List.of(answerable, notRetrieved), 4, 2);

        // without reranking the answer is 3rd: outside the top-2
        assertEquals(new EvalReport.Metrics(0.0, 0.0), report.withoutRerank());
        // with reranking it is 1st for q1; q2 has no relevant candidate at all
        assertEquals(new EvalReport.Metrics(0.5, 0.5), report.withRerank());
        assertEquals(0.5, report.candidateRecall());
        assertEquals(0, report.fallbacks());
        assertEquals(0, report.noCandidates());
        assertEquals(4, report.details().get(0).candidatesFound());

        EvalReport.QuestionResult q1 = report.details().get(0);
        assertEquals(3, q1.rankInCandidates());
        assertNull(q1.rankWithoutRerank());
        assertEquals(1, q1.rankWithRerank());
    }

    @Test
    void mrrUsesTheRankOfTheFirstRelevantChunk() {
        EvalReport report = new RerankEvaluator(search, new RerankStep(good, false))
                .evaluate(List.of(answerable), 4, 3);

        assertEquals(new EvalReport.Metrics(1.0, 0.333), report.withoutRerank());
        assertEquals(report.withoutRerank(), report.withRerank()); // disabled: same order
        assertEquals(1, report.fallbacks());
    }

    @Test
    void aFailingRerankerIsCountedAsFallbackAndKeepsTheVectorOrder() {
        Reranker down = (query, texts) -> {
            throw new RerankException("timeout");
        };
        EvalReport report = new RerankEvaluator(search, new RerankStep(down, true))
                .evaluate(List.of(answerable), 4, 3);

        assertEquals(1, report.fallbacks());
        assertEquals(report.withoutRerank(), report.withRerank());
        assertEquals(new EvalReport.Latency(0, 0, 0, 0), report.rerankLatency());
    }

    @Test
    void questionsWithoutCandidatesAreReportedApartFromRerankerFailures() {
        CandidateSource nothing = (query, count, filters) -> List.of();
        EvalReport report = new RerankEvaluator(nothing, new RerankStep(good, true))
                .evaluate(List.of(answerable, notRetrieved), 20, 5);

        assertEquals(2, report.noCandidates());
        assertEquals(0, report.fallbacks());
        assertEquals(0, report.details().get(0).candidatesFound());
        assertEquals(new EvalReport.Metrics(0.0, 0.0), report.withRerank());
    }

    @Test
    void anEmptyGoldenSetIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new RerankEvaluator(search, new RerankStep(good, true)).evaluate(List.of(), 4, 2));
    }

    @Test
    void latencyPercentilesUseTheNearestRank() {
        EvalReport.Latency latency = RerankEvaluator.latency(List.of(400L, 100L, 300L, 200L, 1000L));
        assertEquals(new EvalReport.Latency(400, 300, 1000, 1000), latency);
    }
}
