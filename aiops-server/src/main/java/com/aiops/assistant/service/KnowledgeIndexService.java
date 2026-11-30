package com.aiops.assistant.service;

import com.aiops.assistant.dto.KnowledgeChunkResponse;
import com.aiops.assistant.dto.KnowledgeIndexStatusResponse;
import com.aiops.assistant.entity.KnowledgeBase;

import java.util.List;

public interface KnowledgeIndexService {

    void onDocumentSaved(KnowledgeBase entity);

    KnowledgeIndexStatusResponse reindex(Long id, Long userId);

    KnowledgeIndexStatusResponse status(Long id, Long userId);

    List<KnowledgeChunkResponse> chunks(Long id, Long userId);

    void enqueueDeletion(KnowledgeBase entity);
}
