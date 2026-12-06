package com.edupulse.retrievalpre.search;

import com.edupulse.retrievalpre.config.RetrievalProperties;
import com.edupulse.retrievalpre.filter.FilterCondition;
import com.edupulse.retrievalpre.filter.MetadataFilter;
import com.edupulse.retrievalpre.normalize.QueryNormalizer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static com.edupulse.retrievalpre.filter.FilterField.DOC_ID;
import static com.edupulse.retrievalpre.filter.FilterField.PAGE;
import static com.edupulse.retrievalpre.filter.FilterField.SOURCE_TYPE;
import static com.edupulse.retrievalpre.filter.FilterOperator.EQ;
import static com.edupulse.retrievalpre.filter.FilterOperator.GTE;
import static com.edupulse.retrievalpre.filter.FilterOperator.IN;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The HTTP contract of the search endpoint, with the vector store replaced by a mock. */
@WebMvcTest(value = SearchController.class, properties = "eureka.client.enabled=false")
@Import({RetrievalProperties.class, QueryNormalizer.class})
class SearchControllerTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private SearchService searchService;

    @Test
    void requestWithoutFiltersRunsTheStandardFlow() throws Exception {
        when(searchService.search(eq("deposit guarantee"), eq(20), isNull())).thenReturn(List.of(
                new SearchHit("Eligible deposits are guaranteed up to EUR 100,000.",
                        Map.of("doc_id", "deposit_guarantee_policy.pdf", "page", 1, "version", 1, "is_latest", true), 0.82)));

        mvc.perform(get("/retrieval/search").param("q", "deposit guarantee"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.filter").value(nullValue()))
                .andExpect(jsonPath("$.applied_filter").value("is_latest == true"))
                .andExpect(jsonPath("$.count").value(1))
                .andExpect(jsonPath("$.results[0].doc_id").value("deposit_guarantee_policy.pdf"))
                .andExpect(jsonPath("$.results[0].score").value(0.82));
        verify(searchService).search("deposit guarantee", 20, null);
    }

    @Test
    void andFilterIsParsedIntoAValidatedObject() throws Exception {
        mvc.perform(get("/retrieval/search").param("q", "fees").param("k", "5")
                        .param("source_type", "static").param("page_gte", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.filter.match").value("all"))
                .andExpect(jsonPath("$.filter.conditions[1].field").value("page"))
                .andExpect(jsonPath("$.filter.conditions[1].operator").value("gte"))
                .andExpect(jsonPath("$.filter.conditions[1].value").value(3))
                .andExpect(jsonPath("$.applied_filter").value("(source_type == 'static' AND page >= 3) AND is_latest == true"));
        verify(searchService).search("fees", 5, MetadataFilter.all(
                FilterCondition.of(SOURCE_TYPE, EQ, "static"), FilterCondition.of(PAGE, GTE, 3)));
    }

    @Test
    void orFilterAcrossFieldsAndInListWithinOneField() throws Exception {
        mvc.perform(get("/retrieval/search").param("q", "fees").param("match", "any")
                        .param("doc_id_in", "a.pdf,b.pdf").param("source_type", "dynamic"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.applied_filter")
                        .value("(doc_id IN ['a.pdf', 'b.pdf'] OR source_type == 'dynamic') AND is_latest == true"));
        verify(searchService).search("fees", 20, MetadataFilter.any(
                FilterCondition.of(DOC_ID, IN, "a.pdf", "b.pdf"), FilterCondition.of(SOURCE_TYPE, EQ, "dynamic")));
    }

    @Test
    void invalidFilterReturns400ListingTheValidFields() throws Exception {
        mvc.perform(get("/retrieval/search").param("q", "fees").param("author", "Smith"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("Invalid filter"))
                .andExpect(jsonPath("$.details", contains("unknown filter field 'author'")))
                .andExpect(jsonPath("$.valid_fields", hasKey("doc_id")))
                .andExpect(jsonPath("$.valid_fields", hasKey("source_type")))
                .andExpect(jsonPath("$.valid_fields.page.operators", hasItem("gte")))
                .andExpect(jsonPath("$.syntax[0]", startsWith("field=value")));
        verify(searchService, never()).search(anyString(), anyInt(), any());
    }

    @Test
    void wrongOperatorOrValueTypeReturns400() throws Exception {
        mvc.perform(get("/retrieval/search").param("q", "fees").param("doc_id_gt", "a").param("page", "one"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.length()").value(2))
                .andExpect(jsonPath("$.valid_fields.doc_id.operators", contains("eq", "ne", "in", "nin")));
        verify(searchService, never()).search(anyString(), anyInt(), any());
    }

    @Test
    void missingQueryOrBadKReturns400() throws Exception {
        mvc.perform(get("/retrieval/search").param("source_type", "static"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details[0]").value("'q' (the search text) is required"));
        mvc.perform(get("/retrieval/search").param("q", "fees").param("k", "500"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details[0]").value("'k' must be a whole number from 1 to 50"));
    }

    @Test
    void theNormalizedQueryIsSearchedAndBothFormsAreReturned() throws Exception {
        mvc.perform(get("/retrieval/search").param("q", "Hi, could you please tell me the deposit guarantee limit??"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.query").value("Hi, could you please tell me the deposit guarantee limit??"))
                .andExpect(jsonPath("$.normalized_query").value("the deposit guarantee limit"))
                .andExpect(jsonPath("$.normalization_rules",
                        contains("strip-polite-prefixes", "strip-trailing-question-marks-and-polite-words")));
        verify(searchService).search("the deposit guarantee limit", 20, null);
    }

    @Test
    void queryWithNothingToSearchReturns400() throws Exception {
        mvc.perform(get("/retrieval/search").param("q", "\u200b\u0000"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details[0]").value("'q' has no searchable text"));
        verify(searchService, never()).search(anyString(), anyInt(), any());
    }

    @Test
    void filtersEndpointDescribesTheWhitelist() throws Exception {
        mvc.perform(get("/retrieval/filters"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid_fields.is_latest.type").value("boolean"))
                .andExpect(jsonPath("$.valid_fields.source_type.values", contains("static", "dynamic")));
    }
}
