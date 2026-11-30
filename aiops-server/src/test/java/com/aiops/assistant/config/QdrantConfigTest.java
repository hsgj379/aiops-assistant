package com.aiops.assistant.config;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class QdrantConfigTest {

    @Test
    void rejectsDistanceMetricsWithDifferentScoreSemantics() {
        QdrantProperties properties = new QdrantProperties();
        assertThrows(IllegalArgumentException.class, () -> properties.setDistance("Euclid"));
        properties.setDistance(" cosine ");
        assertEquals("Cosine", properties.getDistance());
    }

    @Test
    void addsTrimmedApiKeyHeaderWhenConfigured() {
        QdrantProperties properties = new QdrantProperties();
        properties.setApiKey("  test-secret  ");
        RestTemplate restTemplate = new QdrantConfig().qdrantRestTemplate(properties);
        MockRestServiceServer server = MockRestServiceServer.createServer(restTemplate);
        server.expect(requestTo("http://127.0.0.1:6333/health"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("api-key", "test-secret"))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        restTemplate.getForEntity("http://127.0.0.1:6333/health", String.class);

        server.verify();
    }

    @Test
    void omitsApiKeyAndDoesNotThrowForHttpErrors() {
        QdrantProperties properties = new QdrantProperties();
        RestTemplate restTemplate = new QdrantConfig().qdrantRestTemplate(properties);
        MockRestServiceServer server = MockRestServiceServer.createServer(restTemplate);
        server.expect(requestTo("http://127.0.0.1:6333/health"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(request -> assertFalse(request.getHeaders().containsKey("api-key")))
                .andRespond(withStatus(HttpStatus.BAD_GATEWAY)
                        .body("upstream error")
                        .contentType(MediaType.TEXT_PLAIN));

        ResponseEntity<String> response = restTemplate.getForEntity(
                "http://127.0.0.1:6333/health", String.class);

        assertEquals(HttpStatus.BAD_GATEWAY, response.getStatusCode());
        server.verify();
    }
}
