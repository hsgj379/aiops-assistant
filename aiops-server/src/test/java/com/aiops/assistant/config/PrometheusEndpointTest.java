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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Prometheus 抓取端点的安全放行测试（上下文级，加载真实 {@link SecurityConfig} 与真实 SecurityFilterChain）。
 *
 * <p>安全口径与 {@code /actuator/health}、{@code /actuator/info} 一致：
 * Prometheus 抓取链路本身不需要业务认证，未携带 JWT 的请求必须通过过滤器链，
 * 不得被 {@code anyRequest().authenticated()} 拦截成 401；受保护的业务接口仍须返回 401。
 *
 * <p>说明：WebMvc 切片不加载 Actuator 的端点处理器映射，因此切片内抓取端点本身返回 404，
 * 本测试断言的是「过滤器链是否放行该路径」这一安全决策，而不是端点映射本身；
 * 指标内容与 exposition 格式由 {@code PrometheusScrapeEndpointTest} 用真实注册表端点验证。
 */
@WebMvcTest(controllers = HealthController.class)
@Import({SecurityConfig.class, JwtAuthFilter.class})
class PrometheusEndpointTest {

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

    /** 未登录访问 Prometheus 抓取端点：必须放行（不得 401/403）。 */
    @Test
    void prometheusScrapeEndpointIsPermittedWithoutToken() throws Exception {
        MvcResult result = mockMvc.perform(get("/actuator/prometheus")).andReturn();

        int status = result.getResponse().getStatus();
        assertFalse(status == 401 || status == 403,
                "Prometheus 抓取端点不应需要业务认证，实际状态码: " + status);
    }

    /** 对照：受保护业务接口未登录仍须 401，证明放行只作用于 Actuator 抓取端点。 */
    @Test
    void protectedBusinessEndpointStillRequiresAuthentication() throws Exception {
        mockMvc.perform(get("/api/alerts"))
                .andExpect(status().isUnauthorized());
    }

    /** 已有健康检查端点保持放行口径，防止放行配置被误改窄。 */
    @Test
    void healthEndpointRemainsPermittedWithoutToken() throws Exception {
        MvcResult result = mockMvc.perform(get("/actuator/health")).andReturn();

        int status = result.getResponse().getStatus();
        assertFalse(status == 401 || status == 403,
                "健康检查端点不应需要业务认证，实际状态码: " + status);
    }
}
