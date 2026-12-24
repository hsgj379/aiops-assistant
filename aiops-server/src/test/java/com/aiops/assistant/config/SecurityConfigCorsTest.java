package com.aiops.assistant.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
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

    /**
     * 裸通配 {@code *} 与 allowCredentials 组合等于"任意站点可携带凭证跨域"，
     * 必须在配置绑定阶段就启动失败，而不是运行时静默放行。
     */
    @Test
    void wildcardPatternIsRejectedAtStartup() {
        SecurityConfig config = new SecurityConfig(mock(JwtAuthFilter.class), new ObjectMapper(), "*");

        IllegalStateException ex = assertThrows(IllegalStateException.class, config::corsConfigurationSource);
        assertTrue(ex.getMessage().contains("CORS_ALLOWED_ORIGIN_PATTERNS"));
    }

    /** 通配出现在多个模式中的任意一个，同样拒绝启动。 */
    @Test
    void wildcardAmongOtherPatternsIsRejectedAtStartup() {
        SecurityConfig config = new SecurityConfig(mock(JwtAuthFilter.class), new ObjectMapper(),
                " https://aiops.example.com , * ");

        assertThrows(IllegalStateException.class, config::corsConfigurationSource);
    }

    /**
     * 只拦裸 {@code *} 不够：{@code http://*}、{@code *://*} 的主机段同样是通配，
     * 与 allowCredentials 组合依旧等于"任意站点带凭证跨域"。
     */
    @Test
    void schemeWildcardHostIsRejectedAtStartup() {
        for (String pattern : new String[]{"http://*", "*://*", "http://*:8080"}) {
            SecurityConfig config = new SecurityConfig(mock(JwtAuthFilter.class), new ObjectMapper(), pattern);
            assertThrows(IllegalStateException.class, config::corsConfigurationSource, "应拒绝: " + pattern);
        }
    }

    /** 主机段具体、只有端口通配的模式必须继续允许（本地开发默认值就依赖它）。 */
    @Test
    void portWildcardWithConcreteHostIsAllowed() {
        SecurityConfig config = new SecurityConfig(mock(JwtAuthFilter.class), new ObjectMapper(),
                "http://localhost:*,http://127.0.0.1:*");

        CorsConfiguration cors = corsFor(config);
        assertTrue(cors.getAllowedOriginPatterns().contains("http://localhost:*"));
        assertFalse(SecurityConfig.isWildcardOrigin("http://localhost:*"));
        assertTrue(SecurityConfig.isWildcardOrigin("http://*"));
        assertTrue(SecurityConfig.isWildcardOrigin("*"));
        assertTrue(SecurityConfig.isWildcardOrigin("*://*"));
        assertFalse(SecurityConfig.isWildcardOrigin("https://*.example.com"));
    }

    private CorsConfiguration corsFor(SecurityConfig config) {
        CorsConfigurationSource source = config.corsConfigurationSource();
        CorsConfiguration cors = source.getCorsConfiguration(new MockHttpServletRequest("GET", "/api/alerts"));
        assertNotNull(cors);
        return cors;
    }
}
