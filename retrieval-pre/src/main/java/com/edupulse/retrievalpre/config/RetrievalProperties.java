package com.edupulse.retrievalpre.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Search settings (prefix {@code app.retrieval}). */
@Component
@ConfigurationProperties(prefix = "app.retrieval")
public class RetrievalProperties {

    /** Results returned when the request has no {@code k}. */
    private int topK = 20;

    /** Largest {@code k} a request may ask for. */
    private int maxTopK = 50;

    /** Minimum cosine similarity (0..1) of a returned chunk. */
    private double similarityThreshold = 0.30;

    public int getTopK() { return topK; }
    public void setTopK(int topK) { this.topK = topK; }
    public int getMaxTopK() { return maxTopK; }
    public void setMaxTopK(int maxTopK) { this.maxTopK = maxTopK; }
    public double getSimilarityThreshold() { return similarityThreshold; }
    public void setSimilarityThreshold(double similarityThreshold) { this.similarityThreshold = similarityThreshold; }
}
