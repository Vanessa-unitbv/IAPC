package com.edupulse.retrievalpost.web;

import com.edupulse.retrievalpost.candidate.Candidate;
import com.edupulse.retrievalpost.candidate.UpstreamException;
import com.edupulse.retrievalpost.config.PipelineProperties;
import com.edupulse.retrievalpost.config.RerankProperties;
import com.edupulse.retrievalpost.config.StitchProperties;
import com.edupulse.retrievalpost.eval.GoldenSetLoader;
import com.edupulse.retrievalpost.eval.RerankEvaluator;
import com.edupulse.retrievalpost.pipeline.PostRetrievalPipeline;
import com.edupulse.retrievalpost.rerank.RankedCandidate;
import com.edupulse.retrievalpost.rerank.RerankOutcome;
import com.edupulse.retrievalpost.rerank.TeiReranker;
import com.edupulse.retrievalpost.stitch.ContextBlock;
import com.edupulse.retrievalpost.stitch.StitchResult;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The HTTP contract of the Story 4 endpoints, with the pipeline replaced by a mock. */
@WebMvcTest(value = PostRetrievalController.class, properties = "eureka.client.enabled=false")
@Import({PipelineProperties.class, RerankProperties.class, StitchProperties.class})
class PostRetrievalControllerTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private PostRetrievalPipeline pipeline;

    @MockitoBean
    private RerankEvaluator evaluator;

    @MockitoBean
    private GoldenSetLoader goldenSet;

    @MockitoBean
    private TeiReranker reranker;

    @Test
    void contextReturnsTheRerankedResultsAndTheStitchedBlocks() throws Exception {
        Candidate hit = new Candidate("deposit_guarantee_policy.pdf", 1, 0,
                "Eligible deposits are guaranteed up to EUR 100,000.", 0.58, Map.of("page", 1));
        PostRetrievalPipeline.Request request =
                new PostRetrievalPipeline.Request("deposit guarantee", Map.of(), 20, 5, true, 2000);
        RerankOutcome rerank = new RerankOutcome(List.of(new RankedCandidate(hit, 3, 0.97)), true, null, 850, 20);
        ContextBlock block = new ContextBlock("deposit_guarantee_policy.pdf", 1, "deposit_guarantee_policy.pdf",
                "static", null, 0, 1, 1, 2, List.of(1), 120, "Eligible deposits are guaranteed ...");
        when(pipeline.run(any())).thenReturn(new PostRetrievalPipeline.Result(request, List.of(hit), rerank,
                new StitchResult(List.of(block), 120, 2000, List.of(), List.of()), 900));

        mvc.perform(get("/retrieval/context").param("q", "deposit guarantee"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reranker.applied").value(true))
                .andExpect(jsonPath("$.reranker.latency_ms").value(850))
                .andExpect(jsonPath("$.results[0].rank").value(1))
                .andExpect(jsonPath("$.results[0].original_rank").value(3))
                .andExpect(jsonPath("$.results[0].doc_id").value("deposit_guarantee_policy.pdf"))
                .andExpect(jsonPath("$.context.tokens_used").value(120))
                .andExpect(jsonPath("$.context.blocks[0].chunk_to").value(1));
    }

    @Test
    void defaultsAndFiltersAreSentToThePipeline() throws Exception {
        when(pipeline.run(any())).thenReturn(emptyResult());

        mvc.perform(get("/retrieval/context").param("q", " deposit guarantee ").param("source_type", "static"))
                .andExpect(status().isOk());

        ArgumentCaptor<PostRetrievalPipeline.Request> captor =
                ArgumentCaptor.forClass(PostRetrievalPipeline.Request.class);
        verify(pipeline).run(captor.capture());
        PostRetrievalPipeline.Request sent = captor.getValue();
        assertEquals("deposit guarantee", sent.query());
        assertEquals(20, sent.candidates());
        assertEquals(5, sent.topK());
        assertEquals(true, sent.rerank());
        assertEquals(2000, sent.tokenBudget());
        assertEquals(Map.of("source_type", List.of("static")), sent.filters());
    }

    @Test
    void aMissingQuestionIs400() throws Exception {
        mvc.perform(get("/retrieval/context"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Invalid request"));
        verify(pipeline, never()).run(any());
    }

    @Test
    void outOfRangeNumbersAre400() throws Exception {
        mvc.perform(get("/retrieval/context").param("q", "x").param("k", "0")).andExpect(status().isBadRequest());
        mvc.perform(get("/retrieval/context").param("q", "x").param("k", "5").param("n", "3"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/retrieval/context").param("q", "x").param("rerank", "maybe"))
                .andExpect(status().isBadRequest());
        verify(pipeline, never()).run(any());
    }

    @Test
    void aFilterRejectedByRetrievalPreIs400AndAnUnreachableOneIs502() throws Exception {
        doThrow(new UpstreamException("retrieval-pre answered 400: unknown field", true, null))
                .when(pipeline).run(any());
        mvc.perform(get("/retrieval/context").param("q", "x").param("colour", "red"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Rejected by retrieval-pre"));

        doThrow(new UpstreamException("retrieval-pre is not reachable", false, null)).when(pipeline).run(any());
        mvc.perform(get("/retrieval/context").param("q", "x"))
                .andExpect(status().isBadGateway());
    }

    private static PostRetrievalPipeline.Result emptyResult() {
        PostRetrievalPipeline.Request request = new PostRetrievalPipeline.Request("x", Map.of(), 20, 5, true, 2000);
        return new PostRetrievalPipeline.Result(request, List.of(), new RerankOutcome(List.of(), true, null, 0, 0),
                new StitchResult(List.of(), 0, 2000, List.of(), List.of()), 1);
    }
}
