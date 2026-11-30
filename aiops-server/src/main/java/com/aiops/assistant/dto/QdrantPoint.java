package com.aiops.assistant.dto;

import java.util.List;

/**
 * 写入 Qdrant 的向量点；payload 仅保存检索与定位所需元数据，不保存正文。
 */
public class QdrantPoint {

    private String id;
    private List<Double> vector;
    private Long knowledgeId;
    private Long chunkId;
    private long revision;
    private int chunkIndex;
    private String heading;

    public QdrantPoint() {
    }

    public QdrantPoint(String id, List<Double> vector, Long knowledgeId, Long chunkId,
                       long revision, int chunkIndex, String heading) {
        this.id = id;
        this.vector = vector;
        this.knowledgeId = knowledgeId;
        this.chunkId = chunkId;
        this.revision = revision;
        this.chunkIndex = chunkIndex;
        this.heading = heading;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public List<Double> getVector() { return vector; }
    public void setVector(List<Double> vector) { this.vector = vector; }
    public Long getKnowledgeId() { return knowledgeId; }
    public void setKnowledgeId(Long knowledgeId) { this.knowledgeId = knowledgeId; }
    public Long getChunkId() { return chunkId; }
    public void setChunkId(Long chunkId) { this.chunkId = chunkId; }
    public long getRevision() { return revision; }
    public void setRevision(long revision) { this.revision = revision; }
    public int getChunkIndex() { return chunkIndex; }
    public void setChunkIndex(int chunkIndex) { this.chunkIndex = chunkIndex; }
    public String getHeading() { return heading; }
    public void setHeading(String heading) { this.heading = heading; }
}
