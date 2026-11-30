package com.aiops.assistant.dto;

/**
 * Qdrant 检索结果，不包含向量或知识正文。
 */
public class QdrantSearchResult {

    private Long chunkId;
    private Long knowledgeId;
    private long revision;
    private int chunkIndex;
    private String heading;
    private double score;

    public QdrantSearchResult() {
    }

    public QdrantSearchResult(Long chunkId, Long knowledgeId, long revision,
                              int chunkIndex, String heading, double score) {
        this.chunkId = chunkId;
        this.knowledgeId = knowledgeId;
        this.revision = revision;
        this.chunkIndex = chunkIndex;
        this.heading = heading;
        this.score = score;
    }

    public Long getChunkId() { return chunkId; }
    public void setChunkId(Long chunkId) { this.chunkId = chunkId; }
    public Long getKnowledgeId() { return knowledgeId; }
    public void setKnowledgeId(Long knowledgeId) { this.knowledgeId = knowledgeId; }
    public long getRevision() { return revision; }
    public void setRevision(long revision) { this.revision = revision; }
    public int getChunkIndex() { return chunkIndex; }
    public void setChunkIndex(int chunkIndex) { this.chunkIndex = chunkIndex; }
    public String getHeading() { return heading; }
    public void setHeading(String heading) { this.heading = heading; }
    public double getScore() { return score; }
    public void setScore(double score) { this.score = score; }
}
