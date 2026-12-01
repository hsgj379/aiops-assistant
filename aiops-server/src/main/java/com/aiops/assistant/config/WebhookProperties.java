package com.aiops.assistant.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Webhook 接收方独立配置。secret 与 JWT_SECRET 严格分离。
 * 配置项：aiops.webhook.*
 */
@Configuration
@ConfigurationProperties(prefix = "aiops.webhook")
public class WebhookProperties {

    /** 独立签名密钥，不得复用 JWT_SECRET */
    private String secret = "";

    /** 聚合规则 —— 同服务时间窗口（分钟） */
    private int correlationWindowMinutes = 5;

    public String getSecret() { return secret; }
    public void setSecret(String secret) { this.secret = secret; }
    public int getCorrelationWindowMinutes() { return correlationWindowMinutes; }
    public void setCorrelationWindowMinutes(int v) { this.correlationWindowMinutes = v; }
}
