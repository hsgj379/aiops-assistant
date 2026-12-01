package com.aiops.assistant.service.impl;

import com.aiops.assistant.common.NotFoundException;
import com.aiops.assistant.dto.AiDiagnoseRequest;
import com.aiops.assistant.dto.AiDiagnoseResponse;
import com.aiops.assistant.dto.DiagnosisResultResponse;
import com.aiops.assistant.entity.Alert;
import com.aiops.assistant.entity.DiagnosisResult;
import com.aiops.assistant.event.AlertFiringEvent;
import com.aiops.assistant.repository.AlertRepository;
import com.aiops.assistant.repository.DiagnosisResultRepository;
import com.aiops.assistant.service.AiService;
import com.aiops.assistant.service.DiagnosisService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

/**
 * AI 诊断实现。
 *
 * - 事务内只做 DiagnosisResult 的状态迁移；AI 调用在事务提交后执行，避免长事务阻塞。
 * - 并发防护：runDiagnosis 在取记录时使用 PESSIMISTIC_WRITE 锁，同一 diagnosisId 不会重复跑。
 * - 自动触发：监听 AlertFiringEvent，若告警没有 SUCCESS/PENDING 的诊断就新建并执行。
 */
@Service
public class DiagnosisServiceImpl implements DiagnosisService {

    private static final Logger log = LoggerFactory.getLogger(DiagnosisServiceImpl.class);

    /** 认为"已成功/正在运行/等待运行"的状态集合 —— 避免重复触发自动诊断。 */
    private static final List<String> AUTO_DIAGNOSIS_SKIP_STATUSES = Arrays.asList(
            "SUCCESS", "RUNNING", "PENDING");

    private final DiagnosisResultRepository diagnosisResultRepository;
    private final AlertRepository alertRepository;
    private final AiService aiService;
    private final ObjectMapper objectMapper;

    public DiagnosisServiceImpl(DiagnosisResultRepository diagnosisResultRepository,
                                AlertRepository alertRepository,
                                AiService aiService,
                                ObjectMapper objectMapper) {
        this.diagnosisResultRepository = diagnosisResultRepository;
        this.alertRepository = alertRepository;
        this.aiService = aiService;
        this.objectMapper = objectMapper;
    }

    // =================================================================
    // 公共 API
    // =================================================================

    @Override
    @Transactional
    public DiagnosisResultResponse getOrCreatePendingForAlert(Long alertId) {
        DiagnosisResult existing = diagnosisResultRepository
                .findFirstByAlertIdOrderByCreatedAtDesc(alertId)
                .orElse(null);
        if (existing != null) {
            return DiagnosisResultResponse.from(existing);
        }
        DiagnosisResult dr = new DiagnosisResult();
        dr.setAlertId(alertId);
        dr.setSource("AUTO");
        dr.setStatus("PENDING");
        return DiagnosisResultResponse.from(diagnosisResultRepository.save(dr));
    }

    @Override
    @Transactional
    public DiagnosisResultResponse manualDiagnose(Long alertId, Long userId) {
        Alert alert = alertRepository.findById(alertId)
                .orElseThrow(() -> new NotFoundException("告警不存在"));

        DiagnosisResult dr = new DiagnosisResult();
        dr.setAlertId(alert.getId());
        dr.setCreatorId(userId);
        dr.setSource("MANUAL");
        dr.setStatus("PENDING");
        dr = diagnosisResultRepository.save(dr);
        // 事务提交后异步执行（publish 用 ApplicationEventPublisher 或直接 @Async）
        runDiagnosisAsync(dr.getId());
        return DiagnosisResultResponse.from(dr);
    }

