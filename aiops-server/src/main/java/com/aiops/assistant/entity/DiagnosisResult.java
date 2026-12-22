package com.aiops.assistant.entity;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.GeneratedValue;
import javax.persistence.GenerationType;
import javax.persistence.Id;
import javax.persistence.Table;
import java.time.LocalDateTime;

/**
 * AI 诊断结果 —— 结构化持久化。
 * possible_causes / evidence / steps / suggestions / rag_refs 均为 JSON 数组。
 */
@Entity
@Table(name = "diagnosis_results")
public class DiagnosisResult {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "alert_id", nullable = false)
    private Long alertId;

    @Column(name = "creator_id")
    private Long creatorId;

    /** AUTO —— 新告警自动触发；MANUAL —— 用户点击重新诊断 */
    @Column(name = "source", nullable = false, length = 16)
    private String source = "AUTO";

    /** PENDING / RUNNING / SUCCESS / FAILED；RUNNING 超时由 errorCode=TIMEOUT（次数耗尽为 MAX_ATTEMPTS）标识，不是独立状态 */
    @Column(name = "status", nullable = false, length = 16)
    private String status = "PENDING";

    @Column(name = "conclusion", length = 1024)
    private String conclusion;

    @Column(name = "possible_causes", columnDefinition = "JSON")
    private String possibleCauses;

    @Column(name = "evidence", columnDefinition = "JSON")
    private String evidence;

    @Column(name = "steps", columnDefinition = "JSON")
    private String steps;

    @Column(name = "suggestions", columnDefinition = "JSON")
    private String suggestions;

    @Column(name = "model", length = 64)
    private String model;

    @Column(name = "rag_hit", nullable = false)
    private Boolean ragHit = false;

    @Column(name = "rag_refs", columnDefinition = "JSON")
    private String ragRefs;

    @Column(name = "prompt_tokens")
    private Integer promptTokens;

    @Column(name = "completion_tokens")
    private Integer completionTokens;

    @Column(name = "duration_ms")
    private Integer durationMs;

    @Column(name = "error_message", length = 2048)
    private String errorMessage;

    @Column(name = "error_code", length = 32)
    private String errorCode;

    /** 执行所有权令牌 —— 只有持有当前令牌的 Worker 才能写回结果（fencing）。 */
    @Column(name = "claim_token", length = 64)
    private String claimToken;

    @Column(name = "attempts", nullable = false)
    private Integer attempts = 0;

    @Column(name = "max_attempts", nullable = false)
    private Integer maxAttempts = 3;

    @Column(name = "next_retry_at")
    private LocalDateTime nextRetryAt;

    @Column(name = "started_at")
    private LocalDateTime startedAt;

    @Column(name = "ended_at")
    private LocalDateTime endedAt;

    @Column(name = "created_at", insertable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", insertable = false, updatable = false)
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getAlertId() { return alertId; }
    public void setAlertId(Long alertId) { this.alertId = alertId; }
    public Long getCreatorId() { return creatorId; }
    public void setCreatorId(Long creatorId) { this.creatorId = creatorId; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getConclusion() { return conclusion; }
    public void setConclusion(String conclusion) { this.conclusion = conclusion; }
    public String getPossibleCauses() { return possibleCauses; }
    public void setPossibleCauses(String possibleCauses) { this.possibleCauses = possibleCauses; }
    public String getEvidence() { return evidence; }
    public void setEvidence(String evidence) { this.evidence = evidence; }
    public String getSteps() { return steps; }
    public void setSteps(String steps) { this.steps = steps; }
    public String getSuggestions() { return suggestions; }
    public void setSuggestions(String suggestions) { this.suggestions = suggestions; }
    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }
    public Boolean getRagHit() { return ragHit; }
    public void setRagHit(Boolean ragHit) { this.ragHit = ragHit; }
    public String getRagRefs() { return ragRefs; }
    public void setRagRefs(String ragRefs) { this.ragRefs = ragRefs; }
    public Integer getPromptTokens() { return promptTokens; }
    public void setPromptTokens(Integer promptTokens) { this.promptTokens = promptTokens; }
    public Integer getCompletionTokens() { return completionTokens; }
    public void setCompletionTokens(Integer completionTokens) { this.completionTokens = completionTokens; }
    public Integer getDurationMs() { return durationMs; }
    public void setDurationMs(Integer durationMs) { this.durationMs = durationMs; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    public String getErrorCode() { return errorCode; }
    public void setErrorCode(String errorCode) { this.errorCode = errorCode; }
    public String getClaimToken() { return claimToken; }
    public void setClaimToken(String claimToken) { this.claimToken = claimToken; }
    public Integer getAttempts() { return attempts; }
    public void setAttempts(Integer attempts) { this.attempts = attempts; }
    public Integer getMaxAttempts() { return maxAttempts; }
    public void setMaxAttempts(Integer v) { this.maxAttempts = v == null ? 3 : v; }
    public LocalDateTime getNextRetryAt() { return nextRetryAt; }
    public void setNextRetryAt(LocalDateTime v) { this.nextRetryAt = v; }
    public LocalDateTime getStartedAt() { return startedAt; }
    public void setStartedAt(LocalDateTime startedAt) { this.startedAt = startedAt; }
    public LocalDateTime getEndedAt() { return endedAt; }
    public void setEndedAt(LocalDateTime endedAt) { this.endedAt = endedAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
