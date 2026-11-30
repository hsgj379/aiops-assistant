package com.aiops.assistant.service.impl;

import com.aiops.assistant.common.RagException;
import com.aiops.assistant.config.QdrantConfig;
import com.aiops.assistant.config.QdrantProperties;
import com.aiops.assistant.dto.QdrantPoint;
import com.aiops.assistant.dto.QdrantSearchResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.net.URI;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class QdrantServiceImplTest {

    private static final String BASE_URL = "http://127.0.0.1:6333";
    private static final String COLLECTION_URL = BASE_URL + "/collections/knowledge";
    private static final String INDEX_URL = COLLECTION_URL + "/index?wait=true";
    private static final String UPDATE_RESULT = "{\"operation_id\":1,\"status\":\"completed\"}";

    private QdrantProperties properties;
    private RestTemplate restTemplate;
    private MockRestServiceServer server;
    private QdrantServiceImpl service;

    @BeforeEach
    void setUp() {
        properties = new QdrantProperties();
        properties.setUrl(BASE_URL + "/");
        properties.setCollection("knowledge");
        properties.setVectorSize(3);
        properties.setDistance("Cosine");
        restTemplate = new QdrantConfig().qdrantRestTemplate(properties);
        server = MockRestServiceServer.createServer(restTemplate);
        service = new QdrantServiceImpl(restTemplate, new ObjectMapper(), properties);
    }

    @AfterEach
    void tearDown() {
        server.verify();
    }

    @Test
    void ensureCollectionCreatesMissingCollectionAndIndexes() {
        server.expect(requestTo(COLLECTION_URL))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(HttpStatus.NOT_FOUND)
                        .body("{\"status\":{\"error\":\"not found\"}}")
                        .contentType(MediaType.APPLICATION_JSON));
        server.expect(requestTo(COLLECTION_URL))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.vectors.size").value(3))
                .andExpect(jsonPath("$.vectors.distance").value("Cosine"))
                .andRespond(okResult("true"));
        expectIndex("knowledgeId", okResult(UPDATE_RESULT));
        expectIndex("chunkId", okResult(UPDATE_RESULT));
        expectIndex("revision", okResult(UPDATE_RESULT));

        service.ensureCollection();
    }

    @Test
    void ensureCollectionAcceptsMatchingCollection() {
        server.expect(requestTo(COLLECTION_URL))
                .andExpect(method(HttpMethod.GET))
                .andRespond(collectionInfo(3, "Cosine"));
        expectIndex("knowledgeId", okResult(UPDATE_RESULT));
        expectIndex("chunkId", okResult(UPDATE_RESULT));
        expectIndex("revision", okResult(UPDATE_RESULT));

        service.ensureCollection();
    }

    @Test
    void ensureCollectionRejectsDimensionMismatch() {
        server.expect(requestTo(COLLECTION_URL))
                .andExpect(method(HttpMethod.GET))
                .andRespond(collectionInfo(4, "Cosine"));

        RagException exception = assertThrows(RagException.class, service::ensureCollection);

        assertEquals(502, exception.getStatus());
        assertTrue(exception.getMessage().contains("维度"));
    }

    @Test
    void ensureCollectionVerifiesConflictingIndexBeforeContinuing() {
        server.expect(requestTo(COLLECTION_URL))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));
        server.expect(requestTo(COLLECTION_URL))
                .andExpect(method(HttpMethod.PUT))
                .andRespond(okResult("true"));
        expectIndex("knowledgeId", withStatus(HttpStatus.CONFLICT)
                .body("{\"status\":{\"error\":\"already exists\"}}")
                .contentType(MediaType.APPLICATION_JSON));
        server.expect(requestTo(COLLECTION_URL))
                .andExpect(method(HttpMethod.GET))
                .andRespond(okResult("{\"payload_schema\":{\"knowledgeId\":{\"data_type\":\"integer\"}}}"));
        expectIndex("chunkId", okResult(UPDATE_RESULT));
        expectIndex("revision", okResult(UPDATE_RESULT));

        service.ensureCollection();
    }

    @Test
    void ensureCollectionDoesNotIgnoreUnresolvedIndexConflict() {
        server.expect(requestTo(COLLECTION_URL))
                .andExpect(method(HttpMethod.GET))
                .andRespond(collectionInfo(3, "Cosine"));
        expectIndex("knowledgeId", withStatus(HttpStatus.CONFLICT));
        server.expect(requestTo(COLLECTION_URL))
                .andExpect(method(HttpMethod.GET))
                .andRespond(okResult("{\"payload_schema\":{}}"));

        RagException exception = assertThrows(RagException.class, service::ensureCollection);

        assertEquals(502, exception.getStatus());
    }

    @Test
    void upsertPointsUsesWaitAndMetadataOnlyPayload() {
        QdrantPoint point = new QdrantPoint(
                "4f2be18c-36ed-4b52-97f0-b2f5426b37f4",
                Arrays.asList(0.1D, 0.2D, 0.3D),
                9L, 99L, 4L, 2, "安装说明");
        server.expect(requestTo(COLLECTION_URL + "/points?wait=true"))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.points[0].id").value(point.getId()))
                .andExpect(jsonPath("$.points[0].payload.*", hasSize(5)))
                .andExpect(jsonPath("$.points[0].payload.knowledgeId").value(9))
                .andExpect(jsonPath("$.points[0].payload.chunkId").value(99))
                .andExpect(jsonPath("$.points[0].payload.revision").value(4))
                .andExpect(jsonPath("$.points[0].payload.chunkIndex").value(2))
                .andExpect(jsonPath("$.points[0].payload.heading").value("安装说明"))
                .andExpect(jsonPath("$.points[0].payload.content").doesNotExist())
                .andRespond(okResult(UPDATE_RESULT));

        service.upsertPoints(Collections.singletonList(point));
    }

    @Test
    void deleteOperationsBuildExpectedSelectorsAndEncodeCollectionName() {
        properties.setCollection("kb /v1");
        String collectionUrl = BASE_URL + "/collections/kb%20%2Fv1";
        String deleteUrl = collectionUrl + "/points/delete?wait=true";
        String firstId = "4f2be18c-36ed-4b52-97f0-b2f5426b37f4";
        String secondId = "b18775c8-2f54-46a2-a0f0-f8ee0662d7ad";

        server.expect(requestTo(deleteUrl))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.points[0]").value(firstId))
                .andExpect(jsonPath("$.points[1]").value(secondId))
                .andRespond(okResult(UPDATE_RESULT));
        server.expect(requestTo(deleteUrl))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.filter.must[0].key").value("knowledgeId"))
                .andExpect(jsonPath("$.filter.must[0].match.value").value(7))
                .andRespond(okResult(UPDATE_RESULT));
        server.expect(requestTo(deleteUrl))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.filter.must[0].match.value").value(7))
                .andExpect(jsonPath("$.filter.must[1].key").value("revision"))
                .andExpect(jsonPath("$.filter.must[1].match.value").value(3))
                .andRespond(okResult(UPDATE_RESULT));
        server.expect(requestTo(deleteUrl))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.filter.must[0].match.value").value(7))
                .andExpect(jsonPath("$.filter.must[1].key").value("revision"))
                .andExpect(jsonPath("$.filter.must[1].range.lt").value(3))
                .andRespond(okResult(UPDATE_RESULT));

        service.deletePoints(Arrays.asList(firstId, secondId));
        service.deleteByKnowledgeId(7L);
        service.deleteByKnowledgeIdAndRevision(7L, 3L);
        service.deleteByKnowledgeIdAndRevisionLessThan(7L, 3L);
    }

    @Test
    void searchFiltersOnlyActiveRevisionsAndParsesResults() {
        Map<Long, Long> activeRevisions = new LinkedHashMap<Long, Long>();
        activeRevisions.put(7L, 3L);
        activeRevisions.put(8L, 5L);
        String result = "["
                + "{\"id\":\"4f2be18c-36ed-4b52-97f0-b2f5426b37f4\",\"score\":0.91,"
                + "\"payload\":{\"knowledgeId\":7,\"chunkId\":70,\"revision\":3,"
                + "\"chunkIndex\":0,\"heading\":\"第一章\"}},"
                + "{\"id\":\"b18775c8-2f54-46a2-a0f0-f8ee0662d7ad\",\"score\":0.82,"
                + "\"payload\":{\"knowledgeId\":8,\"chunkId\":80,\"revision\":5,"
                + "\"chunkIndex\":2,\"heading\":null}}]";

        server.expect(requestTo(COLLECTION_URL + "/points/search"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.with_payload").value(true))
                .andExpect(jsonPath("$.with_vector").value(false))
                .andExpect(jsonPath("$.limit").value(2))
                .andExpect(jsonPath("$.filter.should", hasSize(2)))
                .andExpect(jsonPath("$.filter.should[0].must[0].key").value("knowledgeId"))
                .andExpect(jsonPath("$.filter.should[0].must[0].match.value").value(7))
                .andExpect(jsonPath("$.filter.should[0].must[1].key").value("revision"))
                .andExpect(jsonPath("$.filter.should[0].must[1].match.value").value(3))
                .andExpect(jsonPath("$.filter.should[1].must[0].match.value").value(8))
                .andExpect(jsonPath("$.filter.should[1].must[1].match.value").value(5))
                .andRespond(okResult(result));

        List<QdrantSearchResult> results = service.search(
                Arrays.asList(0.1D, 0.2D, 0.3D), activeRevisions, 2);

        assertEquals(2, results.size());
        assertEquals(Long.valueOf(70L), results.get(0).getChunkId());
        assertEquals(Long.valueOf(7L), results.get(0).getKnowledgeId());
        assertEquals(3L, results.get(0).getRevision());
        assertEquals(0, results.get(0).getChunkIndex());
        assertEquals("第一章", results.get(0).getHeading());
        assertEquals(0.91D, results.get(0).getScore(), 0.000001D);
        assertEquals(Long.valueOf(80L), results.get(1).getChunkId());
        assertEquals(0.82D, results.get(1).getScore(), 0.000001D);
    }

    @Test
    void searchReturnsEmptyWithoutRequestWhenKnowledgeScopeIsEmpty() {
        List<QdrantSearchResult> results = service.search(
                Arrays.asList(0.1D, 0.2D, 0.3D), Collections.<Long, Long>emptyMap(), 10);

        assertTrue(results.isEmpty());
    }

    @Test
    void searchCapsLimit() {
        server.expect(requestTo(COLLECTION_URL + "/points/search"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.limit").value(100))
                .andRespond(okResult("[]"));

        List<QdrantSearchResult> results = service.search(
                Arrays.asList(0.1D, 0.2D, 0.3D), Collections.singletonMap(7L, 3L), 1000);

        assertTrue(results.isEmpty());
    }

    @Test
    void upstreamHttpFailureBecomesSafeRagException() {
        server.expect(requestTo(COLLECTION_URL + "/points/search"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR)
                        .body("{\"error\":\"secret upstream body\"}")
                        .contentType(MediaType.APPLICATION_JSON));

        RagException exception = assertThrows(RagException.class, () -> service.search(
                Arrays.asList(0.1D, 0.2D, 0.3D), Collections.singletonMap(7L, 3L), 5));

        assertEquals(502, exception.getStatus());
        assertFalse(exception.getMessage().contains("secret"));
    }

    @Test
    void qdrantStatusErrorBecomesSafeRagException() {
        server.expect(requestTo(COLLECTION_URL + "/points/search"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{\"result\":[],\"status\":{\"error\":\"secret status\"}}",
                        MediaType.APPLICATION_JSON));

        RagException exception = assertThrows(RagException.class, () -> service.search(
                Arrays.asList(0.1D, 0.2D, 0.3D), Collections.singletonMap(7L, 3L), 5));

        assertEquals(502, exception.getStatus());
        assertFalse(exception.getMessage().contains("secret"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void transportFailureUses503AndDoesNotExposeCause() {
        RestTemplate failingTemplate = mock(RestTemplate.class);
        when(failingTemplate.exchange(any(URI.class), eq(HttpMethod.POST),
                any(HttpEntity.class), eq(String.class)))
                .thenThrow(new ResourceAccessException("secret connection detail"));
        QdrantServiceImpl failingService = new QdrantServiceImpl(
                failingTemplate, new ObjectMapper(), properties);

        RagException exception = assertThrows(RagException.class, () -> failingService.search(
                Arrays.asList(0.1D, 0.2D, 0.3D), Collections.singletonMap(7L, 3L), 5));

        assertEquals(503, exception.getStatus());
        assertFalse(exception.getMessage().contains("secret"));
    }

    private void expectIndex(String field, ResponseCreator response) {
        server.expect(requestTo(INDEX_URL))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(jsonPath("$.field_name").value(field))
                .andExpect(jsonPath("$.field_schema").value("integer"))
                .andRespond(response);
    }

    private ResponseCreator collectionInfo(int size, String distance) {
        return okResult("{\"config\":{\"params\":{\"vectors\":{\"size\":" + size
                + ",\"distance\":\"" + distance + "\"}}},\"payload_schema\":{}}");
    }

    private ResponseCreator okResult(String result) {
        return withSuccess("{\"result\":" + result + ",\"status\":\"ok\",\"time\":0.001}",
                MediaType.APPLICATION_JSON);
    }
}