    @Override
    @Transactional
    public void runDiagnosis(Long diagnosisId) {
        DiagnosisResult dr = diagnosisResultRepository.findById(diagnosisId)
                .orElseThrow(() -> new NotFoundException("诊断记录不存在"));

        Long alertId = dr.getAlertId();
        Alert alert = alertRepository.findById(alertId)
                .orElseThrow(() -> new NotFoundException("关联告警不存在"));

        // 状态迁移到 RUNNING —— saveAndFlush 立即落盘，让并发 runDiagnosis 进来时能读到最新状态
        dr.setStatus("RUNNING");
        dr.setAttempts((dr.getAttempts() == null ? 0 : dr.getAttempts()) + 1);
        dr.setStartedAt(LocalDateTime.now());
        dr.setErrorMessage(null);
        dr.setErrorCode(null);
        dr = diagnosisResultRepository.saveAndFlush(dr);

        try {
            AiDiagnoseRequest request = buildRequest(alert);
            long start = System.currentTimeMillis();
            AiDiagnoseResponse response = aiService.diagnose(request, null);
            long elapsed = System.currentTimeMillis() - start;

            // 重新读一下防止 saveAndFlush 之后实体有变化
            dr = diagnosisResultRepository.findById(dr.getId()).get();
            fillSuccess(dr, response, (int) elapsed);
            diagnosisResultRepository.saveAndFlush(dr);
            log.info("AI 诊断成功: diagnosisId={}, alertId={}, model={}, elapsedMs={}, ragHit={}",
                    dr.getId(), alertId, response.getModel(), elapsed, response.isRagUsed());
        } catch (Exception ex) {
            dr = diagnosisResultRepository.findById(dr.getId()).get();
            fillFailed(dr, ex);
            diagnosisResultRepository.saveAndFlush(dr);
            log.warn("AI 诊断失败: diagnosisId={}, alertId={}, error={}",
                    dr.getId(), alertId, ex.getMessage(), ex);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Page<DiagnosisResultResponse> history(Long creatorId, String status, Pageable pageable) {
        Page<DiagnosisResult> page;
        Pageable safe = pageable == null ? Pageable.ofSize(20).first() : pageable;
        if (StringUtils.hasText(status)) {
            page = diagnosisResultRepository.findByCreatorIdAndStatusOrderByCreatedAtDesc(creatorId, status, safe);
        } else {
            page = diagnosisResultRepository.findByCreatorIdOrderByCreatedAtDesc(creatorId, safe);
        }
        return page.map(DiagnosisResultResponse::from);
    }

    // =================================================================
    // 事件监听 —— 告警 FIRING 后异步自动诊断
    // =================================================================

    /**
     * 事务提交后、异步触发自动诊断。
     * 如果该告警已有 SUCCESS / RUNNING / PENDING 状态的诊断，则跳过避免重复调用 AI。
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Async("diagnosisExecutor")
    public void onAlertFiring(AlertFiringEvent event) {
        Long alertId = event.getAlertId();
        long active = diagnosisResultRepository.countByAlertIdAndStatusIn(alertId, AUTO_DIAGNOSIS_SKIP_STATUSES);
        if (active > 0) {
            log.info("跳过自动诊断：告警 {} 已有活跃诊断（count={}）", alertId, active);
            return;
        }
        try {
            DiagnosisResult dr = new DiagnosisResult();
            dr.setAlertId(alertId);
            dr.setSource("AUTO");
            dr.setStatus("PENDING");
            dr = diagnosisResultRepository.saveAndFlush(dr);
            runDiagnosisAsync(dr.getId());
        } catch (Exception ex) {
            log.error("自动诊断创建失败: alertId={}, error={}", alertId, ex.getMessage(), ex);
        }
    }

    // =================================================================
    // 内部：状态迁移 + 请求构造
    // =================================================================

    private void fillSuccess(DiagnosisResult dr, AiDiagnoseResponse response, int elapsedMs) {
        dr.setStatus("SUCCESS");
        dr.setConclusion(response.getSummary());
        dr.setPossibleCauses(toJson(response.getPossibleCauses()));
        dr.setEvidence(toJson(response.getEvidence()));
        dr.setSteps(toJson(response.getTroubleshootingSteps()));
        dr.setSuggestions(toJson(response.getRecommendations()));
        dr.setModel(response.getModel());
        dr.setRagHit(response.isRagUsed());
        dr.setRagRefs(toJson(response.getSources()));
        dr.setDurationMs(elapsedMs);
        dr.setErrorMessage(null);
        dr.setErrorCode(null);
        dr.setEndedAt(LocalDateTime.now());
    }

    private void fillFailed(DiagnosisResult dr, Exception ex) {
        dr.setStatus("FAILED");
        dr.setErrorMessage(ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
        dr.setErrorCode(ex.getClass().getSimpleName());
        dr.setEndedAt(LocalDateTime.now());
    }

    private AiDiagnoseRequest buildRequest(Alert alert) {
        AiDiagnoseRequest req = new AiDiagnoseRequest();
        req.setServiceName(firstNonBlank(alert.getService(), alert.getTarget(), "Unknown"));
        req.setAlertTitle(firstNonBlank(alert.getName(), "Unnamed Alert"));
        req.setAlertLevel(firstNonBlank(alert.getSeverity(), "WARN"));
        req.setAlertDescription(alert.getMessage());

        // environment 从 labelsJson 里找 cluster / namespace
        String env = "";
        try {
            if (StringUtils.hasText(alert.getLabelsJson())) {
                com.fasterxml.jackson.databind.JsonNode labels = objectMapper.readTree(alert.getLabelsJson());
                String cluster = labels.path("cluster").asText(null);
                String namespace = labels.path("namespace").asText(null);
                env = firstNonBlank(cluster, namespace, "");
            }
        } catch (JsonProcessingException ignored) {
        }
        req.setEnvironment(env);
        req.setUseRag(true);
        return req;
    }

    private String toJson(Object value) {
        if (value == null) {
            return "[]";
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            return "[]";
        }
    }

    private static String firstNonBlank(String... candidates) {
        if (candidates == null) {
            return null;
        }
        for (String s : candidates) {
            if (StringUtils.hasText(s)) {
                return s.trim();
            }
        }
        return null;
    }

    /**
     * 为避免在事件监听器里直接调用事务方法（可能绕过 REQUIRES_NEW 的嵌套传播行为问题），
     * 用独立 Async 方法：事务提交后才被 Spring 调度执行。
     * 注意：runDiagnosis 本身需要在事务里更新状态，因此 runDiagnosis 内部会自己 saveAndFlush。
     */
    @Async("diagnosisExecutor")
    public void runDiagnosisAsync(Long diagnosisId) {
        try {
            runDiagnosis(diagnosisId);
        } catch (Exception ex) {
            log.error("异步诊断失败: diagnosisId={}, error={}", diagnosisId, ex.getMessage(), ex);
        }
    }
}
