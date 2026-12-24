package com.aiops.assistant.controller;

import com.aiops.assistant.config.WebhookProperties;
import com.aiops.assistant.dto.AlertmanagerWebhookPayload;
import com.aiops.assistant.dto.WebhookIngestResult;
import com.aiops.assistant.service.AlertService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Alertmanager Webhook 入口。
 *
 * 安全模型：
 * - Webhook 端点不做 JWT 鉴权（SecurityConfig permitAll），但控制器**始终**要求 HMAC-SHA256 签名。
 * - 签名密钥 aiops.webhook.secret 未配置 / 为空时，端点拒绝所有请求（HTTP 403）。
 * - 签名校验使用 MessageDigest.isEqual 常量时间比较，防时序攻击。
 * - Secret 值永不进入日志、异常或响应体。
 *
 * 请求格式：Alertmanager 默认 POST JSON；X-Signature: sha256=hex(HMAC-SHA256(body, secret))
 */
@RestController
@RequestMapping("/api/webhook")
public class AlertmanagerWebhookController {

    private static final Logger log = LoggerFactory.getLogger(AlertmanagerWebhookController.class);

    private final AlertService alertService;
    private final ObjectMapper objectMapper;
    private final WebhookProperties webhookProperties;

    public AlertmanagerWebhookController(AlertService alertService,
                                         ObjectMapper objectMapper,
                                         WebhookProperties webhookProperties) {
        this.alertService = alertService;
        this.objectMapper = objectMapper;
        this.webhookProperties = webhookProperties;
    }

    @PostMapping("/alertmanager")
    public Map<String, Object> receive(
            @RequestHeader(value = "X-Signature", required = false) String signature,
            @RequestBody(required = false) byte[] rawBody,
            HttpServletResponse response) {

        // 1. 强制校验：Secret 未配置 → 拒绝（不尝试解析 JSON，减少不必要处理）
        if (!webhookProperties.isSecretConfigured()) {
            log.warn("Webhook Secret 未配置，端点拒绝请求 — " +
                    "请设置 aiops.webhook.secret 或 WEBHOOK_SECRET 环境变量");
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            return buildForbidden("webhook_secret_not_configured");
        }

        // 2. 强制校验：缺少签名头
        if (!StringUtils.hasText(signature)) {
            log.warn("Webhook 缺少 X-Signature 头");
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            return buildForbidden("missing_signature");
        }

        if (rawBody == null || rawBody.length == 0) {
            log.warn("Webhook 请求体为空");
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            return buildError("bad_payload");
        }

        // 防御性二次校验（过滤器已限制，正常不会触发）
        if (rawBody.length > webhookProperties.getMaxBodyBytes()) {
            log.warn("Webhook 请求体超限: actual={}, limit={}",
                    rawBody.length, webhookProperties.getMaxBodyBytes());
            response.setStatus(413);
            return buildError("payload_too_large");
        }

        // 3. HMAC-SHA256 校验 —— 基于原始字节，避免字符集解码导致签名不一致；常量时间比较
        try {
            String normalized = signature.trim().toLowerCase(Locale.ROOT);
            if (!isWellFormedSha256Signature(normalized)) {
                log.warn("Webhook 签名格式非法：length={}", signature.length());
                response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                return buildForbidden("invalid_signature");
            }
            String expected = computeHmacSha256(webhookProperties.getSecret(), rawBody);
            if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                    normalized.getBytes(StandardCharsets.UTF_8))) {
                // 安全日志：不输出 expected / secret，仅保留长度等诊断信息
                log.warn("Webhook 签名校验失败：signatureLength={}", signature.length());
                response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                return buildForbidden("invalid_signature");
            }
        } catch (Exception ex) {
            log.error("Webhook 签名计算异常，拒绝请求：{}", ex.getClass().getSimpleName());
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            return buildForbidden("signature_error");
        }

        // 4. 解析 payload（Jackson 对 byte[] 默认按 UTF-8 解码）+ 输入校验
        AlertmanagerWebhookPayload payload;
        try {
            payload = objectMapper.readValue(rawBody, AlertmanagerWebhookPayload.class);
        } catch (Exception ex) {
            log.warn("Webhook JSON 解析失败: {}", ex.getMessage());
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            return buildError("bad_payload");
        }

        if (payload == null || !StringUtils.hasText(payload.getStatus())
                || payload.getAlerts() == null || payload.getAlerts().isEmpty()) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            return buildError("empty_payload");
        }

        // 5. 落库（逐条独立事务 + 幂等）
        WebhookIngestResult result = alertService.ingestWebhook(payload, new String(rawBody, StandardCharsets.UTF_8));

        // 6. 响应语义：
        //    - 全部成功 → 200 ok
        //    - 部分条目的永久性错误（超长/非法数据）→ 200 partial，避免 Alertmanager 对同一批无限重投
        //    - 存在瞬时数据库故障 → 503，让 Alertmanager 重投（重投是幂等的）
        if (result.isRetryable()) {
            log.warn("Webhook 存在瞬时故障，返回 503 触发重投: rejected={}", result.getRejected());
            response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
        }
        Map<String, Object> resp = new HashMap<String, Object>();
        resp.put("received", result.getTotal());
        resp.put("accepted", result.getAccepted());
        resp.put("rejected", result.getRejected());
        resp.put("status", result.getRejected() == 0 ? "ok" : "partial");
        if (result.getRejected() > 0) {
            List<Map<String, Object>> failures = new ArrayList<Map<String, Object>>();
            for (WebhookIngestResult.Failure failure : result.getFailures()) {
                Map<String, Object> item = new HashMap<String, Object>();
                item.put("index", failure.getIndex());
                item.put("fingerprint", failure.getFingerprint());
                item.put("retryable", failure.isRetryable());
                // 只回传异常类型与消息，不回显请求原文，避免把告警内容/敏感字段二次外泄到响应
                item.put("error", failure.getError());
                failures.add(item);
            }
            resp.put("failures", failures);
        }
        return resp;
    }

    /** 计算 HMAC-SHA256 签名（基于原始字节）。输出前缀 "sha256=" 与 Alertmanager / GitHub Webhook 风格一致。 */
    static String computeHmacSha256(String secret, byte[] body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] digest = mac.doFinal(body);
        StringBuilder sb = new StringBuilder("sha256=");
        for (byte b : digest) {
            sb.append(String.format("%02x", b & 0xff));
        }
        return sb.toString();
    }

    /**
     * 校验签名格式：{@code sha256=} + 64 位十六进制（调用方已转小写）。
     * 非法长度或非十六进制字符一律拒绝。
     */
    static boolean isWellFormedSha256Signature(String signature) {
        if (signature == null || signature.length() != 71 || !signature.startsWith("sha256=")) {
            return false;
        }
        for (int i = 7; i < signature.length(); i++) {
            char c = signature.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
            if (!hex) {
                return false;
            }
        }
        return true;
    }

    /** 403 响应 —— Secret 缺失 / 未配置 / 签名不匹配。 */
    private static Map<String, Object> buildForbidden(String reason) {
        Map<String, Object> resp = new HashMap<String, Object>();
        resp.put("status", "error");
        resp.put("error", reason);
        resp.put("received", 0);
        return resp;
    }

    /** 400 响应 —— JSON 解析 / 输入校验失败。 */
    private static Map<String, Object> buildError(String reason) {
        Map<String, Object> resp = new HashMap<String, Object>();
        resp.put("status", "error");
        resp.put("error", reason);
        resp.put("received", 0);
        return resp;
    }
}
