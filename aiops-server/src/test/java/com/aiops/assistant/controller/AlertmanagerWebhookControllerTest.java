package com.aiops.assistant.controller;

import com.aiops.assistant.config.WebhookProperties;
import com.aiops.assistant.dto.AlertmanagerWebhookPayload;
import com.aiops.assistant.dto.WebhookIngestResult;
import com.aiops.assistant.service.AlertService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Webhook 鉴权单测（直接调用控制器，不启动完整容器）。
 */
class AlertmanagerWebhookControllerTest {

    private static final String SECRET = "unit-test-secret";

    private AlertService alertService;
    private WebhookProperties properties;
    private AlertmanagerWebhookController controller;

    private static final String BODY =
            "{\"status\":\"firing\",\"alerts\":[{\"status\":\"firing\",\"fingerprint\":\"fp-1\"," +
            "\"labels\":{\"alertname\":\"HighCPU\"},\"annotations\":{\"summary\":\"CPU high\"}}]}";

    @BeforeEach
    void setUp() {
        alertService = mock(AlertService.class);
        properties = new WebhookProperties();
        properties.setSecret(SECRET);
        controller = new AlertmanagerWebhookController(alertService, new ObjectMapper(), properties);
        // 默认：单条告警全部接收成功（具体失败语义由 WebhookBatchSemanticsIT 用真实事务验证）
        when(alertService.ingestWebhook(any(), anyString())).thenReturn(new WebhookIngestResult(1));
    }

    @Test
    void rejectsWhenSecretNotConfigured() {
        properties.setSecret("");
        MockHttpServletResponse response = new MockHttpServletResponse();

        Map<String, Object> result = controller.receive(signature(BODY), bytes(BODY), response);

        assertEquals(403, response.getStatus());
        assertEquals("webhook_secret_not_configured", result.get("error"));
        verifyNoInteractions(alertService);
    }

    @Test
    void rejectsWhenSecretIsBlank() {
        properties.setSecret("   ");
        MockHttpServletResponse response = new MockHttpServletResponse();

        Map<String, Object> result = controller.receive(signature(BODY), bytes(BODY), response);

        assertEquals(403, response.getStatus());
        assertEquals("webhook_secret_not_configured", result.get("error"));
        verifyNoInteractions(alertService);
    }

    @Test
    void rejectsWhenSignatureMissing() {
        MockHttpServletResponse response = new MockHttpServletResponse();

        Map<String, Object> result = controller.receive(null, bytes(BODY), response);

        assertEquals(403, response.getStatus());
        assertEquals("missing_signature", result.get("error"));
        verifyNoInteractions(alertService);
    }

    @Test
    void rejectsWhenSignatureWrong() {
        MockHttpServletResponse response = new MockHttpServletResponse();

        Map<String, Object> result = controller.receive("sha256=deadbeef", bytes(BODY), response);

        assertEquals(403, response.getStatus());
        assertEquals("invalid_signature", result.get("error"));
        verifyNoInteractions(alertService);
    }

    @Test
    void rejectsEmptyBody() {
        MockHttpServletResponse response = new MockHttpServletResponse();

        Map<String, Object> result = controller.receive(signature(""), new byte[0], response);

        assertEquals(400, response.getStatus());
        assertEquals("bad_payload", result.get("error"));
        verifyNoInteractions(alertService);
    }

    @Test
    void acceptsCorrectSignature() {
        MockHttpServletResponse response = new MockHttpServletResponse();

        Map<String, Object> result = controller.receive(signature(BODY), bytes(BODY), response);

        assertEquals(200, response.getStatus());
        assertEquals(1, result.get("received"));
        verify(alertService).ingestWebhook(any(AlertmanagerWebhookPayload.class), anyString());
    }

