package com.aiops.assistant.repository;

import com.aiops.assistant.entity.KnowledgeBase;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import javax.persistence.LockModeType;
import java.util.List;
import java.util.Optional;

/**
 * 知识库文档仓库。
 * 本阶段授权模型为“仅创建者可见”，因此只按 creatorId 查询。
 */
public interface KnowledgeBaseRepository extends JpaRepository<KnowledgeBase, Long> {

    Page<KnowledgeBase> findByCreatorId(Long creatorId, Pageable pageable);

    Optional<KnowledgeBase> findByIdAndCreatorId(Long id, Long creatorId);

    long countByCreatorId(Long creatorId);

    @Query("select k.indexStatus, count(k) from KnowledgeBase k where k.creatorId = ?1 group by k.indexStatus")
    List<Object[]> countGroupByIndexStatus(Long creatorId);

    List<KnowledgeBase> findTop5ByCreatorIdOrderByUpdatedAtDesc(Long creatorId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select k from KnowledgeBase k where k.id = ?1")
    Optional<KnowledgeBase> findByIdForUpdate(Long id);

    List<KnowledgeBase> findTop20ByCreatorIdAndActiveRevisionGreaterThanOrderByUpdatedAtDesc(
            Long creatorId, Long activeRevision);

    /** 系统触发 / 无用户上下文时：找所有公开的、已索引的知识库 */
    List<KnowledgeBase> findTop20ByIsPublicAndActiveRevisionGreaterThanOrderByUpdatedAtDesc(
            Byte isPublic, Long activeRevision);
}
