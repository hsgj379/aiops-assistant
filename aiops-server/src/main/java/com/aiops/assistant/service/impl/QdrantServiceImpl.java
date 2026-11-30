package com.aiops.assistant.service.impl;

import com.aiops.assistant.common.RagException;
import com.aiops.assistant.config.QdrantProperties;
import com.aiops.assistant.dto.QdrantPoint;
import com.aiops.assistant.dto.QdrantSearchResult;
import com.aiops.assistant.service.QdrantService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Qdrant 1.12 REST 客户端。响应正文、向量与 API Key 均不写入日志或异常。
 */
@Service
public class QdrantServiceImpl implements QdrantService {

    private static final Logger log = LoggerFactory.getLogger(QdrantServiceImpl.class);

    private static final int MAX_SEARCH_LIMIT = 100;
    private static final List<String> INDEX_FIELDS = Collections.unmodifiableList(
            Arrays.asList("knowledgeId", "chunkId", "revision"));

    private final RestTemplate qdrantRestTemplate;
    private final ObjectMapper objectMapper;
    private final QdrantProperties properties;

    public QdrantServiceImpl(@Qualifier("qdrantRestTemplate") RestTemplate qdrantRestTemplate,
                             ObjectMapper objectMapper, QdrantProperties properties) {
        this.qdrantRestTemplate = qdrantRestTemplate;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    @Override
    public void ensureCollection() {
        ResponseEntity<String> response = exchange(
                HttpMethod.GET, collectionUri(false), null, "查询集合");
        if (response.getStatusCodeValue() == HttpStatus.NOT_FOUND.value()) {
            createCollection();
        } else {
            JsonNode collection = successResult(response, "查询集合");
            validateCollection(collection);
        }

        for (String field : INDEX_FIELDS) {
            ensurePayloadIndex(field);
        }
    }

    private void createCollection() {
        Map<String, Object> vectors = new LinkedHashMap<String, Object>();
        vectors.put("size", properties.getVectorSize());
        vectors.put("distance", properties.getDistance());
        Map<String, Object> body = Collections.<String, Object>singletonMap("vectors", vectors);

        JsonNode result = successResult(exchange(
                HttpMethod.PUT, collectionUri(false), body, "创建集合"), "创建集合");
        if (!result.isBoolean() || !result.booleanValue()) {
            throw invalidResponse("创建集合");
        }
    }

    private void validateCollection(JsonNode collection) {
        JsonNode vectors = collection.path("config").path("params").path("vectors");
        if (!vectors.isObject()) {
            throw invalidResponse("校验集合配置");
        }

        JsonNode size = vectors.get("size");
        if (size == null || !size.isIntegralNumber() || size.asLong() != properties.getVectorSize()) {
            throw new RagException(502, "向量集合维度与当前配置不一致");
        }
        JsonNode distance = vectors.get("distance");
        if (distance == null || !distance.isTextual()
                || !distance.textValue().equalsIgnoreCase(properties.getDistance())) {
            throw new RagException(502, "向量集合距离度量与当前配置不一致");
        }
    }

    private void ensurePayloadIndex(String field) {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("field_name", field);
        body.put("field_schema", "integer");

        ResponseEntity<String> response = exchange(
                HttpMethod.PUT, collectionUri(true, "index"), body, "创建集合索引");
        if (response.getStatusCodeValue() == HttpStatus.CONFLICT.value()) {
            verifyExistingPayloadIndex(field);
            return;
        }
        requireUpdateResult(successResult(response, "创建集合索引"), "创建集合索引");
    }

    private void verifyExistingPayloadIndex(String field) {
        JsonNode collection = successResult(exchange(
                HttpMethod.GET, collectionUri(false), null, "核验集合索引"), "核验集合索引");
        JsonNode schema = collection.path("payload_schema").path(field);
        if (!schema.isObject() || !"integer".equalsIgnoreCase(schema.path("data_type").asText())) {
            throw invalidResponse("核验集合索引");
        }
    }

    @Override
    public void upsertPoints(List<QdrantPoint> points) {
        if (points == null || points.isEmpty()) {
            return;
        }

        List<Map<String, Object>> qdrantPoints = new ArrayList<Map<String, Object>>(points.size());
        for (QdrantPoint point : points) {
            Map<String, Object> payload = new LinkedHashMap<String, Object>();
            payload.put("knowledgeId", point.getKnowledgeId());
            payload.put("chunkId", point.getChunkId());
            payload.put("revision", point.getRevision());
            payload.put("chunkIndex", point.getChunkIndex());
            payload.put("heading", point.getHeading());

            Map<String, Object> qdrantPoint = new LinkedHashMap<String, Object>();
            qdrantPoint.put("id", point.getId());
            qdrantPoint.put("vector", point.getVector());
            qdrantPoint.put("payload", payload);
            qdrantPoints.add(qdrantPoint);
        }

        Map<String, Object> body = Collections.<String, Object>singletonMap("points", qdrantPoints);
        requireUpdateResult(successResult(exchange(
                HttpMethod.PUT, collectionUri(true, "points"), body, "写入向量"), "写入向量"), "写入向量");
    }

    @Override
    public void deletePoints(List<String> pointIds) {
        if (pointIds == null || pointIds.isEmpty()) {
            return;
        }
        Map<String, Object> body = Collections.<String, Object>singletonMap("points", pointIds);
        delete(body, "删除向量");
    }

    @Override
    public void deleteByKnowledgeId(Long id) {
        Map<String, Object> filter = Collections.<String, Object>singletonMap(
                "must", Collections.singletonList(match("knowledgeId", id)));
        delete(Collections.<String, Object>singletonMap("filter", filter), "按知识库删除向量");
    }

    @Override
    public void deleteByKnowledgeIdAndRevision(Long id, long revision) {
        List<Map<String, Object>> must = new ArrayList<Map<String, Object>>();
        must.add(match("knowledgeId", id));
        must.add(match("revision", revision));
        Map<String, Object> filter = Collections.<String, Object>singletonMap("must", must);
        delete(Collections.<String, Object>singletonMap("filter", filter), "按版本删除向量");
    }

    @Override
    public void deleteByKnowledgeIdAndRevisionLessThan(Long id, long activeRevision) {
        List<Map<String, Object>> must = new ArrayList<Map<String, Object>>();
        must.add(match("knowledgeId", id));
        Map<String, Object> revisionRange = new LinkedHashMap<String, Object>();
        revisionRange.put("key", "revision");
        revisionRange.put("range", Collections.singletonMap("lt", activeRevision));
        must.add(revisionRange);
        Map<String, Object> filter = Collections.<String, Object>singletonMap("must", must);
        delete(Collections.<String, Object>singletonMap("filter", filter), "删除旧版本向量");
    }

    private void delete(Map<String, Object> body, String operation) {
        requireUpdateResult(successResult(exchange(
                HttpMethod.POST, collectionUri(true, "points", "delete"), body, operation), operation), operation);
    }

    private Map<String, Object> match(String key, Object value) {
        Map<String, Object> match = new LinkedHashMap<String, Object>();
        match.put("key", key);
        match.put("match", Collections.singletonMap("value", value));
        return match;
    }

    @Override
    public List<QdrantSearchResult> search(List<Double> vector,
                                           Map<Long, Long> knowledgeActiveRevisions, int limit) {
        if (knowledgeActiveRevisions == null || knowledgeActiveRevisions.isEmpty()) {
            return Collections.emptyList();
        }

        List<Map<String, Object>> should = new ArrayList<Map<String, Object>>();
        for (Map.Entry<Long, Long> entry : knowledgeActiveRevisions.entrySet()) {
            List<Map<String, Object>> must = new ArrayList<Map<String, Object>>();
            must.add(match("knowledgeId", entry.getKey()));
            must.add(match("revision", entry.getValue()));
            should.add(Collections.<String, Object>singletonMap("must", must));
        }
        Map<String, Object> filter = Collections.<String, Object>singletonMap("should", should);

        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("vector", vector);
        body.put("filter", filter);
        body.put("with_payload", true);
        body.put("with_vector", false);
        body.put("limit", Math.max(1, Math.min(limit, MAX_SEARCH_LIMIT)));

        JsonNode result = successResult(exchange(
                HttpMethod.POST, collectionUri(false, "points", "search"), body, "搜索向量"), "搜索向量");
        if (!result.isArray()) {
            throw invalidResponse("搜索向量");
        }

        List<QdrantSearchResult> results = new ArrayList<QdrantSearchResult>(result.size());
        for (JsonNode item : result) {
            results.add(parseSearchResult(item));
        }
        return results;
    }

    private QdrantSearchResult parseSearchResult(JsonNode item) {
        JsonNode scoreNode = item.get("score");
        JsonNode payload = item.get("payload");
        if (scoreNode == null || !scoreNode.isNumber() || payload == null || !payload.isObject()) {
            throw invalidResponse("解析搜索结果");
        }
        double score = scoreNode.doubleValue();
        if (Double.isNaN(score) || Double.isInfinite(score)) {
            throw invalidResponse("解析搜索结果");
        }

        Long knowledgeId = requiredLong(payload, "knowledgeId");
        Long chunkId = requiredLong(payload, "chunkId");
        long revision = requiredLong(payload, "revision");
        int chunkIndex = requiredInt(payload, "chunkIndex");

        String heading = null;
        JsonNode headingNode = payload.get("heading");
        if (headingNode != null && !headingNode.isNull()) {
            if (!headingNode.isTextual()) {
                throw invalidResponse("解析搜索结果");
            }
            heading = headingNode.textValue();
        }
        return new QdrantSearchResult(chunkId, knowledgeId, revision, chunkIndex, heading, score);
    }

    private Long requiredLong(JsonNode payload, String field) {
        JsonNode value = payload.get(field);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong()) {
            throw invalidResponse("解析搜索结果");
        }
        return value.longValue();
    }

