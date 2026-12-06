package com.edupulse.retrievalpost.rerank;

import com.edupulse.retrievalpost.candidate.Candidate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Story 4, Task 1: narrows the wide top-N from the vector search down to the top-k with a cross-encoder.
 *
 * <p>If the reranker fails (unreachable, timeout, an invalid answer), the pipeline keeps the original vector-search
 * order and reports why in {@link RerankOutcome#fallbackReason()}: a failing reranker never fails the request.
 */
public class RerankStep {

    private static final Logger log = LoggerFactory.getLogger(RerankStep.class);

    private final Reranker reranker;
    private final boolean enabled;

    public RerankStep(Reranker reranker, boolean enabled) {
        this.reranker = reranker;
        this.enabled = enabled;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public String describeModel() {
        return reranker.describeModel();
    }

    /** Reranks the candidates (best first) and returns the best {@code topK}. */
    public RerankOutcome apply(String query, List<Candidate> candidates, int topK) {
        if (topK < 1) {
            throw new IllegalArgumentException("topK must be >= 1");
        }
        if (!enabled) {
            return keepOrder(candidates, topK, "reranking is disabled (app.rerank.enabled=false)", 0);
        }
        if (candidates.isEmpty()) {
            return keepOrder(candidates, topK, "retrieval returned no candidates", 0);
        }
        long start = System.nanoTime();
        try {
            List<Reranker.RerankScore> scores = reranker.rerank(query,
                    candidates.stream().map(Candidate::text).toList());
            long latency = elapsedMs(start);
            List<RankedCandidate> ranked = order(candidates, scores);
            log.info("Reranked {} candidates in {} ms", candidates.size(), latency);
            return new RerankOutcome(ranked.subList(0, Math.min(topK, ranked.size())), true, null, latency,
                    candidates.size());
        } catch (RuntimeException e) {
            long latency = elapsedMs(start);
            String reason = "reranker failed, kept the vector-search order: " + e.getMessage();
            log.warn("{} ({} candidates, {} ms)", reason, candidates.size(), latency);
            return keepOrder(candidates, topK, reason, latency);
        }
    }

    /** The top-k in vector-search order, without calling the reranker. */
    public RerankOutcome keepOrder(List<Candidate> candidates, int topK, String reason, long latencyMs) {
        List<RankedCandidate> top = new ArrayList<>();
        for (int i = 0; i < Math.min(topK, candidates.size()); i++) {
            top.add(new RankedCandidate(candidates.get(i), i + 1, null));
        }
        return new RerankOutcome(top, false, reason, latencyMs, candidates.size());
    }

    /** Sorts by score (best first); equal scores keep the vector-search order. Every candidate must have a score. */
    static List<RankedCandidate> order(List<Candidate> candidates, List<Reranker.RerankScore> scores) {
        if (scores == null || scores.size() != candidates.size()) {
            throw new RerankException("expected " + candidates.size() + " scores, got "
                    + (scores == null ? 0 : scores.size()));
        }
        Double[] byIndex = new Double[candidates.size()];
        for (Reranker.RerankScore s : scores) {
            if (s.index() < 0 || s.index() >= byIndex.length || byIndex[s.index()] != null
                    || !Double.isFinite(s.score())) {
                throw new RerankException("invalid score " + s);
            }
            byIndex[s.index()] = s.score();
        }
        List<RankedCandidate> ranked = new ArrayList<>();
        for (int i = 0; i < candidates.size(); i++) {
            ranked.add(new RankedCandidate(candidates.get(i), i + 1, byIndex[i]));
        }
        ranked.sort(Comparator.comparingDouble((RankedCandidate r) -> -r.rerankScore())
                .thenComparingInt(RankedCandidate::originalRank));
        return ranked;
    }

    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }
}
