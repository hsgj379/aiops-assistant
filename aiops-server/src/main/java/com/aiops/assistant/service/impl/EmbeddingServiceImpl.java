package com.aiops.assistant.service.impl;

import com.aiops.assistant.common.AiException;
import com.aiops.assistant.config.AiProperties;
import com.aiops.assistant.config.EmbeddingProperties;
import com.aiops.assistant.service.EmbeddingService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.net.SocketTimeoutException;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 阿里云百炼 OpenAI 兼容 Embeddings 调用实现。
 */
@Service
public class EmbeddingServiceImpl implements EmbeddingService {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingServiceImpl.class);

    private static final int MAX_PROVIDER_BATCH_SIZE = 10;
    private static final String INVALID_RESPONSE_MESSAGE = "Embedding 服务返回格式异常，请稍后重试";

    private final RestTemplate aiRestTemplate;
    private final ObjectMapper objectMapper;
    private final AiProperties aiProperties;
    private final EmbeddingProperties properties;

    public EmbeddingServiceImpl(@Qualifier("aiRestTemplate") RestTemplate aiRestTemplate,
                                ObjectMapper objectMapper, AiProperties aiProperties,
                                EmbeddingProperties properties) {
        this.aiRestTemplate = aiRestTemplate;
        this.objectMapper = objectMapper;
        this.aiProperties = aiProperties;
        this.properties = properties;
    }

    @Override
    public List<Double> embed(String text) {
        return embedBatch(Collections.singletonList(text)).get(0);
    }

    @Override
    public List<List<Double>> embedBatch(List<String> texts) {
        if (texts == null) {
            throw new AiException(400, "Embedding 文本列表不能为空");
        }
        if (texts.isEmpty()) {
            return Collections.emptyList();
        }

        validateTexts(texts);
        ensureConfigured();

        int batchSize = Math.max(1, Math.min(properties.getBatchSize(), MAX_PROVIDER_BATCH_SIZE));
        List<List<Double>> results = new ArrayList<List<Double>>(texts.size());
        for (int start = 0; start < texts.size(); start += batchSize) {
            int end = Math.min(start + batchSize, texts.size());
            results.addAll(callEmbeddings(texts.subList(start, end)));
        }
        return results;
    }

    private void ensureConfigured() {
        if (!aiProperties.isConfigured() || !StringUtils.hasText(aiProperties.getBaseUrl())) {
            throw new AiException(503, "Embedding 服务未配置：请检查 AI 服务地址和密钥配置",
                    AiException.CODE_NOT_CONFIGURED);
        }
    }

    private void validateTexts(List<String> texts) {
        for (String text : texts) {
            if (!StringUtils.hasText(text)) {
                throw new AiException(400, "Embedding 文本不能为空");
            }
            if (text.length() > properties.getMaxInputChars()) {
                throw new AiException(400,
                        "Embedding 文本长度不能超过 " + properties.getMaxInputChars() + " 个字符");
            }
        }
    }

    private List<List<Double>> callEmbeddings(List<String> batch) {
        String baseUrl = aiProperties.getBaseUrl().trim();
        if (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }

        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("model", properties.getModel());
        body.put("input", batch);
        body.put("dimensions", properties.getDimension());
        body.put("encoding_format", "float");

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(aiProperties.getApiKey().trim());

        ResponseEntity<String> response;
        try {
            response = aiRestTemplate.postForEntity(
                    URI.create(baseUrl + "/embeddings"),
                    new HttpEntity<Map<String, Object>>(body, headers),
                    String.class);
        } catch (ResourceAccessException ex) {
            if (isTimeout(ex)) {
                log.warn("Embedding 服务调用超时: connectTimeout={}ms, readTimeout={}ms",
                        aiProperties.getConnectTimeout(), aiProperties.getReadTimeout());
                throw new AiException(504, "Embedding 服务调用超时，请稍后重试");
            }
            log.warn("Embedding 服务连接失败: {}", ex.getClass().getSimpleName());
            throw new AiException(502, "Embedding 服务暂时不可用，请稍后重试");
        } catch (RestClientException ex) {
            log.warn("Embedding 服务请求失败: {}", ex.getClass().getSimpleName());
            throw new AiException(502, "Embedding 服务暂时不可用，请稍后重试");
        }

        int status = response.getStatusCodeValue();
        if (status == 401 || status == 403) {
            log.warn("Embedding 服务鉴权失败: status={}", status);
            throw new AiException(502, "Embedding 服务鉴权失败，请检查服务端密钥配置",
                    AiException.CODE_AUTH_FAILED);
        }
        if (status == 429) {
            Long retryAfterMs = AiServiceImpl.parseRetryAfter(
                    response.getHeaders().getFirst("Retry-After"));
            log.warn("Embedding 服务限流: status=429, retryAfterMs={}", retryAfterMs);
            // 与 Chat 调用一致：保留原始 429 与 Retry-After，错误码供机器判定
            throw new AiException(429, "Embedding 服务请求过于频繁，请稍后重试",
                    AiException.CODE_RATE_LIMITED, retryAfterMs);
        }
        if (status != 200) {
            log.warn("Embedding 服务请求异常: status={}", status);
            throw new AiException(502, "Embedding 服务请求失败");
        }
        return parseResponse(response.getBody(), batch.size());
    }

    private boolean isTimeout(Throwable ex) {
        Throwable cause = ex;
        while (cause != null) {
            if (cause instanceof SocketTimeoutException) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }

    private List<List<Double>> parseResponse(String responseBody, int expectedCount) {
        if (!StringUtils.hasText(responseBody)) {
            throw invalidResponse("响应为空");
        }

        JsonNode root;
        try {
            root = objectMapper.readTree(responseBody);
        } catch (JsonProcessingException ex) {
            log.warn("Embedding 响应 JSON 解析失败: {}", ex.getClass().getSimpleName());
            throw new AiException(502, INVALID_RESPONSE_MESSAGE, AiException.CODE_INVALID_RESPONSE);
        }

        JsonNode data = root == null ? null : root.get("data");
        if (data == null || !data.isArray() || data.size() != expectedCount) {
            throw invalidResponse("data 缺失或数量不匹配");
        }

        List<List<Double>> ordered = new ArrayList<List<Double>>(
                Collections.<List<Double>>nCopies(expectedCount, null));
        for (JsonNode item : data) {
            JsonNode indexNode = item == null ? null : item.get("index");
            if (indexNode == null || !indexNode.isIntegralNumber() || !indexNode.canConvertToInt()) {
                throw invalidResponse("index 缺失或不是整数");
            }
            int index = indexNode.intValue();
            if (index < 0 || index >= expectedCount || ordered.get(index) != null) {
                throw invalidResponse("index 越界或重复");
            }

            JsonNode embedding = item.get("embedding");
            if (embedding == null || !embedding.isArray()
                    || embedding.size() != properties.getDimension()) {
                throw invalidResponse("embedding 缺失或维度不匹配");
            }

            List<Double> vector = new ArrayList<Double>(properties.getDimension());
            for (JsonNode value : embedding) {
                if (!value.isNumber()) {
                    throw invalidResponse("embedding 包含非数值");
                }
                double number = value.doubleValue();
                if (Double.isNaN(number) || Double.isInfinite(number)) {
                    throw invalidResponse("embedding 包含非有限数值");
                }
                vector.add(number);
            }
            ordered.set(index, vector);
        }

        for (List<Double> vector : ordered) {
            if (vector == null) {
                throw invalidResponse("index 不连续");
            }
        }
        return ordered;
    }

    private AiException invalidResponse(String reason) {
        log.warn("Embedding 响应校验失败: {}", reason);
        return new AiException(502, INVALID_RESPONSE_MESSAGE, AiException.CODE_INVALID_RESPONSE);
    }
}
