package com.aiops.assistant.service.impl;

import com.aiops.assistant.common.MarkdownSanitizer;
import com.aiops.assistant.common.NotFoundException;
import com.aiops.assistant.dto.KnowledgeBaseDetailResponse;
import com.aiops.assistant.dto.KnowledgeBaseResponse;
import com.aiops.assistant.dto.KnowledgeContentResponse;
import com.aiops.assistant.dto.KnowledgeContentUpdateRequest;
import com.aiops.assistant.dto.KnowledgeCreateRequest;
import com.aiops.assistant.dto.KnowledgeUpdateRequest;
import com.aiops.assistant.dto.PageResult;
import com.aiops.assistant.entity.KnowledgeBase;
import com.aiops.assistant.repository.KnowledgeBaseRepository;
import com.aiops.assistant.service.KnowledgeBaseService;
import com.aiops.assistant.service.KnowledgeIndexService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * 知识库 CRUD 实现。
 *
 * 授权模型：knowledge_bases.is_public=1 为公共库，任何已登录用户可检索；
 * is_public=0 为私有库，仅 creator 本人可检索、修改、删除。
 * 发布为公共库是「公共库」的唯一合法来源：归属由服务端写入，客户端无法指定 creatorId。
 *
 * 越权与不存在统一抛出 {@link NotFoundException}（对外均 404），避免通过 ID 探测他人资源。
 *
 * 正文保存与索引任务在同一 MySQL 事务落库；Qdrant 由提交后的可恢复任务处理。
 * 删除知识库时使用 DELETE 补偿任务，不能只依赖 MySQL 的 ON DELETE CASCADE。
 */
@Service
public class KnowledgeBaseServiceImpl implements KnowledgeBaseService {

    private static final String NOT_FOUND_MESSAGE = "知识库不存在或无权限访问";
    private static final byte PRIVATE = 0;
    private static final byte PUBLIC = 1;
    private static final String DEFAULT_CONTENT_TYPE = "MARKDOWN";

    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final KnowledgeIndexService knowledgeIndexService;

    public KnowledgeBaseServiceImpl(KnowledgeBaseRepository knowledgeBaseRepository,
                                    KnowledgeIndexService knowledgeIndexService) {
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.knowledgeIndexService = knowledgeIndexService;
    }

