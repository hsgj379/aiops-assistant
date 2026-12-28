package com.aiops.assistant.config;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.binder.jvm.JvmMemoryMetrics;
import io.micrometer.prometheus.PrometheusConfig;
import io.micrometer.prometheus.PrometheusMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.endpoint.web.WebEndpointResponse;
import org.springframework.boot.actuate.metrics.export.prometheus.PrometheusScrapeEndpoint;
import org.springframework.boot.actuate.metrics.export.prometheus.TextOutputFormat;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Prometheus 抓取端点的指标内容单测：直接使用真实的 {@link PrometheusMeterRegistry} 与
 * Boot 提供的 {@link PrometheusScrapeEndpoint}，验证抓取结果为 Prometheus 文本 exposition 格式，
 * 且 JVM 绑定指标与测试内注册的自定义计数器都出现在输出中。
 *
 * <p>本测试不启动 Web 容器、不连接 MySQL / Qdrant / AI 服务；安全放行见 {@link PrometheusEndpointTest}。
 */
class PrometheusScrapeEndpointTest {

    @Test
    void scrapeExposesExpositionFormatAndRegisteredMetrics() {
        PrometheusMeterRegistry registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        new JvmMemoryMetrics().bindTo(registry);

        Counter counter = Counter.builder("aiops_test_scrape_check")
                .description("Prometheus 抓取链路自检计数器")
                .register(registry);
        counter.increment(7);

        PrometheusScrapeEndpoint endpoint = new PrometheusScrapeEndpoint(registry.getPrometheusRegistry());
        WebEndpointResponse<String> response =
                endpoint.scrape(TextOutputFormat.CONTENT_TYPE_004, Collections.<String>emptySet());

        assertEquals(200, response.getStatus());
        String body = response.getBody();
        assertNotNull(body, "抓取内容不能为空");
        assertTrue(body.contains("# HELP"), "exposition 格式缺少 HELP 注释段");
        assertTrue(body.contains("# TYPE"), "exposition 格式缺少 TYPE 段");
        assertTrue(body.contains("jvm_memory_used_bytes"), "缺少 Micrometer 自动绑定的 JVM 内存指标");
        assertTrue(body.contains("aiops_test_scrape_check"), "测试内注册的自定义计数器未被抓取到");
        assertTrue(body.contains("aiops_test_scrape_check_total"), "计数器 _total 序列未出现在抓取内容中");
    }
}
