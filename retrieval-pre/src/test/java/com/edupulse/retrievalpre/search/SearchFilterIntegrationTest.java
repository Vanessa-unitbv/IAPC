package com.edupulse.retrievalpre.search;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The filters against the real vector_store: the jsonpath that pgvector receives must select exactly the expected
 * chunks. Needs PostgreSQL (run with RUN_INTEGRATION_TESTS=true); the embedding model is a mock, so no API calls.
 *
 * <p>The test chunks share one embedding, which is also the query embedding (similarity 1), and use a document id
 * prefix unique to the run, so the real chunks in the table do not interfere (their similarity is close to 0).
 */
@SpringBootTest(properties = {
        "spring.ai.openai.api-key=integration-test-key",
        "eureka.client.enabled=false",
        "app.retrieval.similarity-threshold=0.9"
})
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "RUN_INTEGRATION_TESTS", matches = "true")
class SearchFilterIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private EmbeddingModel embeddingModel;

    private String prefix;
    private String a;
    private String b;
    private String web;

    @BeforeEach
    void setUp() {
        prefix = "it-filter-" + UUID.randomUUID() + "/";
        a = prefix + "a.pdf";
        b = prefix + "b.pdf";
        web = prefix + "web";
        float[] unit = unitVector();
        when(embeddingModel.embed(anyString())).thenReturn(unit);

        insert("a1", a, "static", 1, 1, true, 0);
        insert("a4", a, "static", 4, 1, true, 1);
        insert("b2", b, "static", 2, 1, true, 0);
        insert("web-v1", web, "dynamic", null, 1, false, 0);
        insert("web-v2", web, "dynamic", null, 2, true, 0);
    }

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM vector_store WHERE metadata->>'doc_id' LIKE ?", prefix + "%");
    }

    @Test
    void withoutFilterOnlyTheLatestVersionsAreSearched() throws Exception {
        expect(search(), "a1", "a4", "b2", "web-v2");
    }

    @Test
    void andFilter() throws Exception {
        expect(search().param("source_type", "static").param("page_gte", "2"), "a4", "b2");
    }

    @Test
    void inListCombinedWithAnd() throws Exception {
        expect(search().param("doc_id_in", a + "," + b).param("page_lt", "3"), "a1", "b2");
    }

    @Test
    void orFilterAcrossFields() throws Exception {
        expect(search().param("match", "any").param("doc_id", b).param("source_type", "dynamic"), "b2", "web-v2");
    }

    @Test
    void notInAndNotEqual() throws Exception {
        expect(search().param("doc_id_nin", web).param("page_ne", "4"), "a1", "b2");
    }

    @Test
    void anOlderVersionIsReachableOnlyWhenAskedFor() throws Exception {
        expect(search().param("doc_id", web).param("version", "1"), "web-v1");
        expect(search().param("doc_id", web).param("is_latest", "false"), "web-v1");
    }

    @Test
    void injectionAttemptsAreComparedAsPlainTextAndMatchNothing() throws Exception {
        expect(search().param("doc_id", a + "\" || $.source_type == \"static"));
        expect(search().param("doc_id", "' OR '1'='1"));
        expect(search().param("doc_id", "'; DROP TABLE vector_store; --"));
        // the table and the test chunks are still there
        expect(search().param("doc_id", a), "a1", "a4");
    }

    @Test
    void connectionsUseIterativeIndexScansSoSelectiveFiltersStillFillK() {
        // set by spring.datasource.hikari.connection-init-sql on every pooled connection
        assertEquals("strict_order", jdbcTemplate.queryForObject("SHOW hnsw.iterative_scan", String.class));
    }

    @Test
    void invalidFilterNeverReachesTheDatabase() throws Exception {
        mvc.perform(search().param("doc_id_like", "%"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.valid_fields.doc_id.operators").isArray());
    }

    // ---- helpers ----

    private MockHttpServletRequestBuilder search() {
        return get("/retrieval/search").param("q", "anything").param("k", "50");
    }

    /** The test chunks among the results, by their content. */
    private void expect(MockHttpServletRequestBuilder request, String... contents) throws Exception {
        String json = mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<String> ours = com.jayway.jsonpath.JsonPath.<List<java.util.Map<String, Object>>>read(json, "$.results")
                .stream()
                .filter(r -> String.valueOf(r.get("doc_id")).startsWith(prefix))
                .map(r -> String.valueOf(r.get("text")))
                .sorted()
                .toList();
        assertEquals(Arrays.stream(contents).sorted().toList(), ours, json);
    }

    private void insert(String content, String docId, String sourceType, Integer page, int version, boolean latest,
                        int chunkIndex) {
        String metadata = "{\"doc_id\": \"" + docId + "\", \"source_type\": \"" + sourceType + "\""
                + (page == null ? "" : ", \"page\": " + page)
                + ", \"version\": " + version + ", \"is_latest\": " + latest + ", \"chunk_index\": " + chunkIndex + "}";
        jdbcTemplate.update("INSERT INTO vector_store (id, content, metadata, embedding) "
                        + "VALUES (gen_random_uuid(), ?, CAST(? AS json), CAST(? AS vector))",
                content, metadata, Arrays.toString(toDoubles(unitVector())));
    }

    private static float[] unitVector() {
        float[] v = new float[1536];
        v[0] = 1f;
        return v;
    }

    private static double[] toDoubles(float[] v) {
        double[] d = new double[v.length];
        for (int i = 0; i < v.length; i++) {
            d[i] = v[i];
        }
        return d;
    }
}
