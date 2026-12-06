package com.edupulse.retrievalpost.pipeline;

import com.edupulse.ragcommon.chunking.TokenCounter;
import com.edupulse.retrievalpost.candidate.Candidate;
import com.edupulse.retrievalpost.candidate.CandidateSource;
import com.edupulse.retrievalpost.rerank.RerankStep;
import com.edupulse.retrievalpost.rerank.Reranker;
import com.edupulse.retrievalpost.stitch.NeighborStitcher;
import com.edupulse.retrievalpost.stitch.StoredChunk;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PostRetrievalPipelineTest {

    private static final TokenCounter WORDS = text -> text.isBlank() ? 0 : text.strip().split("\\s+").length;

    private final List<StoredChunk> store = List.of(
            new StoredChunk("fees.pdf", 1, 0, "Card fees.", Map.of()),
            new StoredChunk("fees.pdf", 1, 1, "Account fees.", Map.of()),
            new StoredChunk("dgs.pdf", 1, 0, "Deposits are guaranteed up to EUR 100,000.", Map.of()),
            new StoredChunk("dgs.pdf", 1, 1, "Payout within 7 working days.", Map.of()));

    private final List<String> searches = new ArrayList<>();
    private final List<Map<String, List<String>>> passedFilters = new ArrayList<>();

    /** Vector order: the fee chunks first, the guarantee chunk last. */
    private final CandidateSource vectorSearch = (query, count, filters) -> {
        searches.add(query + "|" + count);
        passedFilters.add(filters);
        return List.of(
                new Candidate("fees.pdf", 1, 1, "Account fees.", 0.61, Map.of()),
                new Candidate("fees.pdf", 1, 0, "Card fees.", 0.60, Map.of()),
                new Candidate("dgs.pdf", 1, 0, "Deposits are guaranteed up to EUR 100,000.", 0.58, Map.of()));
    };

    /** Prefers texts that mention "guaranteed". */
    private final Reranker crossEncoder = (query, texts) -> {
        List<Reranker.RerankScore> scores = new ArrayList<>();
        for (int i = 0; i < texts.size(); i++) {
            scores.add(new Reranker.RerankScore(i, texts.get(i).contains("guaranteed") ? 0.9 : 0.1));
        }
        return scores;
    };

    private final NeighborStitcher stitcher = new NeighborStitcher((docId, version, from, to) -> store.stream()
            .filter(c -> c.docId().equals(docId) && c.version() == version
                    && c.chunkIndex() >= from && c.chunkIndex() <= to)
            .toList(), WORDS, 1, 20);

    private final PostRetrievalPipeline pipeline =
            new PostRetrievalPipeline(vectorSearch, new RerankStep(crossEncoder, true), stitcher);

    @Test
    void retrievesTheWideTopNRerankSToTopKAndStitchesTheContext() {
        PostRetrievalPipeline.Result result = pipeline.run(new PostRetrievalPipeline.Request(
                "deposit guarantee", Map.of("source_type", List.of("static")), 20, 1, true, 500));

        assertEquals(List.of("deposit guarantee|20"), searches);
        assertEquals(Map.of("source_type", List.of("static")), passedFilters.get(0));
        assertTrue(result.rerank().applied());
        assertEquals("dgs.pdf", result.rerank().top().get(0).candidate().docId());
        assertEquals(3, result.rerank().top().get(0).originalRank());
        assertEquals("Deposits are guaranteed up to EUR 100,000.\nPayout within 7 working days.",
                result.context().blocks().get(0).text());
    }

    @Test
    void withRerankOffTheVectorOrderIsKept() {
        PostRetrievalPipeline.Result result = pipeline.run(
                new PostRetrievalPipeline.Request("deposit guarantee", Map.of(), 20, 1, false, 500));

        assertFalse(result.rerank().applied());
        assertEquals("fees.pdf", result.rerank().top().get(0).candidate().docId());
        assertEquals("Card fees.\nAccount fees.", result.context().blocks().get(0).text());
    }
}
