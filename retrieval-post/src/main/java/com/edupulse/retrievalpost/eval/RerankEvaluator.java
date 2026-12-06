package com.edupulse.retrievalpost.eval;

import com.edupulse.retrievalpost.candidate.Candidate;
import com.edupulse.retrievalpost.candidate.CandidateSource;
import com.edupulse.retrievalpost.rerank.RerankOutcome;
import com.edupulse.retrievalpost.rerank.RerankStep;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Measures what the reranker adds (Story 4, Task 1 acceptance): for every golden question it retrieves the top-N once,
 * then scores the vector top-k and the reranked top-k of the same candidates with recall@k and MRR@k.
 */
public class RerankEvaluator {

    private static final Logger log = LoggerFactory.getLogger(RerankEvaluator.class);

    private final CandidateSource candidateSource;
    private final RerankStep rerankStep;

    public RerankEvaluator(CandidateSource candidateSource, RerankStep rerankStep) {
        this.candidateSource = candidateSource;
        this.rerankStep = rerankStep;
    }

    public EvalReport evaluate(List<GoldenItem> items, int candidates, int topK) {
        if (items.isEmpty()) {
            throw new IllegalArgumentException("The golden set is empty");
        }
        List<EvalReport.QuestionResult> details = new ArrayList<>();
        List<Long> latencies = new ArrayList<>();
        double recallWithout = 0;
        double recallWith = 0;
        double mrrWithout = 0;
        double mrrWith = 0;
        int inCandidates = 0;
        int fallbacks = 0;
        int noCandidates = 0;

        for (GoldenItem item : items) {
            List<Candidate> found = candidateSource.search(item.question(), candidates, Map.of());
            RerankOutcome outcome = rerankStep.apply(item.question(), found, topK);

            Integer inAll = item.firstRelevantRank(found, found.size());
            Integer without = item.firstRelevantRank(found, topK);
            Integer with = item.firstRelevantRank(outcome.candidates(), topK);

            inCandidates += inAll == null ? 0 : 1;
            recallWithout += without == null ? 0 : 1;
            recallWith += with == null ? 0 : 1;
            mrrWithout += without == null ? 0 : 1.0 / without;
            mrrWith += with == null ? 0 : 1.0 / with;
            if (found.isEmpty()) {
                noCandidates++;
            } else if (!outcome.applied()) {
                fallbacks++;
            } else {
                latencies.add(outcome.latencyMs());
            }
            details.add(new EvalReport.QuestionResult(item.id(), item.question(), found.size(), inAll, without, with,
                    outcome.applied(), outcome.fallbackReason(), outcome.latencyMs()));
        }

        int n = items.size();
        EvalReport report = new EvalReport(n, candidates, topK, rerankStep.describeModel(),
                new EvalReport.Metrics(round(recallWithout / n), round(mrrWithout / n)),
                new EvalReport.Metrics(round(recallWith / n), round(mrrWith / n)),
                round((double) inCandidates / n), latency(latencies), fallbacks, noCandidates, details);
        log.info("Rerank evaluation on {} questions (top-{} of {}): recall@k {} -> {}, MRR@k {} -> {}, "
                        + "{} fallbacks, {} without candidates",
                n, topK, candidates, report.withoutRerank().recallAtK(), report.withRerank().recallAtK(),
                report.withoutRerank().mrrAtK(), report.withRerank().mrrAtK(), fallbacks, noCandidates);
        if (noCandidates > 0) {
            log.warn("{} of {} questions got no candidates from retrieval-pre: check SIMILARITY_THRESHOLD "
                    + "(0.30 in .env.example) and that the documents are ingested", noCandidates, n);
        }
        return report;
    }

    static EvalReport.Latency latency(List<Long> values) {
        if (values.isEmpty()) {
            return new EvalReport.Latency(0, 0, 0, 0);
        }
        List<Long> sorted = new ArrayList<>(values);
        sorted.sort(Long::compare);
        long sum = sorted.stream().mapToLong(Long::longValue).sum();
        return new EvalReport.Latency(sum / sorted.size(), percentile(sorted, 50), percentile(sorted, 95),
                sorted.get(sorted.size() - 1));
    }

    /** Nearest-rank percentile of an ascending list. */
    static long percentile(List<Long> sorted, int p) {
        int rank = (int) Math.ceil(p / 100.0 * sorted.size());
        return sorted.get(Math.max(0, Math.min(sorted.size() - 1, rank - 1)));
    }

    static double round(double value) {
        return Math.round(value * 1000) / 1000.0;
    }
}
