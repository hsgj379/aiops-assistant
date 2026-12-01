package com.aiops.assistant.dto;

import java.util.ArrayList;
import java.util.List;

/**
 * 事件详情 —— 包含基本信息 + 关联告警 ID 列表 + 最新诊断 ID。
 */
public class IncidentDetailResponse extends IncidentResponse {

    private List<Long> alertIds = new ArrayList<Long>();

    public List<Long> getAlertIds() { return alertIds; }
    public void setAlertIds(List<Long> alertIds) { this.alertIds = alertIds; }
}
