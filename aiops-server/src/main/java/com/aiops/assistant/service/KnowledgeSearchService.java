package com.aiops.assistant.service;

import com.aiops.assistant.dto.KnowledgeSearchRequest;
import com.aiops.assistant.dto.KnowledgeSearchResponse;
import com.aiops.assistant.dto.RagResult;

import java.util.List;

public interface KnowledgeSearchService {

    KnowledgeSearchResponse search(KnowledgeSearchRequest request, Long userId);

    RagResult retrieve(String query, List<Long> knowledgeIds, Integer topK, Long userId);
}
