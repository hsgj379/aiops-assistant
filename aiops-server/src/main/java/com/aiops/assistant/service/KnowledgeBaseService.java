package com.aiops.assistant.service;

import com.aiops.assistant.dto.KnowledgeBaseDetailResponse;
import com.aiops.assistant.dto.KnowledgeBaseResponse;
import com.aiops.assistant.dto.KnowledgeContentResponse;
import com.aiops.assistant.dto.KnowledgeContentUpdateRequest;
import com.aiops.assistant.dto.KnowledgeCreateRequest;
import com.aiops.assistant.dto.KnowledgeUpdateRequest;
import com.aiops.assistant.dto.PageResult;

/**
 * 知识库管理服务。
 * 所有方法都必须显式传入当前登录用户 ID，且该 ID 只能来自 Spring Security 上下文。
 */
public interface KnowledgeBaseService {

    KnowledgeBaseDetailResponse create(KnowledgeCreateRequest request, Long userId);

    PageResult<KnowledgeBaseResponse> list(Long userId, int page, int size);

    KnowledgeBaseDetailResponse detail(Long id, Long userId);

    KnowledgeBaseDetailResponse update(Long id, KnowledgeUpdateRequest request, Long userId);

    KnowledgeContentResponse content(Long id, Long userId);

    KnowledgeContentResponse updateContent(Long id, KnowledgeContentUpdateRequest request, Long userId);

    void delete(Long id, Long userId);
}
