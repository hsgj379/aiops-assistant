package com.aiops.assistant.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Map;

/**
 * Alertmanager Webhook 推送的 JSON 结构。
 * 官方文档：https://prometheus.io/docs/alerting/latest/configuration/#webhook_config
 *
 * 我们只解析需要的字段；所有 labels/annotations 保留为 Map 存入 JSON 列。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class AlertmanagerWebhookPayload {

    @JsonProperty("status")
    private String status;   // firing | resolved

    @JsonProperty("receiver")
    private String receiver;

    @JsonProperty("alerts")
    private List<AlertItem> alerts;

    @JsonProperty("groupLabels")
    private Map<String, String> groupLabels;

    @JsonProperty("commonLabels")
    private Map<String, String> commonLabels;

    @JsonProperty("commonAnnotations")
    private Map<String, String> commonAnnotations;

    @JsonProperty("externalURL")
    private String externalURL;

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getReceiver() { return receiver; }
    public void setReceiver(String receiver) { this.receiver = receiver; }
    public List<AlertItem> getAlerts() { return alerts; }
    public void setAlerts(List<AlertItem> alerts) { this.alerts = alerts; }
    public Map<String, String> getGroupLabels() { return groupLabels; }
    public void setGroupLabels(Map<String, String> groupLabels) { this.groupLabels = groupLabels; }
    public Map<String, String> getCommonLabels() { return commonLabels; }
    public void setCommonLabels(Map<String, String> commonLabels) { this.commonLabels = commonLabels; }
    public Map<String, String> getCommonAnnotations() { return commonAnnotations; }
    public void setCommonAnnotations(Map<String, String> commonAnnotations) { this.commonAnnotations = commonAnnotations; }
    public String getExternalURL() { return externalURL; }
    public void setExternalURL(String externalURL) { this.externalURL = externalURL; }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class AlertItem {
        @JsonProperty("status")
        private String status;          // firing | resolved
        @JsonProperty("labels")
        private Map<String, String> labels;
        @JsonProperty("annotations")
        private Map<String, String> annotations;
        @JsonProperty("startsAt")
        private String startsAt;       // RFC3339
        @JsonProperty("endsAt")
        private String endsAt;
        @JsonProperty("generatorURL")
        private String generatorURL;
        @JsonProperty("fingerprint")
        private String fingerprint;

        public String getStatus() { return status; }
        public void setStatus(String status) { this.status = status; }
        public Map<String, String> getLabels() { return labels; }
        public void setLabels(Map<String, String> labels) { this.labels = labels; }
        public Map<String, String> getAnnotations() { return annotations; }
        public void setAnnotations(Map<String, String> annotations) { this.annotations = annotations; }
        public String getStartsAt() { return startsAt; }
        public void setStartsAt(String startsAt) { this.startsAt = startsAt; }
        public String getEndsAt() { return endsAt; }
        public void setEndsAt(String endsAt) { this.endsAt = endsAt; }
        public String getGeneratorURL() { return generatorURL; }
        public void setGeneratorURL(String generatorURL) { this.generatorURL = generatorURL; }
        public String getFingerprint() { return fingerprint; }
        public void setFingerprint(String fingerprint) { this.fingerprint = fingerprint; }
    }
}
