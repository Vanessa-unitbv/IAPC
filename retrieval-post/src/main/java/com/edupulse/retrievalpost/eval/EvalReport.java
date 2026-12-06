package com.edupulse.retrievalpost.eval;

import java.util.List;

/**
 * Result of a golden-set run: the same candidates scored without reranking (vector order) and with it.
 *
 * @param candidateRecall share of questions with a relevant chunk anywhere in the top-N: the ceiling that reranking
 *                        can reach, since it only reorders the candidates
 * @param fallbacks       questions where the reranker failed and the vector order was kept
 * @param noCandidates    questions for which retrieval-pre returned nothing (nothing to rerank)
 */
public record EvalReport(int questions, int candidates, int topK, String rerankerModel,
                         Metrics withoutRerank, Metrics withRerank, double candidateRecall,
                         Latency rerankLatency, int fallbacks, int noCandidates, List<QuestionResult> details) {

    public EvalReport {
        details = List.copyOf(details);
    }

    /**
     * @param recallAtK share of questions with at least one relevant chunk in the top-k
     * @param mrrAtK    mean of 1 / rank of the first relevant chunk in the top-k (0 when there is none)
     */
    public record Metrics(double recallAtK, double mrrAtK) {
    }

    /** Time spent in the reranker per question, in milliseconds. */
    public record Latency(long avgMs, long p50Ms, long p95Ms, long maxMs) {
    }

    /**
     * @param candidatesFound  how many candidates retrieval-pre returned
     * @param rankInCandidates first relevant position among all N candidates (vector order), or null
     * @param rankWithoutRerank first relevant position in the vector top-k, or null
     * @param rankWithRerank first relevant position in the reranked top-k, or null
     */
    public record QuestionResult(String id, String question, int candidatesFound, Integer rankInCandidates,
                                 Integer rankWithoutRerank, Integer rankWithRerank, boolean reranked,
                                 String fallbackReason, long rerankMs) {
    }
}
