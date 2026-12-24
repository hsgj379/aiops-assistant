package com.aiops.assistant.service.impl;

import com.aiops.assistant.common.AiException;
import com.aiops.assistant.config.AiConfig;
import com.aiops.assistant.config.AiProperties;
import com.aiops.assistant.config.EmbeddingProperties;
import com.aiops.assistant.service.EmbeddingService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class EmbeddingServiceImplTest {

    private static final String BASE_URL = "http://localhost/compatible-mode/v1";
    private static final String EMBEDDINGS_URL = BASE_URL + "/embeddings";

    private final ObjectMapper objectMapper = new ObjectMapper();

    private AiProperties aiProperties;
    private EmbeddingProperties embeddingProperties;
    private EmbeddingService service;
    private MockRestServiceServer server;

    @BeforeEach
    void setUp() {
        aiProperties = new AiProperties();
        aiProperties.setBaseUrl(BASE_URL);
        aiProperties.setApiKey("test-api-key");

        embeddingProperties = new EmbeddingProperties();
        embeddingProperties.setDimension(2);

        RestTemplate restTemplate = new AiConfig().aiRestTemplate(aiProperties);
        server = MockRestServiceServer.createServer(restTemplate);
        service = new EmbeddingServiceImpl(restTemplate, objectMapper, aiProperties, embeddingProperties);
    }

    @AfterEach
    void verifyRequests() {
        server.verify();
    }

    @Test
    void embedsSingleTextWithExpectedRequest() {
        server.expect(requestTo(EMBEDDINGS_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer test-api-key"))
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.model").value("text-embedding-v4"))
                .andExpect(jsonPath("$.input", hasSize(1)))
                .andExpect(jsonPath("$.input[0]").value("hello"))
                .andExpect(jsonPath("$.dimensions").value(2))
                .andExpect(jsonPath("$.encoding_format").value("float"))
                .andRespond(withSuccess(
                        embeddingResponse(new int[]{0}, new double[][]{{0.1, -0.2}}),
                        MediaType.APPLICATION_JSON));

        List<Double> result = service.embed("hello");

        assertEquals(Arrays.asList(0.1, -0.2), result);
    }

    @Test
    void splitsBatchAtProviderLimitAndPreservesOrder() {
        embeddingProperties.setDimension(1);
        embeddingProperties.setBatchSize(20);

        List<String> texts = new ArrayList<String>();
        int[] firstIndexes = new int[10];
        double[][] firstVectors = new double[10][1];
        for (int i = 0; i < 11; i++) {
            texts.add("text-" + i);
            if (i < 10) {
                firstIndexes[i] = i;
                firstVectors[i][0] = i;
            }
        }

        server.expect(requestTo(EMBEDDINGS_URL))
                .andExpect(jsonPath("$.input", hasSize(10)))
                .andExpect(jsonPath("$.input[0]").value("text-0"))
                .andExpect(jsonPath("$.input[9]").value("text-9"))
                .andRespond(withSuccess(
                        embeddingResponse(firstIndexes, firstVectors), MediaType.APPLICATION_JSON));
        server.expect(requestTo(EMBEDDINGS_URL))
                .andExpect(jsonPath("$.input", hasSize(1)))
                .andExpect(jsonPath("$.input[0]").value("text-10"))
                .andRespond(withSuccess(
                        embeddingResponse(new int[]{0}, new double[][]{{10.0}}),
                        MediaType.APPLICATION_JSON));

        List<List<Double>> results = service.embedBatch(texts);

        assertEquals(11, results.size());
        for (int i = 0; i < results.size(); i++) {
            assertEquals(i, results.get(i).get(0), 0.0);
        }
    }

    @Test
    void reordersOutOfOrderResponseIndexes() {
        server.expect(requestTo(EMBEDDINGS_URL))
                .andRespond(withSuccess(
                        embeddingResponse(new int[]{1, 0},
                                new double[][]{{2.0, 20.0}, {1.0, 10.0}}),
                        MediaType.APPLICATION_JSON));

        List<List<Double>> results = service.embedBatch(Arrays.asList("first", "second"));

        assertEquals(Arrays.asList(1.0, 10.0), results.get(0));
        assertEquals(Arrays.asList(2.0, 20.0), results.get(1));
    }

    @Test
    void rejectsResponseWithWrongDataCount() {
        server.expect(requestTo(EMBEDDINGS_URL))
                .andRespond(withSuccess(
                        embeddingResponse(new int[]{0}, new double[][]{{1.0, 2.0}}),
                        MediaType.APPLICATION_JSON));

        AiException exception = assertThrows(AiException.class,
                () -> service.embedBatch(Arrays.asList("first", "second")));

        assertEquals(502, exception.getStatus());
    }

    @Test
    void rejectsResponseWithWrongDimension() {
        server.expect(requestTo(EMBEDDINGS_URL))
                .andRespond(withSuccess(
                        embeddingResponse(new int[]{0}, new double[][]{{1.0}}),
                        MediaType.APPLICATION_JSON));

        AiException exception = assertThrows(AiException.class, () -> service.embed("hello"));

        assertEquals(502, exception.getStatus());
    }

    @Test
    void rejectsBlankTextWithoutCallingUpstream() {
        AiException exception = assertThrows(AiException.class, () -> service.embed(" \t\n"));

        assertEquals(400, exception.getStatus());
    }

    @Test
    void rejectsOverlongTextWithoutCallingUpstream() {
        embeddingProperties.setMaxInputChars(5);

        AiException exception = assertThrows(AiException.class, () -> service.embed("123456"));

        assertEquals(400, exception.getStatus());
    }

    @Test
    void returnsEmptyResultForEmptyBatch() {
        assertTrue(service.embedBatch(Collections.<String>emptyList()).isEmpty());
    }

    @Test
    void rejectsMissingConfiguration() {
        aiProperties.setApiKey(" ");

        AiException exception = assertThrows(AiException.class, () -> service.embed("hello"));

        assertEquals(503, exception.getStatus());
    }

    @Test
    void preserves429AndRetryAfterWithoutLeakingResponseBody() {
        HttpHeaders retryHeaders = new HttpHeaders();
        retryHeaders.set("Retry-After", "10");
        server.expect(requestTo(EMBEDDINGS_URL))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).headers(retryHeaders)
                        .body("sensitive-upstream-body"));

        AiException exception = assertThrows(AiException.class, () -> service.embed("hello"));

        assertEquals(429, exception.getStatus());
        assertEquals(AiException.CODE_RATE_LIMITED, exception.getCode());
        assertEquals(Long.valueOf(10_000L), exception.getRetryAfterMs());
        assertFalse(exception.getMessage().contains("sensitive-upstream-body"));
    }

    @Test
    void mapsTimeoutTo504() {
        server.expect(requestTo(EMBEDDINGS_URL))
                .andRespond(withException(new SocketTimeoutException("Read timed out")));

        AiException exception = assertThrows(AiException.class, () -> service.embed("hello"));

        assertEquals(504, exception.getStatus());
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403, 500})
    void mapsAuthenticationAndOtherUpstreamFailuresTo502(int status) {
        server.expect(requestTo(EMBEDDINGS_URL))
                .andRespond(withStatus(HttpStatus.valueOf(status)).body("sensitive-upstream-body"));

        AiException exception = assertThrows(AiException.class, () -> service.embed("hello"));

        assertEquals(502, exception.getStatus());
        assertFalse(exception.getMessage().contains("sensitive-upstream-body"));
    }

    private String embeddingResponse(int[] indexes, double[][] vectors) {
        ObjectNode root = objectMapper.createObjectNode();
        ArrayNode data = root.putArray("data");
        for (int i = 0; i < indexes.length; i++) {
            ObjectNode item = data.addObject();
            item.put("index", indexes[i]);
            ArrayNode embedding = item.putArray("embedding");
            for (double value : vectors[i]) {
                embedding.add(value);
            }
        }
        return root.toString();
    }
}
