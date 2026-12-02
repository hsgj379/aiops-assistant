package com.aiops.assistant.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Webhook 接收方独立配置。secret 与 JWT_SECRET 严格分离。
 * 配置项：aiops.webhook.*
 *
 * 安全策略：
 * - Secret 必须通过 WEBHOOK_SECRET 环境变量注入；application.yml 中不提供默认值
 * - Secret 为空或空白字符时，所有 Webhook 请求被拒绝（控制器强制校验）
 * - Controller 在运行时进行校验；本类不主动 fail-fast，以便在不同 profile 下灵活覆盖
 *
 * 禁止：在日志、异常消息、HTTP 响应中泄露 secret 本身。
 */
@Configuration
@ConfigurationProperties(prefix = "aiops.webhook")
public class WebhookProperties {

    /** 独立签名密钥。必须显式配置，空值意味着端点拒绝所有请求。 */
    private String secret = "";

    /** 聚合规则 —— 同服务时间窗口（分钟） */
    private int correlationWindowMinutes = 5;

    /** Webhook 请求体大小上限（字节），默认 1MB。 */
    private long maxBodyBytes = 1024L * 1024L;

    /**
     * @return 已配置的 secret，或空字符串（未配置）
     */
    public String getSecret() { return secret; }

    /**
     * 不在 setter 中拒绝空值 —— 让 Controller 在请求链路上统一返回 403，
     * 保持与 Spring Properties 绑定机制一致。
     */
    public void setSecret(String secret) {
        this.secret = secret == null ? "" : secret;
    }

    public int getCorrelationWindowMinutes() { return correlationWindowMinutes; }
    public void setCorrelationWindowMinutes(int v) { this.correlationWindowMinutes = v; }

    public long getMaxBodyBytes() { return maxBodyBytes; }
    /** 非正值回退到 1MB，避免错误配置导致所有请求被拒或无限放行。 */
    public void setMaxBodyBytes(long v) { this.maxBodyBytes = v > 0 ? v : 1024L * 1024L; }

    /**
     * 判断 Webhook 端点是否处于可接收状态。
     * 空字符串或全空白 → 不可用。
     */
    public boolean isSecretConfigured() {
        return secret != null && !secret.trim().isEmpty();
    }
}
