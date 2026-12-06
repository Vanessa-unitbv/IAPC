package com.edupulse.retrievalpost.web;

import com.edupulse.retrievalpost.config.PipelineProperties;
import com.edupulse.retrievalpost.config.RerankProperties;
import com.edupulse.retrievalpost.config.StitchProperties;
import com.edupulse.retrievalpost.eval.GoldenSetLoader;
import com.edupulse.retrievalpost.eval.RerankEvaluator;
import com.edupulse.retrievalpost.pipeline.PostRetrievalPipeline;
import com.edupulse.retrievalpost.rerank.TeiReranker;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Story 4 endpoints. Through the gateway: {@code http://localhost:8080/retrieval-post/retrieval/...}
 * <pre>
 * GET  /retrieval/context?q=...                    top-20 → rerank → top-5 → stitched context
 * GET  /retrieval/context?q=...&amp;rerank=false       the same without the reranker (vector order)
 * GET  /retrieval/context?q=...&amp;source_type=static any Story 3 filter is passed on to retrieval-pre
 * POST /retrieval/eval/rerank                      golden set: recall@k and MRR@k with and without reranking
 * GET  /retrieval/status                           settings and the model the reranker container serves
 * </pre>
 */
@RestController
@RequestMapping(value = "/retrieval", produces = PostRetrievalController.JSON_UTF8)
public class PostRetrievalController {

    /** Explicit charset: Windows PowerShell 5.1 decodes JSON without a charset as Latin-1 and garbles diacritics. */
    static final String JSON_UTF8 = "application/json;charset=UTF-8";

    static final int MAX_QUERY_LENGTH = 2000;

    /** Parameters of this service; every other parameter is a Story 3 filter passed on to retrieval-pre. */
    static final Set<String> OWN_PARAMETERS = Set.of("q", "k", "n", "rerank", "budget");

    private static final Pattern FILTER_NAME = Pattern.compile("[A-Za-z0-9_.-]{1,64}");

    private final PostRetrievalPipeline pipeline;
    private final RerankEvaluator evaluator;
    private final GoldenSetLoader goldenSet;
    private final TeiReranker reranker;
    private final PipelineProperties pipelineProps;
    private final RerankProperties rerankProps;
    private final StitchProperties stitchProps;

    public PostRetrievalController(PostRetrievalPipeline pipeline, RerankEvaluator evaluator,
                                   GoldenSetLoader goldenSet, TeiReranker reranker,
                                   PipelineProperties pipelineProps, RerankProperties rerankProps,
                                   StitchProperties stitchProps) {
        this.pipeline = pipeline;
        this.evaluator = evaluator;
        this.goldenSet = goldenSet;
        this.reranker = reranker;
        this.pipelineProps = pipelineProps;
        this.rerankProps = rerankProps;
        this.stitchProps = stitchProps;
    }

    @GetMapping("/context")
    public Map<String, Object> context(@RequestParam MultiValueMap<String, String> params) {
        String query = single(params, "q");
        if (query == null || query.isBlank()) {
            throw new InvalidRequestException("'q' (the question) is required");
        }
        if (query.length() > MAX_QUERY_LENGTH) {
            throw new InvalidRequestException("'q' is longer than " + MAX_QUERY_LENGTH + " characters");
        }
        int k = topK(params);
        int n = candidates(params, k);
        boolean rerank = bool(params, "rerank", true);
        int budget = number(params, "budget", stitchProps.getTokenBudget(), 1, stitchProps.getMaxTokenBudget());

        PostRetrievalPipeline.Result result = pipeline.run(
                new PostRetrievalPipeline.Request(query.strip(), filters(params), n, k, rerank, budget));
        return JsonViews.context(result, rerankProps.getModel() + "@" + rerankProps.getRevision());
    }

    @PostMapping("/eval/rerank")
    public Map<String, Object> evaluate(@RequestParam MultiValueMap<String, String> params) {
        int k = topK(params);
        int n = candidates(params, k);
        return JsonViews.eval(evaluator.evaluate(goldenSet.load(), n, k));
    }

    @GetMapping("/status")
    public Map<String, Object> status() {
        Map<String, Object> rerankerStatus = new LinkedHashMap<>();
        rerankerStatus.put("enabled", rerankProps.isEnabled());
        rerankerStatus.put("url", rerankProps.getUrl());
        rerankerStatus.put("timeout_seconds", rerankProps.getTimeoutSeconds());
        rerankerStatus.putAll(reranker.info());

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("service", "retrieval-post");
        body.put("reranker", rerankerStatus);
        body.put("pipeline", JsonViews.of(
                "candidates", pipelineProps.getCandidates(),
                "top_k", pipelineProps.getTopK(),
                "retrieval_pre", pipelineProps.getRetrievalPreUrl().isBlank()
                        ? "eureka:" + pipelineProps.getRetrievalPreServiceId() : pipelineProps.getRetrievalPreUrl(),
                "golden_set", pipelineProps.getGoldenSet()));
        body.put("stitch", JsonViews.of(
                "token_budget", stitchProps.getTokenBudget(),
                "window", stitchProps.getWindow(),
                "min_overlap_chars", stitchProps.getMinOverlapChars()));
        return body;
    }

    private int topK(MultiValueMap<String, String> params) {
        return number(params, "k", pipelineProps.getTopK(), 1, pipelineProps.getMaxTopK());
    }

    /** top-N: at least k (the reranker can only keep what was retrieved). */
    private int candidates(MultiValueMap<String, String> params, int k) {
        int fallback = Math.min(pipelineProps.getMaxCandidates(), Math.max(pipelineProps.getCandidates(), k));
        return number(params, "n", fallback, k, pipelineProps.getMaxCandidates());
    }

    /** Every parameter that is not one of ours is a Story 3 filter; retrieval-pre validates it. */
    static Map<String, List<String>> filters(MultiValueMap<String, String> params) {
        Map<String, List<String>> filters = new LinkedHashMap<>();
        params.forEach((name, values) -> {
            if (!OWN_PARAMETERS.contains(name)) {
                if (!FILTER_NAME.matcher(name).matches()) {
                    throw new InvalidRequestException("'" + name + "' is not a valid parameter name");
                }
                filters.put(name, List.copyOf(values));
            }
        });
        return filters;
    }

    private static int number(MultiValueMap<String, String> params, String name, int fallback, int min, int max) {
        String raw = single(params, name);
        if (raw == null) {
            return fallback;
        }
        try {
            int value = Integer.parseInt(raw.strip());
            if (value >= min && value <= max) {
                return value;
            }
        } catch (NumberFormatException e) {
            // reported below
        }
        throw new InvalidRequestException("'" + name + "' must be a whole number from " + min + " to " + max);
    }

    private static boolean bool(MultiValueMap<String, String> params, String name, boolean fallback) {
        String raw = single(params, name);
        if (raw == null) {
            return fallback;
        }
        return switch (raw.strip().toLowerCase(java.util.Locale.ROOT)) {
            case "true" -> true;
            case "false" -> false;
            default -> throw new InvalidRequestException("'" + name + "' must be true or false");
        };
    }

    private static String single(MultiValueMap<String, String> params, String name) {
        List<String> values = params.get(name);
        if (values == null || values.isEmpty()) {
            return null;
        }
        if (values.size() > 1) {
            throw new InvalidRequestException("'" + name + "' is given " + values.size() + " times; give it once");
        }
        return values.get(0);
    }
}
