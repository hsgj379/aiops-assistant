package com.aiops.assistant.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Markdown 分块参数，长度均按 Java 字符数计算。
 */
@Component
@ConfigurationProperties(prefix = "aiops.rag.chunk")
public class RagChunkProperties {

    private int targetSize = 800;
    private int maxSize = 1200;
    private int overlap = 100;

    public int getTargetSize() {
        return targetSize;
    }

    public void setTargetSize(int targetSize) {
        this.targetSize = Math.max(1, targetSize);
        if (maxSize < this.targetSize) {
            maxSize = this.targetSize;
        }
        if (overlap >= this.targetSize) {
            overlap = this.targetSize - 1;
        }
    }

    public int getMaxSize() {
        return maxSize;
    }

    public void setMaxSize(int maxSize) {
        this.maxSize = Math.max(targetSize, maxSize);
    }

    public int getOverlap() {
        return overlap;
    }

    public void setOverlap(int overlap) {
        this.overlap = Math.max(0, Math.min(overlap, targetSize - 1));
    }
}
