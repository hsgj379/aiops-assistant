package com.aiops.assistant.config;

import com.aiops.assistant.controller.HealthController;
import com.aiops.assistant.service.HealthService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CORS 策略的 Spring 上下文级测试（不是"new 一个配置对象"的单测）。
 *
 * <p>这里加载真实的 {@link SecurityConfig} 与真实的 {@code SecurityFilterChain}，
 * 由 Spring Security 的 {@code CorsConfigurer} 自行挑选 CORS Filter，
 * 因此可以抓出"上下文里另有一个同名候选 Bean 把配置遮蔽掉"这类只有真实上下文才暴露的问题。
 *
 * <p>升级前的红证据：删除 {@code WebMvcConfig} 之前，同类断言
 * {@code Origin: https://evil.example.com} 的预检返回 200，并回显
 * {@code Access-Control-Allow-Origin: https://evil.example.com} +
 * {@code Access-Control-Allow-Credentials: true}（见 docs/upgrade/change-log.md）。
 */
@WebMvcTest(controllers = HealthController.class)
@Import({SecurityConfig.class, JwtAuthFilter.class})
class CorsPolicyTest {

    private static final String ALLOWED_ORIGIN = "http://localhost:3100";
    private static final String FOREIGN_ORIGIN = "https://evil.example.com";

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private HealthService healthService;

    @MockBean
    private JwtUtil jwtUtil;

    @MockBean
    private UserDetailsService userDetailsService;

    @MockBean
    private WebhookProperties webhookProperties;

    /** 非法 Origin 的预检必须被拒绝，且不得回显任何 ACAO。 */
    @Test
    void preflightFromForeignOriginIsRejected() throws Exception {
        mockMvc.perform(options("/api/health")
                        .header("Origin", FOREIGN_ORIGIN)
                        .header("Access-Control-Request-Method", "GET"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }

    /** 合法 Origin 的预检只返回一个且正确的 ACAO，并允许凭证。 */
    @Test
    void preflightFromAllowedOriginReturnsSingleCorrectAcao() throws Exception {
        MvcResult result = mockMvc.perform(options("/api/health")
                        .header("Origin", ALLOWED_ORIGIN)
                        .header("Access-Control-Request-Method", "GET"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Credentials", "true"))
                .andReturn();

        assertEquals(Collections.singletonList(ALLOWED_ORIGIN),
                result.getResponse().getHeaders("Access-Control-Allow-Origin"),
                "只允许一个 Access-Control-Allow-Origin，且必须是请求来源本身（不能是 *）");
    }

    /** 简单请求（非预检）来自非法 Origin：不得回显 ACAO，且必须 403（不能"200 无头"式静默放行）。 */
    @Test
    void simpleRequestFromForeignOriginGetsNoAcao() throws Exception {
        mockMvc.perform(get("/api/health").header("Origin", FOREIGN_ORIGIN))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }

    /** 简单请求来自合法 Origin：回显该来源，且只有一个 ACAO 头。 */
    @Test
    void simpleRequestFromAllowedOriginEchoesOrigin() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/health").header("Origin", ALLOWED_ORIGIN))
                .andExpect(status().isOk())
                .andReturn();

        assertEquals(Collections.singletonList(ALLOWED_ORIGIN),
                result.getResponse().getHeaders("Access-Control-Allow-Origin"));
    }
}
