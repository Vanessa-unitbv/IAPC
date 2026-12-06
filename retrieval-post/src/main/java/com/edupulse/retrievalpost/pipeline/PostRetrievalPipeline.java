package com.edupulse.retrievalpost.pipeline;

import com.edupulse.retrievalpost.candidate.Candidate;
import com.edupulse.retrievalpost.candidate.CandidateSource;
import com.edupulse.retrievalpost.rerank.RerankOutcome;
import com.edupulse.retrievalpost.rerank.RerankStep;
import com.edupulse.retrievalpost.stitch.NeighborStitcher;
import com.edupulse.retrievalpost.stitch.StitchResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;

/**
 * Story 4 pipeline: wide top-N from the vector search (retrieval-pre, with Story 3 normalization and filters)
 * → cross-encoder rerank to top-k (Task 1) → neighbor stitching within a token budget (Task 2).
 */
public class PostRetrievalPipeline {

    private static final Logger log = LoggerFactory.getLogger(PostRetrievalPipeline.class);

    /**
     * @param candidates  how many chunks to retrieve before reranking (top-N)
     * @param topK        how many to keep after reranking
     * @param rerank      false skips the reranker for this request (used to compare with and without it)
     * @param tokenBudget maximum tokens of the stitched context
     */
    public record Request(String query, Map<String, List<String>> filters, int candidates, int topK, boolean rerank,
                          int tokenBudget) {
        public Request {
            filters = filters == null ? Map.of() : Map.copyOf(filters);
        }
    }

    /** What the pipeline produced, step by step. */
    public record Result(Request request, List<Candidate> candidates, RerankOutcome rerank, StitchResult context,
                         long totalMs) {
    }

    private final CandidateSource candidateSource;
    private final RerankStep rerankStep;
    private final NeighborStitcher stitcher;

    public PostRetrievalPipeline(CandidateSource candidateSource, RerankStep rerankStep, NeighborStitcher stitcher) {
        this.candidateSource = candidateSource;
        this.rerankStep = rerankStep;
        this.stitcher = stitcher;
    }

    public Result run(Request request) {
        long start = System.nanoTime();
        List<Candidate> candidates = candidateSource.search(request.query(), request.candidates(), request.filters());
        RerankOutcome rerank = request.rerank()
                ? rerankStep.apply(request.query(), candidates, request.topK())
                : rerankStep.keepOrder(candidates, request.topK(), "reranking switched off for this request", 0);
        StitchResult context = stitcher.stitch(rerank.candidates(), request.tokenBudget());
        long total = (System.nanoTime() - start) / 1_000_000;
        log.info("Post-retrieval: {} candidates, reranked={} ({} ms), {} blocks, {}/{} tokens, {} ms in total",
                candidates.size(), rerank.applied(), rerank.latencyMs(), context.blocks().size(),
                context.tokensUsed(), context.tokenBudget(), total);
        return new Result(request, candidates, rerank, context, total);
    }
}
