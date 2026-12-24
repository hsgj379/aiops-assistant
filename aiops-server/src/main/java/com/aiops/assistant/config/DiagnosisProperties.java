package com.aiops.assistant.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

@Configuration
@ConfigurationProperties(prefix = "aiops.diagnosis")
public class DiagnosisProperties {
    /** 每个任务最大执行次数（达到后 FAILED） */
    private int maxAttempts = 3;
    /** 调度器扫描间隔（毫秒） */
    private long recoveryScanMs = 3000L;
    /** RUNNING 状态超时（毫秒）—— 超过视为崩溃，重置 PENDING */
    private long runTimeoutMs = 300000L; // 5 分钟
    /** 指数退避基础间隔（毫秒）—— 第 N 次重试 = baseMs * 2^(N-1) */
    private long retryBackoffBaseMs = 30000L; // 30 秒

    /**
     * 自动诊断在「告警也无归属」时使用的检索主体用户 ID；
     * 为空（默认）时自动诊断只检索公共库，不跨入任何私有库。
     * 以 String 承载环境变量，避免空串直接绑定 Long 触发转换失败。
     */
    private String knowledgeSubjectUserId;

    public int getMaxAttempts() { return maxAttempts; }
    public void setMaxAttempts(int v) { this.maxAttempts = v <= 0 ? 1 : v; }
    public long getRecoveryScanMs() { return recoveryScanMs; }
    public void setRecoveryScanMs(long v) { this.recoveryScanMs = v < 500 ? 500 : v; }
    public long getRunTimeoutMs() { return runTimeoutMs; }
    public void setRunTimeoutMs(long v) { this.runTimeoutMs = v < 10000 ? 10000 : v; }
    public long getRetryBackoffBaseMs() { return retryBackoffBaseMs; }
    public void setRetryBackoffBaseMs(long v) { this.retryBackoffBaseMs = v < 1000 ? 1000 : v; }
    /** 解析为 Long；空白或非法数字时返回 null（只检索公共库）。 */
    public Long getKnowledgeSubjectUserId() {
        if (!StringUtils.hasText(knowledgeSubjectUserId)) {
            return null;
        }
        try {
            return Long.valueOf(knowledgeSubjectUserId.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }
    public void setKnowledgeSubjectUserId(String v) { this.knowledgeSubjectUserId = v; }
}
