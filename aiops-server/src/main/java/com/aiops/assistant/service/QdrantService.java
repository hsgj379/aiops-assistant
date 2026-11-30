package com.aiops.assistant.service;

import com.aiops.assistant.dto.QdrantPoint;
import com.aiops.assistant.dto.QdrantSearchResult;

import java.util.List;
import java.util.Map;

public interface QdrantService {

    void ensureCollection();

    void upsertPoints(List<QdrantPoint> points);

    void deletePoints(List<String> pointIds);

    void deleteByKnowledgeId(Long id);

    void deleteByKnowledgeIdAndRevision(Long id, long revision);

    void deleteByKnowledgeIdAndRevisionLessThan(Long id, long activeRevision);

    List<QdrantSearchResult> search(List<Double> vector, Map<Long, Long> knowledgeActiveRevisions, int limit);
}
