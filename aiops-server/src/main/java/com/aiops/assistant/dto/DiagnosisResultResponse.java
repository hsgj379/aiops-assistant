package com.aiops.assistant.dto;

import com.aiops.assistant.entity.DiagnosisResult;

import java.time.LocalDateTime;

/**
 * AI 诊断结果前端投影。JSON 数组列保留为 String，前端按 JSON parse。
 */
public class DiagnosisResultResponse {

    private Long id;
    private Long alertId;
    private Long creatorId;
    private String source;
    private String status;
    private String conclusion;
    private String possibleCauses;
    private String evidence;
    private String steps;
    private String suggestions;
    private String model;
    private Boolean ragHit;
    private String ragRefs;
    private Integer promptTokens;
    private Integer completionTokens;
    private Integer durationMs;
    private String errorMessage;
    private String errorCode;
    private Integer attempts;
    private LocalDateTime startedAt;
    private LocalDateTime endedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public static DiagnosisResultResponse from(DiagnosisResult d) {
        DiagnosisResultResponse r = new DiagnosisResultResponse();
        r.id = d.getId();
        r.alertId = d.getAlertId();
        r.creatorId = d.getCreatorId();
        r.source = d.getSource();
        r.status = d.getStatus();
        r.conclusion = d.getConclusion();
        r.possibleCauses = d.getPossibleCauses();
        r.evidence = d.getEvidence();
        r.steps = d.getSteps();
        r.suggestions = d.getSuggestions();
        r.model = d.getModel();
        r.ragHit = d.getRagHit();
        r.ragRefs = d.getRagRefs();
        r.promptTokens = d.getPromptTokens();
        r.completionTokens = d.getCompletionTokens();
        r.durationMs = d.getDurationMs();
        r.errorMessage = d.getErrorMessage();
        r.errorCode = d.getErrorCode();
        r.attempts = d.getAttempts();
        r.startedAt = d.getStartedAt();
        r.endedAt = d.getEndedAt();
        r.createdAt = d.getCreatedAt();
        r.updatedAt = d.getUpdatedAt();
        return r;
    }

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
    public Integer getAttempts() { return attempts; }
    public void setAttempts(Integer attempts) { this.attempts = attempts; }
    public LocalDateTime getStartedAt() { return startedAt; }
    public void setStartedAt(LocalDateTime startedAt) { this.startedAt = startedAt; }
    public LocalDateTime getEndedAt() { return endedAt; }
    public void setEndedAt(LocalDateTime endedAt) { this.endedAt = endedAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
