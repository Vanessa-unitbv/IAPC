package com.edupulse.retrievalpre.search;

import com.edupulse.ragcommon.ChunkMetadata;
import com.edupulse.retrievalpre.config.RetrievalProperties;
import com.edupulse.retrievalpre.filter.FilterCondition;
import com.edupulse.retrievalpre.filter.FilterExpressionMapper;
import com.edupulse.retrievalpre.filter.MetadataFilter;
import com.edupulse.retrievalpre.filter.MetadataFilterParser;
import com.edupulse.retrievalpre.normalize.NormalizedQuery;
import com.edupulse.retrievalpre.normalize.QueryNormalizer;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Story 3: search with safe metadata filters (Task 1) and a normalized query text (Task 2). The text in {@code q}
 * is normalized by {@link QueryNormalizer} (courtesy phrases and trailing question marks removed) before it is
 * embedded. Every query parameter other than {@code q}, {@code k} and {@code match} is a filter, parsed by
 * {@link MetadataFilterParser}. Examples:
 * <pre>
 * GET /retrieval/search?q=deposit guarantee                                   standard flow (no filter)
 * GET /retrieval/search?q=fees&amp;source_type=static&amp;page_gte=3                    AND
 * GET /retrieval/search?q=fees&amp;match=any&amp;doc_id=a.pdf&amp;source_type=dynamic        OR
 * GET /retrieval/search?q=fees&amp;doc_id_in=a.pdf,b.pdf&amp;page_lte=5                  IN + AND
 * </pre>
 */
@RestController
@RequestMapping(value = "/retrieval", produces = SearchController.JSON_UTF8)
public class SearchController {

    /** Explicit charset: Windows PowerShell 5.1 decodes JSON without a charset as Latin-1 and garbles diacritics. */
    static final String JSON_UTF8 = "application/json;charset=UTF-8";

    static final int MAX_QUERY_LENGTH = 2000;

    private final SearchService searchService;
    private final QueryNormalizer normalizer;
    private final RetrievalProperties props;

    public SearchController(SearchService searchService, QueryNormalizer normalizer, RetrievalProperties props) {
        this.searchService = searchService;
        this.normalizer = normalizer;
        this.props = props;
    }

    @GetMapping("/search")
    public Map<String, Object> search(@RequestParam MultiValueMap<String, String> params) {
        String query = single(params, "q");
        if (query == null || query.isBlank()) {
            throw new InvalidRequestException("'q' (the search text) is required");
        }
        if (query.length() > MAX_QUERY_LENGTH) {
            throw new InvalidRequestException("'q' is longer than " + MAX_QUERY_LENGTH + " characters");
        }
        int topK = topK(single(params, "k"));
        MetadataFilter filter = MetadataFilterParser.parse(params);
        NormalizedQuery normalized = normalizer.normalize(query);
        if (normalized.normalized().isEmpty()) {
            throw new InvalidRequestException("'q' has no searchable text");
        }

        List<SearchHit> hits = searchService.search(normalized.normalized(), topK, filter);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("query", normalized.original());
        body.put("normalized_query", normalized.normalized());
        body.put("normalization_rules", normalized.appliedRules());
        body.put("k", topK);
        body.put("filter", filter == null ? null : describe(filter));
        body.put("applied_filter", FilterExpressionMapper.describe(filter));
        body.put("count", hits.size());
        body.put("results", hits.stream().map(SearchController::toJson).toList());
        return body;
    }

    /** The whitelist: valid fields, their types and operators, and the syntax. */
    @GetMapping("/filters")
    public Map<String, Object> filters() {
        return MetadataFilterParser.describeWhitelist();
    }

    private int topK(String raw) {
        if (raw == null) {
            return props.getTopK();
        }
        try {
            int k = Integer.parseInt(raw.strip());
            if (k >= 1 && k <= props.getMaxTopK()) {
                return k;
            }
        } catch (NumberFormatException e) {
            // reported below
        }
        throw new InvalidRequestException("'k' must be a whole number from 1 to " + props.getMaxTopK());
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

    private static Map<String, Object> describe(MetadataFilter filter) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("match", filter.match().name().toLowerCase());
        json.put("conditions", filter.conditions().stream().map(SearchController::describe).toList());
        return json;
    }

    private static Map<String, Object> describe(FilterCondition c) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("field", c.field().key());
        json.put("operator", c.operator().suffix());
        json.put("value", c.operator().takesList() ? c.values() : c.value());
        return json;
    }

    private static Map<String, Object> toJson(SearchHit hit) {
        Map<String, Object> md = hit.metadata();
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("doc_id", md.get(ChunkMetadata.DOC_ID));
        json.put("source", md.get(ChunkMetadata.SOURCE));
        json.put("source_type", md.get(ChunkMetadata.SOURCE_TYPE));
        json.put("version", md.get(ChunkMetadata.VERSION));
        json.put("is_latest", md.get(ChunkMetadata.IS_LATEST));
        json.put("page", md.get(ChunkMetadata.PAGE));
        json.put("page_end", md.get(ChunkMetadata.PAGE_END));
        json.put("chunk_index", md.get(ChunkMetadata.CHUNK_INDEX));
        json.put("score", hit.score());
        json.put("text", hit.text());
        return json;
    }
}
