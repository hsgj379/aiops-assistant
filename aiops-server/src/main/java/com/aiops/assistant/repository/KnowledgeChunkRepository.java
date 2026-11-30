package com.aiops.assistant.repository;

import com.aiops.assistant.entity.KnowledgeChunk;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

/**
 * 知识库分块仓库。
 * 按知识库和修订读取暂存/活动分块，并支持旧修订清理。
 */
public interface KnowledgeChunkRepository extends JpaRepository<KnowledgeChunk, Long> {

    List<KnowledgeChunk> findByKnowledgeIdOrderByChunkIndexAsc(Long knowledgeId);

    List<KnowledgeChunk> findByKnowledgeIdAndRevisionOrderByChunkIndexAsc(Long knowledgeId, Long revision);

    List<KnowledgeChunk> findByIdIn(Collection<Long> ids);

    long countByKnowledgeIdAndRevision(Long knowledgeId, Long revision);

    void deleteByKnowledgeIdAndRevision(Long knowledgeId, Long revision);

    void deleteByKnowledgeIdAndRevisionLessThan(Long knowledgeId, Long revision);
}
