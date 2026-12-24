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
 * 授权模型：is_public=1 为公共库（任何已登录用户可检索）；is_public=0 为私有库（仅创建者可检索）。
 * 写操作（建/改/删/索引）仍按 creatorId 校验归属；检索路径走「公共或本人」查询。
 */
public interface KnowledgeBaseRepository extends JpaRepository<KnowledgeBase, Long> {

    Page<KnowledgeBase> findByCreatorId(Long creatorId, Pageable pageable);

    Optional<KnowledgeBase> findByIdAndCreatorId(Long id, Long creatorId);

    /**
     * 检索路径归属判定：指定 ID 的知识库必须是公共库，或属于当前用户，否则按 404 处理。
     * userId 为 null（系统触发）时仅公共库可见。
     */
    @Query("select k from KnowledgeBase k where k.id = ?1 and (k.isPublic = 1 or k.creatorId = ?2)")
    Optional<KnowledgeBase> findByIdAndPublicOrCreatorId(Long id, Long creatorId);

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
