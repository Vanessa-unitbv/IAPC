package com.edupulse.retrievalpost.rerank;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Cross-encoder reranker served by Hugging Face Text Embeddings Inference (TEI), container {@code reranker} in
 * docker-compose. The model and its exact revision are pinned there (RERANKER_MODEL, RERANKER_MODEL_REVISION).
 *
 * <p>TEI API: {@code POST /rerank} with {@code {"query", "texts", "truncate", "raw_scores"}} answers
 * {@code [{"index": 3, "score": 0.97}, ...]}, and {@code GET /info} reports the served model_id and model_sha.
 * Texts are sent in batches of at most {@code batchSize} (TEI's default client batch limit is 32); with
 * {@code raw_scores=false} every score is a probability, so scores from different batches are comparable.
 * A chunk longer than the model can read is scored on its most relevant window ({@link PassageSelector}).
 */
public class TeiReranker implements Reranker {

    /** The HTTP calls, kept behind an interface so the request/response handling is tested without a server. */
    public interface Transport {
        List<Map<String, Object>> rerank(Map<String, Object> body);

        Map<String, Object> info();
    }

    private final Transport transport;
    private final int batchSize;
    private final String configuredModel;
    private final String configuredRevision;
    private final PassageSelector passages;

    /** Sends every text whole (no passage selection). */
    public TeiReranker(Transport transport, int batchSize, String configuredModel, String configuredRevision) {
        this(transport, batchSize, configuredModel, configuredRevision, new PassageSelector(0));
    }

    public TeiReranker(Transport transport, int batchSize, String configuredModel, String configuredRevision,
                       PassageSelector passages) {
        if (batchSize < 1) {
            throw new IllegalArgumentException("batchSize must be >= 1");
        }
        this.transport = transport;
        this.batchSize = batchSize;
        this.configuredModel = configuredModel;
        this.configuredRevision = configuredRevision;
        this.passages = passages;
    }

    @Override
    public List<RerankScore> rerank(String query, List<String> texts) {
        List<RerankScore> scores = new ArrayList<>(texts.size());
        for (int from = 0; from < texts.size(); from += batchSize) {
            List<String> batch = texts.subList(from, Math.min(texts.size(), from + batchSize)).stream()
                    .map(text -> passages.select(query, text))
                    .toList();
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("query", query);
            body.put("texts", batch);
            body.put("truncate", true);   // chunks longer than the model's 512 tokens are cut, not rejected
            body.put("raw_scores", false);
            List<Map<String, Object>> response;
            try {
                response = transport.rerank(body);
            } catch (RerankException e) {
                throw e;
            } catch (RuntimeException e) {
                throw new RerankException("Reranker request failed: " + e.getMessage(), e);
            }
            scores.addAll(parse(response, batch.size(), from));
        }
        return scores;
    }

    /** Checks that every text of the batch got exactly one finite score and shifts the indices by {@code offset}. */
    static List<RerankScore> parse(List<Map<String, Object>> response, int expected, int offset) {
        if (response == null || response.size() != expected) {
            throw new RerankException("Reranker returned " + (response == null ? 0 : response.size())
                    + " scores for " + expected + " texts");
        }
        List<RerankScore> scores = new ArrayList<>(expected);
        Set<Integer> seen = new HashSet<>();
        for (Map<String, Object> item : response) {
            if (!(item.get("index") instanceof Number index) || !(item.get("score") instanceof Number score)) {
                throw new RerankException("Reranker returned an item without a numeric index and score: " + item);
            }
            int i = index.intValue();
            double s = score.doubleValue();
            if (i < 0 || i >= expected || !seen.add(i) || !Double.isFinite(s)) {
                throw new RerankException("Reranker returned an invalid score: " + item);
            }
            scores.add(new RerankScore(offset + i, s));
        }
        return scores;
    }

    @Override
    public String describeModel() {
        Map<String, Object> info = info();
        Object served = info.get("served_model");
        return served != null ? served.toString() : configuredModel + "@" + configuredRevision + " (not reachable)";
    }

    /** Configured model and revision, what TEI actually serves, and whether the two match. */
    public Map<String, Object> info() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("configured_model", configuredModel);
        result.put("configured_revision", configuredRevision);
        try {
            Map<String, Object> live = transport.info();
            Object modelId = live.get("model_id");
            Object modelSha = live.get("model_sha");
            result.put("served_model", modelId + "@" + modelSha);
            result.put("tei_version", live.get("version"));
            result.put("max_input_length", live.get("max_input_length"));
            result.put("pinned", configuredModel != null && configuredModel.equals(modelId)
                    && configuredRevision != null && configuredRevision.equals(modelSha));
            result.put("reachable", true);
        } catch (RuntimeException e) {
            result.put("reachable", false);
            result.put("error", e.getMessage());
        }
        return result;
    }
}
