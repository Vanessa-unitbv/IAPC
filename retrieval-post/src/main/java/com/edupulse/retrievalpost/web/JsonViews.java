package com.edupulse.retrievalpost.web;

import com.edupulse.ragcommon.ChunkMetadata;
import com.edupulse.retrievalpost.candidate.Candidate;
import com.edupulse.retrievalpost.eval.EvalReport;
import com.edupulse.retrievalpost.pipeline.PostRetrievalPipeline;
import com.edupulse.retrievalpost.rerank.RankedCandidate;
import com.edupulse.retrievalpost.rerank.RerankOutcome;
import com.edupulse.retrievalpost.stitch.ContextBlock;
import com.edupulse.retrievalpost.stitch.StitchResult;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** JSON bodies of the endpoints, with snake_case keys like the other services. */
final class JsonViews {

    private JsonViews() {
    }

    static Map<String, Object> context(PostRetrievalPipeline.Result result, String configuredModel) {
        RerankOutcome rerank = result.rerank();
        Map<String, Object> reranker = new LinkedHashMap<>();
        reranker.put("applied", rerank.applied());
        reranker.put("model", configuredModel);
        reranker.put("candidates", rerank.candidateCount());
        reranker.put("latency_ms", rerank.latencyMs());
        reranker.put("fallback_reason", rerank.fallbackReason());

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("query", result.request().query());
        body.put("filters", result.request().filters());
        body.put("k", result.request().topK());
        body.put("candidates", result.candidates().size());
        body.put("reranker", reranker);
        List<Map<String, Object>> results = new ArrayList<>();
        for (int i = 0; i < rerank.top().size(); i++) {
            results.add(result(rerank.top().get(i), i + 1));
        }
        body.put("results", results);
        body.put("context", context(result.context()));
        body.put("total_ms", result.totalMs());
        return body;
    }

    static Map<String, Object> result(RankedCandidate ranked, int rank) {
        Candidate c = ranked.candidate();
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("rank", rank);
        json.put("original_rank", ranked.originalRank());
        json.put("rerank_score", ranked.rerankScore());
        json.put("vector_score", c.score());
        json.put("doc_id", c.docId());
        json.put("version", c.version());
        json.put("chunk_index", c.chunkIndex());
        json.put("page", c.fields().get(ChunkMetadata.PAGE));
        json.put("page_end", c.fields().get(ChunkMetadata.PAGE_END));
        json.put("source", c.fields().get(ChunkMetadata.SOURCE));
        json.put("source_type", c.fields().get(ChunkMetadata.SOURCE_TYPE));
        json.put("text", c.text());
        return json;
    }

    static Map<String, Object> context(StitchResult stitch) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("token_budget", stitch.tokenBudget());
        json.put("tokens_used", stitch.tokensUsed());
        json.put("skipped_hits", stitch.skippedHits());
        json.put("warnings", stitch.warnings());
        json.put("blocks", stitch.blocks().stream().map(JsonViews::block).toList());
        return json;
    }

    static Map<String, Object> block(ContextBlock b) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("doc_id", b.docId());
        json.put("version", b.version());
        json.put("source", b.source());
        json.put("source_type", b.sourceType());
        json.put("title", b.title());
        json.put("chunk_from", b.chunkFrom());
        json.put("chunk_to", b.chunkTo());
        json.put("page_start", b.pageStart());
        json.put("page_end", b.pageEnd());
        json.put("hit_ranks", b.hitRanks());
        json.put("tokens", b.tokens());
        json.put("text", b.text());
        return json;
    }

    static Map<String, Object> eval(EvalReport report) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("questions", report.questions());
        json.put("candidates", report.candidates());
        json.put("k", report.topK());
        json.put("reranker_model", report.rerankerModel());
        json.put("without_rerank", metrics(report.withoutRerank()));
        json.put("with_rerank", metrics(report.withRerank()));
        Map<String, Object> change = new LinkedHashMap<>();
        change.put("recall_at_k", round(report.withRerank().recallAtK() - report.withoutRerank().recallAtK()));
        change.put("mrr_at_k", round(report.withRerank().mrrAtK() - report.withoutRerank().mrrAtK()));
        json.put("change", change);
        json.put("candidate_recall", report.candidateRecall());
        Map<String, Object> latency = new LinkedHashMap<>();
        latency.put("avg", report.rerankLatency().avgMs());
        latency.put("p50", report.rerankLatency().p50Ms());
        latency.put("p95", report.rerankLatency().p95Ms());
        latency.put("max", report.rerankLatency().maxMs());
        json.put("rerank_latency_ms", latency);
        json.put("fallbacks", report.fallbacks());
        json.put("no_candidates", report.noCandidates());
        json.put("details", report.details().stream().map(JsonViews::question).toList());
        return json;
    }

    private static Map<String, Object> metrics(EvalReport.Metrics m) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("recall_at_k", m.recallAtK());
        json.put("mrr_at_k", m.mrrAtK());
        return json;
    }

    private static Map<String, Object> question(EvalReport.QuestionResult q) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", q.id());
        json.put("question", q.question());
        json.put("candidates_found", q.candidatesFound());
        json.put("rank_in_candidates", q.rankInCandidates());
        json.put("rank_without_rerank", q.rankWithoutRerank());
        json.put("rank_with_rerank", q.rankWithRerank());
        json.put("reranked", q.reranked());
        json.put("fallback_reason", q.fallbackReason());
        json.put("rerank_ms", q.rerankMs());
        return json;
    }

    private static double round(double value) {
        return Math.round(value * 1000) / 1000.0;
    }

    /** A JSON object from alternating keys and values, for the status endpoint. */
    static Map<String, Object> of(Object... keyValues) {
        Map<String, Object> json = new LinkedHashMap<>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            json.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
        }
        return json;
    }
}
