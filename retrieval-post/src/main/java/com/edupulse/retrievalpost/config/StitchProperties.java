package com.edupulse.retrievalpost.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Neighbor stitching settings (prefix {@code app.stitch}). */
@Component
@ConfigurationProperties(prefix = "app.stitch")
public class StitchProperties {

    /** Maximum tokens (cl100k_base) of the whole stitched context. */
    private int tokenBudget = 2000;

    /** Largest budget a request may ask for. */
    private int maxTokenBudget = 8000;

    /** Neighbors added on each side of a retrieved chunk (0 disables stitching). */
    private int window = 1;

    /** Shortest repeated text between two consecutive chunks that is treated as their overlap. */
    private int minOverlapChars = 20;

    public int getTokenBudget() { return tokenBudget; }
    public void setTokenBudget(int tokenBudget) { this.tokenBudget = tokenBudget; }
    public int getMaxTokenBudget() { return maxTokenBudget; }
    public void setMaxTokenBudget(int maxTokenBudget) { this.maxTokenBudget = maxTokenBudget; }
    public int getWindow() { return window; }
    public void setWindow(int window) { this.window = window; }
    public int getMinOverlapChars() { return minOverlapChars; }
    public void setMinOverlapChars(int minOverlapChars) { this.minOverlapChars = minOverlapChars; }
}
