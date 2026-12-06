package com.edupulse.retrievalpost.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Reranker settings (prefix {@code app.rerank}); the model itself runs in the {@code reranker} container. */
@Component
@ConfigurationProperties(prefix = "app.rerank")
public class RerankProperties {

    /** false keeps the vector-search order (the pipeline still works without the reranker container). */
    private boolean enabled = true;

    /** Base URL of the Text Embeddings Inference server. */
    private String url = "http://localhost:8085";

    /** Model the reranker container must serve; reported and checked by GET /retrieval/status. */
    private String model = "BAAI/bge-reranker-base";

    /** Pinned Hugging Face revision (commit) of the model. */
    private String revision = "2cfc18c9415c912f9d8155881c133215df768a70";

    /** Read timeout of one rerank call; on timeout the vector-search order is kept. */
    private int timeoutSeconds = 30;

    /** Texts per request (TEI accepts at most 32 by default). */
    private int batchSize = 32;

    /**
     * Longer chunks are scored on their most relevant window of this many characters, because the model reads at most
     * 512 tokens (about 1,800 characters); 0 sends chunks whole.
     */
    private int maxPassageChars = 1600;

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getUrl() { return url; }
    public void setUrl(String url) { this.url = url; }
    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }
    public String getRevision() { return revision; }
    public void setRevision(String revision) { this.revision = revision; }
    public int getTimeoutSeconds() { return timeoutSeconds; }
    public void setTimeoutSeconds(int timeoutSeconds) { this.timeoutSeconds = timeoutSeconds; }
    public int getBatchSize() { return batchSize; }
    public void setBatchSize(int batchSize) { this.batchSize = batchSize; }
    public int getMaxPassageChars() { return maxPassageChars; }
    public void setMaxPassageChars(int maxPassageChars) { this.maxPassageChars = maxPassageChars; }
}
