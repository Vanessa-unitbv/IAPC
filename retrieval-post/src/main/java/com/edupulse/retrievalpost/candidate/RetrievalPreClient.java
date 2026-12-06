package com.edupulse.retrievalpost.candidate;

import org.springframework.core.ParameterizedTypeReference;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Gets the candidates from retrieval-pre (Story 3): {@code GET /retrieval/search?q=...&k=N&<filters>}. The query is
 * normalized and the filters are validated there, so Story 4 reuses Story 3 instead of searching on its own.
 * The base URL is resolved on every call (through Eureka in production), so a restarted retrieval-pre is found again.
 */
public class RetrievalPreClient implements CandidateSource {

    private static final ParameterizedTypeReference<Map<String, Object>> JSON_OBJECT =
            new ParameterizedTypeReference<>() {
            };

    private final RestClient restClient;
    private final Supplier<String> baseUrl;

    /** @param baseUrl gives the current base URL of retrieval-pre; may throw {@link UpstreamException} */
    public RetrievalPreClient(RestClient restClient, Supplier<String> baseUrl) {
        this.restClient = restClient;
        this.baseUrl = baseUrl;
    }

    @Override
    public List<Candidate> search(String query, int count, Map<String, List<String>> filters) {
        URI uri = searchUri(baseUrl.get(), query, count, filters);
        Map<String, Object> body;
        try {
            body = restClient.get().uri(uri).retrieve().body(JSON_OBJECT);
        } catch (RestClientResponseException e) {
            boolean clientError = e.getStatusCode().is4xxClientError();
            String detail = e.getResponseBodyAsString();
            throw new UpstreamException("retrieval-pre answered " + e.getStatusCode().value()
                    + (detail.isBlank() ? "" : ": " + detail), clientError, e);
        } catch (RestClientException e) {
            throw new UpstreamException("retrieval-pre is not reachable: " + e.getMessage(), false, e);
        }
        return parse(body);
    }

    /** Values are passed as URI variables, so spaces, diacritics and '+' are encoded correctly. */
    static URI searchUri(String baseUrl, String query, int count, Map<String, List<String>> filters) {
        UriComponentsBuilder builder = UriComponentsBuilder.fromUriString(baseUrl)
                .path("/retrieval/search")
                .queryParam("q", "{q}")
                .queryParam("k", count);
        Map<String, Object> values = new HashMap<>();
        values.put("q", query);
        int i = 0;
        for (Map.Entry<String, List<String>> filter : filters.entrySet()) {
            for (String value : filter.getValue()) {
                String name = "f" + i++;
                builder.queryParam(filter.getKey(), "{" + name + "}");
                values.put(name, value);
            }
        }
        return builder.encode().buildAndExpand(values).toUri();
    }

    @SuppressWarnings("unchecked")
    static List<Candidate> parse(Map<String, Object> body) {
        if (body == null || !(body.get("results") instanceof List<?> results)) {
            throw new UpstreamException("retrieval-pre answered without a 'results' list", false, null);
        }
        List<Candidate> candidates = new ArrayList<>(results.size());
        for (Object result : results) {
            if (result instanceof Map<?, ?> json) {
                candidates.add(Candidate.fromSearchResult((Map<String, Object>) json));
            }
        }
        return candidates;
    }
}