    @Override
    @Transactional
    public KnowledgeBaseDetailResponse create(KnowledgeCreateRequest request, Long userId) {
        KnowledgeBase entity = new KnowledgeBase();
        entity.setTitle(request.getTitle().trim());
        entity.setDescription(trimToNull(request.getDescription()));
        entity.setCategory(trimToNull(request.getCategory()));
        entity.setContent(MarkdownSanitizer.sanitize(request.getContent()));
        entity.setContentType(DEFAULT_CONTENT_TYPE);
        entity.setSource(trimToNull(request.getSource()));
        entity.setSourceUrl(trimToNull(request.getSourceUrl()));
        // 归属与可见性只能由服务端决定，客户端无法传入 creatorId；
        // 仅当请求显式要求 public 时发布为公共库，缺省保持私有。
        entity.setCreatorId(userId);
        entity.setIsPublic(Boolean.TRUE.equals(request.getIsPublic()) ? PUBLIC : PRIVATE);
        entity.setViewCount(0);

        KnowledgeBase saved = knowledgeBaseRepository.saveAndFlush(entity);
        knowledgeIndexService.onDocumentSaved(saved);
        return toDetail(knowledgeBaseRepository.saveAndFlush(saved));
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<KnowledgeBaseResponse> list(Long userId, int page, int size) {
        PageRequest pageRequest = PageRequest.of(page - 1, size,
                Sort.by(Sort.Direction.DESC, "updatedAt").and(Sort.by(Sort.Direction.DESC, "id")));
        Page<KnowledgeBase> pageData = knowledgeBaseRepository.findByCreatorId(userId, pageRequest);

        List<KnowledgeBaseResponse> items = new ArrayList<KnowledgeBaseResponse>(pageData.getContent().size());
        for (KnowledgeBase entity : pageData.getContent()) {
            items.add(toResponse(entity));
        }
        return PageResult.of(pageData.getTotalElements(), page, size, items);
    }

    @Override
    @Transactional(readOnly = true)
    public KnowledgeBaseDetailResponse detail(Long id, Long userId) {
        return toDetail(requireOwned(id, userId));
    }

    @Override
    @Transactional
    public KnowledgeBaseDetailResponse update(Long id, KnowledgeUpdateRequest request, Long userId) {
        KnowledgeBase entity = requireOwnedForUpdate(id, userId);
        entity.setTitle(request.getTitle().trim());
        entity.setDescription(trimToNull(request.getDescription()));
        entity.setCategory(trimToNull(request.getCategory()));
        entity.setContent(MarkdownSanitizer.sanitize(request.getContent()));
        entity.setSource(trimToNull(request.getSource()));
        entity.setSourceUrl(trimToNull(request.getSourceUrl()));
        // 可见性可选变更：null 保持现状；非 null 时仅 owner 本人可改（归属已由 requireOwnedForUpdate 校验）
        if (request.getIsPublic() != null) {
            entity.setIsPublic(Boolean.TRUE.equals(request.getIsPublic()) ? PUBLIC : PRIVATE);
        }
        knowledgeIndexService.onDocumentSaved(entity);

        return toDetail(knowledgeBaseRepository.saveAndFlush(entity));
    }

    @Override
    @Transactional(readOnly = true)
    public KnowledgeContentResponse content(Long id, Long userId) {
        return toContent(requireOwned(id, userId));
    }

    @Override
    @Transactional
    public KnowledgeContentResponse updateContent(Long id, KnowledgeContentUpdateRequest request, Long userId) {
        KnowledgeBase entity = requireOwnedForUpdate(id, userId);
        entity.setContent(MarkdownSanitizer.sanitize(request.getContent()));
        knowledgeIndexService.onDocumentSaved(entity);
        return toContent(knowledgeBaseRepository.saveAndFlush(entity));
    }

    private KnowledgeContentResponse toContent(KnowledgeBase entity) {
        KnowledgeContentResponse response = new KnowledgeContentResponse();
        response.setId(entity.getId());
        response.setContent(entity.getContent());
        response.setContentType(entity.getContentType());
        response.setUpdatedAt(entity.getUpdatedAt());
        return response;
    }

    /**
     * MySQL 行在同一事务删除，Qdrant 由可恢复的 DELETE 任务异步清理。
     */
    @Override
    @Transactional
    public void delete(Long id, Long userId) {
        KnowledgeBase entity = requireOwnedForUpdate(id, userId);
        knowledgeIndexService.enqueueDeletion(entity);
        knowledgeBaseRepository.delete(entity);
    }

    /**
     * 读取并校验归属：不存在或非本人一律返回同一 404 语义。
     */
    private KnowledgeBase requireOwned(Long id, Long userId) {
        return checkOwner(knowledgeBaseRepository.findById(id)
                .orElseThrow(() -> new NotFoundException(NOT_FOUND_MESSAGE)), userId);
    }

    private KnowledgeBase requireOwnedForUpdate(Long id, Long userId) {
        return checkOwner(knowledgeBaseRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new NotFoundException(NOT_FOUND_MESSAGE)), userId);
    }

    private KnowledgeBase checkOwner(KnowledgeBase entity, Long userId) {
        if (!userId.equals(entity.getCreatorId())) {
            throw new NotFoundException(NOT_FOUND_MESSAGE);
        }
        return entity;
    }

    private KnowledgeBaseResponse toResponse(KnowledgeBase entity) {
        KnowledgeBaseResponse response = new KnowledgeBaseResponse();
        response.setId(entity.getId());
        response.setTitle(entity.getTitle());
        response.setDescription(entity.getDescription());
        response.setCategory(entity.getCategory());
        response.setContentType(entity.getContentType());
        response.setSource(entity.getSource());
        response.setSourceUrl(entity.getSourceUrl());
        response.setCreatorId(entity.getCreatorId());
        response.setIsPublic(entity.getIsPublic());
        response.setViewCount(entity.getViewCount());
        response.setCreatedAt(entity.getCreatedAt());
        response.setUpdatedAt(entity.getUpdatedAt());
        return response;
    }

    private KnowledgeBaseDetailResponse toDetail(KnowledgeBase entity) {
        KnowledgeBaseDetailResponse response = new KnowledgeBaseDetailResponse();
        response.setId(entity.getId());
        response.setTitle(entity.getTitle());
        response.setDescription(entity.getDescription());
        response.setCategory(entity.getCategory());
        response.setContent(entity.getContent());
        response.setContentType(entity.getContentType());
        response.setSource(entity.getSource());
        response.setSourceUrl(entity.getSourceUrl());
        response.setCreatorId(entity.getCreatorId());
        response.setIsPublic(entity.getIsPublic());
        response.setViewCount(entity.getViewCount());
        response.setCreatedAt(entity.getCreatedAt());
        response.setUpdatedAt(entity.getUpdatedAt());
        return response;
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
