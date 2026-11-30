package com.aiops.assistant.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 阿里云百炼 Embedding 配置。
 */
@Component
@ConfigurationProperties(prefix = "aiops.embedding")
public class EmbeddingProperties {

    private String model = "text-embedding-v4";

    private int dimension = 1024;

    private int batchSize = 10;

    private int maxInputChars = 6000;

    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }
    public int getDimension() { return dimension; }
    public void setDimension(int dimension) { this.dimension = dimension; }
    public int getBatchSize() { return batchSize; }
    public void setBatchSize(int batchSize) { this.batchSize = batchSize; }
    public int getMaxInputChars() { return maxInputChars; }
    public void setMaxInputChars(int maxInputChars) { this.maxInputChars = maxInputChars; }
}