    private int requiredInt(JsonNode payload, String field) {
        long value = requiredLong(payload, field);
        if (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
            throw invalidResponse("解析搜索结果");
        }
        return (int) value;
    }

    private ResponseEntity<String> exchange(HttpMethod method, URI uri, Object body, String operation) {
        HttpHeaders headers = new HttpHeaders();
        headers.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));
        if (body != null) {
            headers.setContentType(MediaType.APPLICATION_JSON);
        }

        try {
            return qdrantRestTemplate.exchange(
                    uri, method, new HttpEntity<Object>(body, headers), String.class);
        } catch (ResourceAccessException ex) {
            log.warn("Qdrant 连接失败: operation={}, error={}", operation, ex.getClass().getSimpleName());
            throw new RagException(503, "向量服务连接失败，请稍后重试");
        } catch (RestClientException ex) {
            log.warn("Qdrant 请求异常: operation={}, error={}", operation, ex.getClass().getSimpleName());
            throw new RagException(502, "向量服务请求失败，请稍后重试");
        }
    }

    private JsonNode successResult(ResponseEntity<String> response, String operation) {
        if (!response.getStatusCode().is2xxSuccessful()) {
            log.warn("Qdrant 上游请求失败: operation={}, status={}", operation, response.getStatusCodeValue());
            throw new RagException(502, "向量服务请求失败，请稍后重试");
        }

        JsonNode root = parseRoot(response.getBody(), operation);
        JsonNode status = root.get("status");
        JsonNode result = root.get("result");
        if (status == null || !status.isTextual() || !"ok".equals(status.textValue())
                || result == null || result.isNull()) {
            throw invalidResponse(operation);
        }
        return result;
    }

    private JsonNode parseRoot(String body, String operation) {
        if (!StringUtils.hasText(body)) {
            throw invalidResponse(operation);
        }
        try {
            JsonNode root = objectMapper.readTree(body);
            if (root == null || !root.isObject()) {
                throw invalidResponse(operation);
            }
            return root;
        } catch (JsonProcessingException ex) {
            log.warn("Qdrant 响应解析失败: operation={}, error={}", operation, ex.getClass().getSimpleName());
            throw invalidResponse(operation);
        }
    }

    private void requireUpdateResult(JsonNode result, String operation) {
        if (!result.isObject() || !result.path("status").isTextual()) {
            throw invalidResponse(operation);
        }
        String status = result.path("status").textValue();
        if (!"acknowledged".equalsIgnoreCase(status) && !"completed".equalsIgnoreCase(status)) {
            throw invalidResponse(operation);
        }
    }

    private RagException invalidResponse(String operation) {
        log.warn("Qdrant 响应格式异常: operation={}", operation);
        return new RagException(502, "向量服务返回格式异常，请稍后重试");
    }

    private URI collectionUri(boolean wait, String... pathSegments) {
        String baseUrl = properties.getUrl() == null ? "" : properties.getUrl().trim();
        while (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }

        UriComponentsBuilder builder = UriComponentsBuilder.fromHttpUrl(baseUrl)
                .pathSegment("collections", properties.getCollection())
                .pathSegment(pathSegments);
        if (wait) {
            builder.queryParam("wait", true);
        }
        return builder.build().encode().toUri();
    }
}
