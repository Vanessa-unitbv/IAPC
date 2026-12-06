package com.edupulse.retrievalpost.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Pipeline settings (prefix {@code app.pipeline}). */
@Component
@ConfigurationProperties(prefix = "app.pipeline")
public class PipelineProperties {

    /** Eureka service id of retrieval-pre; its address is looked up on every request. */
    private String retrievalPreServiceId = "retrieval-pre";

    /** Fixed base URL of retrieval-pre (for example http://localhost:8083); empty means "find it in Eureka". */
    private String retrievalPreUrl = "";

    /** Read timeout of a call to retrieval-pre (it embeds the question, so it calls the LLM API). */
    private int retrievalPreTimeoutSeconds = 30;

    /** Chunks retrieved before reranking (top-N). */
    private int candidates = 20;

    /** Largest top-N a request may ask for (retrieval-pre accepts at most 50). */
    private int maxCandidates = 50;

    /** Chunks kept after reranking (top-k). */
    private int topK = 5;

    /** Largest top-k a request may ask for. */
    private int maxTopK = 20;

    /** Golden set used by POST /retrieval/eval/rerank. */
    private String goldenSet = "classpath:eval/golden-set.json";

    public String getRetrievalPreServiceId() { return retrievalPreServiceId; }
    public void setRetrievalPreServiceId(String retrievalPreServiceId) { this.retrievalPreServiceId = retrievalPreServiceId; }
    public int getRetrievalPreTimeoutSeconds() { return retrievalPreTimeoutSeconds; }
    public void setRetrievalPreTimeoutSeconds(int retrievalPreTimeoutSeconds) { this.retrievalPreTimeoutSeconds = retrievalPreTimeoutSeconds; }
    public String getRetrievalPreUrl() { return retrievalPreUrl; }
    public void setRetrievalPreUrl(String retrievalPreUrl) { this.retrievalPreUrl = retrievalPreUrl; }
    public int getCandidates() { return candidates; }
    public void setCandidates(int candidates) { this.candidates = candidates; }
    public int getMaxCandidates() { return maxCandidates; }
    public void setMaxCandidates(int maxCandidates) { this.maxCandidates = maxCandidates; }
    public int getTopK() { return topK; }
    public void setTopK(int topK) { this.topK = topK; }
    public int getMaxTopK() { return maxTopK; }
    public void setMaxTopK(int maxTopK) { this.maxTopK = maxTopK; }
    public String getGoldenSet() { return goldenSet; }
    public void setGoldenSet(String goldenSet) { this.goldenSet = goldenSet; }
}
