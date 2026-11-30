package com.aiops.assistant.entity;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.GeneratedValue;
import javax.persistence.GenerationType;
import javax.persistence.Id;
import javax.persistence.Table;
import java.time.LocalDateTime;

/**
 * 知识库文档实体，对应 knowledge_bases 表；索引字段用于版本切换与失败恢复。
 *
 * 刻意不映射的三列：
 * - tags_json：MySQL JSON 类型，Hibernate 5.6 原生映射需要额外依赖，本阶段无读写需求，留 NULL；
 * - embedding_id / embedding_qdrant_id：早期遗留的自由字符串列，向量归属已改为
 *   knowledge_chunks.vector_id，本阶段起不再写入。
 *
 * created_at / updated_at 由数据库默认值维护，JPA 不插入也不更新。
 */
@Entity
@Table(name = "knowledge_bases")
public class KnowledgeBase {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "title", nullable = false, length = 256)
    private String title;

    @Column(name = "description", length = 1024)
    private String description;

    @Column(name = "category", length = 64)
    private String category;

    /** MEDIUMTEXT，必须显式声明列类型，否则 validate 会按 varchar(255) 校验失败 */
    @Column(name = "content", nullable = false, columnDefinition = "MEDIUMTEXT")
    private String content;

    @Column(name = "content_type", nullable = false, length = 16)
    private String contentType = "MARKDOWN";

    @Column(name = "source", length = 64)
    private String source;

    @Column(name = "source_url", length = 512)
    private String sourceUrl;

    @Column(name = "creator_id")
    private Long creatorId;

    /** TINYINT，用 Byte 映射以保证 validate 通过；1 公开，0 私有 */
    @Column(name = "is_public", nullable = false)
    private Byte isPublic = 1;

    @Column(name = "view_count", nullable = false)
    private Integer viewCount = 0;

    @Column(name = "content_hash", length = 64, columnDefinition = "CHAR(64)")
    private String contentHash;

    @Column(name = "indexed_hash", length = 64, columnDefinition = "CHAR(64)")
    private String indexedHash;

    @Column(name = "active_revision", nullable = false)
    private Long activeRevision = 0L;

    @Column(name = "index_status", nullable = false, length = 16)
    private String indexStatus = "PENDING";

    @Column(name = "index_error", length = 512)
    private String indexError;

    @Column(name = "indexed_at")
    private LocalDateTime indexedAt;

    @Column(name = "created_at", insertable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", insertable = false, updatable = false)
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }
    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }
    public String getContentType() { return contentType; }
    public void setContentType(String contentType) { this.contentType = contentType; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public String getSourceUrl() { return sourceUrl; }
    public void setSourceUrl(String sourceUrl) { this.sourceUrl = sourceUrl; }
    public Long getCreatorId() { return creatorId; }
    public void setCreatorId(Long creatorId) { this.creatorId = creatorId; }
    public Byte getIsPublic() { return isPublic; }
    public void setIsPublic(Byte isPublic) { this.isPublic = isPublic; }
    public Integer getViewCount() { return viewCount; }
    public void setViewCount(Integer viewCount) { this.viewCount = viewCount; }
    public String getContentHash() { return contentHash; }
    public void setContentHash(String contentHash) { this.contentHash = contentHash; }
    public String getIndexedHash() { return indexedHash; }
    public void setIndexedHash(String indexedHash) { this.indexedHash = indexedHash; }
    public Long getActiveRevision() { return activeRevision; }
    public void setActiveRevision(Long activeRevision) { this.activeRevision = activeRevision; }
    public String getIndexStatus() { return indexStatus; }
    public void setIndexStatus(String indexStatus) { this.indexStatus = indexStatus; }
    public String getIndexError() { return indexError; }
    public void setIndexError(String indexError) { this.indexError = indexError; }
    public LocalDateTime getIndexedAt() { return indexedAt; }
    public void setIndexedAt(LocalDateTime indexedAt) { this.indexedAt = indexedAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
