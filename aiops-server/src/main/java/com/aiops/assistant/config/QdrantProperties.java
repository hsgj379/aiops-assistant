package com.aiops.assistant.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Qdrant 向量库配置。
 * 全部字段可通过环境变量覆盖，向量维度必须与 Embedding 输出一致。
 * 本机部署仅监听 127.0.0.1 且未启用鉴权，api-key 允许为空。
 */
@Component
@ConfigurationProperties(prefix = "aiops.qdrant")
public class QdrantProperties {

    /** REST 地址，例如 http://127.0.0.1:6333 */
    private String url = "http://127.0.0.1:6333";

    /** 知识库集合名，带版本号便于更换 Embedding 维度时重建 */
    private String collection = "aiops_knowledge_v1";

    /** 向量维度，必须与 Embedding 模型输出一致 */
    private int vectorSize = 1024;

    /** 当前检索阈值与排序语义仅支持 Cosine。 */
    private String distance = "Cosine";

    /** 可选 API Key，为空表示未启用鉴权 */
    private String apiKey;

    public boolean isAuthEnabled() {
        return apiKey != null && !apiKey.trim().isEmpty();
    }

    public String getUrl() { return url; }
    public void setUrl(String url) { this.url = url; }
    public String getCollection() { return collection; }
    public void setCollection(String collection) { this.collection = collection; }
    public int getVectorSize() { return vectorSize; }
    public void setVectorSize(int vectorSize) { this.vectorSize = vectorSize; }
    public String getDistance() { return distance; }
    public void setDistance(String distance) {
        if (distance == null || !"Cosine".equalsIgnoreCase(distance.trim())) {
            throw new IllegalArgumentException("Qdrant 距离度量仅支持 Cosine");
        }
        this.distance = "Cosine";
    }
    public String getApiKey() { return apiKey; }
    public void setApiKey(String apiKey) { this.apiKey = apiKey; }
}
