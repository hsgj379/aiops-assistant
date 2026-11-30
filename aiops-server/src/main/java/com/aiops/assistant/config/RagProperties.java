package com.aiops.assistant.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "aiops.rag")
public class RagProperties {

    private int topK = 5;
    private int maxTopK = 10;
    private double scoreThreshold = 0.35D;
    private int maxKnowledgeBases = 5;
    private int maxContextChars = 12000;
    private int maxChunksPerDocument = 500;
    private int indexMaxAttempts = 3;
    private long indexRetryDelayMs = 15000L;
    private long recoveryStaleMs = 300000L;

    public int getTopK() { return topK; }
    public void setTopK(int topK) { this.topK = topK; }
    public int getMaxTopK() { return maxTopK; }
    public void setMaxTopK(int maxTopK) { this.maxTopK = maxTopK; }
    public double getScoreThreshold() { return scoreThreshold; }
    public void setScoreThreshold(double scoreThreshold) { this.scoreThreshold = scoreThreshold; }
    public int getMaxKnowledgeBases() { return maxKnowledgeBases; }
    public void setMaxKnowledgeBases(int maxKnowledgeBases) { this.maxKnowledgeBases = maxKnowledgeBases; }
    public int getMaxContextChars() { return maxContextChars; }
    public void setMaxContextChars(int maxContextChars) { this.maxContextChars = maxContextChars; }
    public int getMaxChunksPerDocument() { return maxChunksPerDocument; }
    public void setMaxChunksPerDocument(int maxChunksPerDocument) { this.maxChunksPerDocument = maxChunksPerDocument; }
    public int getIndexMaxAttempts() { return indexMaxAttempts; }
    public void setIndexMaxAttempts(int indexMaxAttempts) { this.indexMaxAttempts = indexMaxAttempts; }
    public long getIndexRetryDelayMs() { return indexRetryDelayMs; }
    public void setIndexRetryDelayMs(long indexRetryDelayMs) { this.indexRetryDelayMs = indexRetryDelayMs; }
    public long getRecoveryStaleMs() { return recoveryStaleMs; }
    public void setRecoveryStaleMs(long recoveryStaleMs) { this.recoveryStaleMs = recoveryStaleMs; }
}
