package com.aiops.assistant.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;

class SecurityConfigCorsTest {

    @Test
    void defaultsToLocalDevelopmentOriginsOnly() {
        SecurityConfig config = new SecurityConfig(mock(JwtAuthFilter.class), new ObjectMapper(), "");

        CorsConfiguration cors = corsFor(config);

        assertEquals(Arrays.asList("http://localhost:*", "http://127.0.0.1:*"),
                cors.getAllowedOriginPatterns());
        assertEquals("http://localhost:5173", cors.checkOrigin("http://localhost:5173"));
        assertNull(cors.checkOrigin("https://evil.example.com"));
    }

    @Test
    void usesConfiguredPatternsTrimmed() {
        SecurityConfig config = new SecurityConfig(mock(JwtAuthFilter.class), new ObjectMapper(),
                " https://aiops.example.com , https://console.example.com ");

        CorsConfiguration cors = corsFor(config);

        assertEquals(Arrays.asList("https://aiops.example.com", "https://console.example.com"),
                cors.getAllowedOriginPatterns());
        assertEquals("https://aiops.example.com", cors.checkOrigin("https://aiops.example.com"));
        assertNull(cors.checkOrigin("http://localhost:5173"));
    }

    @Test
    void blankPatternsFallBackToDefaults() {
        SecurityConfig config = new SecurityConfig(mock(JwtAuthFilter.class), new ObjectMapper(), " ,  ");

        CorsConfiguration cors = corsFor(config);

        assertEquals(Arrays.asList("http://localhost:*", "http://127.0.0.1:*"),
                cors.getAllowedOriginPatterns());
    }

    private CorsConfiguration corsFor(SecurityConfig config) {
        CorsConfigurationSource source = config.corsConfigurationSource();
        CorsConfiguration cors = source.getCorsConfiguration(new MockHttpServletRequest("GET", "/api/alerts"));
        assertNotNull(cors);
        return cors;
    }
}