    @Test
    void acceptsChinesePayloadSignedOverRawBytes() throws Exception {
        String chineseBody = "{\"status\":\"firing\",\"alerts\":[{\"status\":\"firing\"," +
                "\"fingerprint\":\"fp-中文-1\",\"labels\":{\"alertname\":\"CPU告警\"}," +
                "\"annotations\":{\"summary\":\"CPU 使用率超过 90%\"}}]}";
        byte[] raw = chineseBody.getBytes(StandardCharsets.UTF_8);
        MockHttpServletResponse response = new MockHttpServletResponse();

        Map<String, Object> result = controller.receive(
                AlertmanagerWebhookController.computeHmacSha256(SECRET, raw), raw, response);

        assertEquals(200, response.getStatus());
        assertEquals(1, result.get("received"));
        verify(alertService).ingestWebhook(any(AlertmanagerWebhookPayload.class), anyString());
        assertTrue(response.getStatus() == 200);
    }

    @Test
    void rejectsSignatureComputedOverDifferentlyEncodedBytes() throws Exception {
        // 非 ASCII 内容在 UTF-8 与 ISO-8859-1 下字节不同：用错误编码算出的签名必须被拒绝，
        // 证明校验针对原始字节而非"解码后再编码"的字符串
        String nonAsciiBody = "{\"receiver\":\"ops\",\"status\":\"firing\",\"alerts\":[{\"status\":\"firing\","
                + "\"fingerprint\":\"fp-cn\",\"labels\":{\"alertname\":\"磁盘告警\"}}]}";
        byte[] wrongBytes = nonAsciiBody.getBytes(StandardCharsets.ISO_8859_1);
        byte[] realBytes = nonAsciiBody.getBytes(StandardCharsets.UTF_8);
        org.junit.jupiter.api.Assertions.assertFalse(java.util.Arrays.equals(wrongBytes, realBytes), "前提：两种编码字节必须不同");

        MockHttpServletResponse response = new MockHttpServletResponse();
        controller.receive(AlertmanagerWebhookController.computeHmacSha256(SECRET, wrongBytes),
                realBytes, response);

        assertEquals(403, response.getStatus());
        verifyNoInteractions(alertService);
    }

    @Test
    void acceptsUppercaseSignature() {
        MockHttpServletResponse response = new MockHttpServletResponse();

        Map<String, Object> result = controller.receive(
                signature(BODY).toUpperCase(), bytes(BODY), response);

        assertEquals(200, response.getStatus());
        assertEquals(1, result.get("received"));
    }

    @Test
    void rejectsInvalidSignatureFormat() {
        MockHttpServletResponse response = new MockHttpServletResponse();
        String nonHex = "sha256=" + repeat('z', 64);

        Map<String, Object> result = controller.receive(nonHex, bytes(BODY), response);

        assertEquals(403, response.getStatus());
        assertEquals("invalid_signature", result.get("error"));
        verifyNoInteractions(alertService);
    }

    @Test
    void rejectsShortSignature() {
        MockHttpServletResponse response = new MockHttpServletResponse();

        Map<String, Object> result = controller.receive("sha256=abc", bytes(BODY), response);

        assertEquals(403, response.getStatus());
        assertEquals("invalid_signature", result.get("error"));
    }

    @Test
    void signatureFailureLogDoesNotLeakExpectedMac() {
        ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger)
                org.slf4j.LoggerFactory.getLogger(AlertmanagerWebhookController.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            MockHttpServletResponse response = new MockHttpServletResponse();
            // 用原 body 的签名配篡改后的 body → 格式合法但校验失败
            controller.receive(signature(BODY), bytes(BODY + " "), response);

            assertEquals(403, response.getStatus());
            String joined = appender.list.stream()
                    .map(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage)
                    .collect(java.util.stream.Collectors.joining("\n"))
                    .toLowerCase();
            org.junit.jupiter.api.Assertions.assertFalse(joined.contains("expected"));
            org.junit.jupiter.api.Assertions.assertFalse(joined.contains(SECRET));
        } finally {
            logger.detachAppender(appender);
        }
    }

    private static String repeat(char c, int count) {
        StringBuilder sb = new StringBuilder(count);
        for (int i = 0; i < count; i++) {
            sb.append(c);
        }
        return sb.toString();
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static String signature(String body) {
        try {
            return AlertmanagerWebhookController.computeHmacSha256(SECRET, bytes(body));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }
}
