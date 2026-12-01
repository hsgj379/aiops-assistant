package com.aiops.assistant.service;

import com.aiops.assistant.dto.DiagnosisResultResponse;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface DiagnosisService {

    /**
     * 获取某告警的诊断记录：已有的返回最新一条，否则新建一条 PENDING。
     */
    DiagnosisResultResponse getOrCreatePendingForAlert(Long alertId);

    /**
     * 手动触发重新诊断 —— 新建一条 MANUAL 来源的诊断记录并立即执行。
     */
    DiagnosisResultResponse manualDiagnose(Long alertId, Long userId);

    /**
     * 实际执行 AI 诊断 —— 可被 EventListener 或外部调用。
     */
    void runDiagnosis(Long diagnosisId);

    /**
     * 诊断历史分页。
     */
    Page<DiagnosisResultResponse> history(Long creatorId, String status, Pageable pageable);
}
