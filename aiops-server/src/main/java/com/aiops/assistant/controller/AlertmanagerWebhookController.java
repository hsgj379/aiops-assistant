package com.aiops.assistant.controller;

import com.aiops.assistant.config.WebhookProperties;
import com.aiops.assistant.dto.AlertmanagerWebhookPayload;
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
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;

/**
 * Alertmanager Webhook 入口。
 *
 * 本端点在 SecurityConfig 中 permitAll（无需 JWT）；可选 HMAC-SHA256 签名校验。
 * 真实处理委托 AlertService.ingestWebhook —— 逐条幂等落库。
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
            @RequestBody String rawBody) {

        // 1. 可选签名校验
        String secret = webhookProperties.getSecret();
        if (StringUtils.hasText(secret)) {
            if (!StringUtils.hasText(signature)) {
                log.warn("Webhook 缺少 X-Signature 头，但已配置 secret");
                return buildError("missing_signature");
            }
            try {
                String expected = computeHmacSha256(secret, rawBody);
                if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                        signature.getBytes(StandardCharsets.UTF_8))) {
                    log.warn("Webhook 签名校验失败: expected={}, received={}", expected, signature);
                    return buildError("invalid_signature");
                }
            } catch (Exception ex) {
                log.error("Webhook 签名计算异常: {}", ex.getMessage());
                return buildError("signature_error");
            }
        }

        // 2. 解析 payload
        AlertmanagerWebhookPayload payload;
        try {
            payload = objectMapper.readValue(rawBody, AlertmanagerWebhookPayload.class);
        } catch (Exception ex) {
            log.warn("Webhook JSON 解析失败: {}", ex.getMessage());
            return buildError("bad_payload");
        }

        if (payload == null || !StringUtils.hasText(payload.getStatus())
                || payload.getAlerts() == null || payload.getAlerts().isEmpty()) {
            return buildError("empty_payload");
        }

        // 3. 落库（幂等）
        alertService.ingestWebhook(payload, rawBody);

        // 4. 返回成功
        Map<String, Object> resp = new HashMap<String, Object>();
        resp.put("received", payload.getAlerts().size());
        resp.put("status", "ok");
        return resp;
    }

    private static String computeHmacSha256(String secret, String body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] digest = mac.doFinal(body.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder("sha256=");
        for (byte b : digest) {
            sb.append(String.format("%02x", b & 0xff));
        }
        return sb.toString();
    }

    private static Map<String, Object> buildError(String reason) {
        Map<String, Object> resp = new HashMap<String, Object>();
        resp.put("received", 0);
        resp.put("status", "error");
        resp.put("error", reason);
        return resp;
    }
}
