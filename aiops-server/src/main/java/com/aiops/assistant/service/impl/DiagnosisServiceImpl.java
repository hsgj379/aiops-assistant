package com.aiops.assistant.service.impl;

import com.aiops.assistant.common.AiException;
import com.aiops.assistant.common.DiagnosisBackoff;
import com.aiops.assistant.common.NotFoundException;
import com.aiops.assistant.config.DiagnosisProperties;
import com.aiops.assistant.dto.AiDiagnoseRequest;
import com.aiops.assistant.dto.AiDiagnoseResponse;
import com.aiops.assistant.dto.DiagnosisResultResponse;
import com.aiops.assistant.entity.Alert;
import com.aiops.assistant.entity.DiagnosisResult;
import com.aiops.assistant.event.AlertFiringEvent;
import com.aiops.assistant.repository.AlertRepository;
import com.aiops.assistant.repository.DiagnosisResultRepository;
import com.aiops.assistant.service.AiService;
import com.aiops.assistant.service.AlertService;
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
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executor;

/**
 * AI 诊断实现 —— 可靠任务模型。
 *
 * <p>执行模型：
 * <ol>
 *   <li>所有入口（Scheduler / 事件唤醒 / 手动诊断 / 接口调用）统一走 {@link #executeDiagnosis}。</li>
 *   <li>执行前通过条件 UPDATE 原子领取（PENDING → RUNNING，attempts+1，生成 claim_token）。</li>
 *   <li>AI 调用在事务外进行；结果写回一律带 {@code status='RUNNING' AND claim_token=:token} 条件（fencing）。</li>
 *   <li>token 失效（被超时重置或被其他 Worker 重新领取）时，旧 Worker 的结果被丢弃，不覆盖任何状态。</li>
 * </ol>
 */
@Service
public class DiagnosisServiceImpl implements DiagnosisService {

    private static final Logger log = LoggerFactory.getLogger(DiagnosisServiceImpl.class);

    /** 活跃状态 —— 同一告警最多一个活跃诊断。 */
    public static final List<String> ACTIVE_STATUSES = Collections.unmodifiableList(
            Arrays.asList("PENDING", "RUNNING"));

    /** 仅 PENDING 需要唤醒执行。 */
    private static final List<String> WAKE_STATUSES = Collections.singletonList("PENDING");

    private static final String MAX_ATTEMPTS_MESSAGE = "达到最大执行次数，任务终止";

    private final DiagnosisResultRepository diagnosisResultRepository;
    private final AlertRepository alertRepository;
    private final AiService aiService;
    private final ObjectMapper objectMapper;
    private final DiagnosisProperties props;
    private final TransactionTemplate txTemplate;
    private final Executor diagnosisExecutor;
    private final AlertService alertService;

    public DiagnosisServiceImpl(DiagnosisResultRepository diagnosisResultRepository,
                                AlertRepository alertRepository,
                                AiService aiService,
                                ObjectMapper objectMapper,
                                DiagnosisProperties props,
                                TransactionTemplate txTemplate,
                                Executor diagnosisExecutor,
                                AlertService alertService) {
        this.diagnosisResultRepository = diagnosisResultRepository;
        this.alertRepository = alertRepository;
        this.aiService = aiService;
        this.objectMapper = objectMapper;
        this.props = props;
        this.txTemplate = txTemplate;
        this.diagnosisExecutor = diagnosisExecutor;
        this.alertService = alertService;
    }

    // =================================================================
    // 公共 API —— 保留接口签名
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
        diagnosisResultRepository.insertPendingIfAbsent(alertId, null, "AUTO", props.getMaxAttempts());
        DiagnosisResult dr = diagnosisResultRepository.findFirstByAlertIdOrderByCreatedAtDesc(alertId)
                .orElseThrow(() -> new NotFoundException("诊断任务创建失败: alertId=" + alertId));
        return DiagnosisResultResponse.from(dr);
    }

    /**
     * 手动重新诊断。
     *
     * <p>通过 {@code INSERT ... ON DUPLICATE KEY UPDATE id=id} + 唯一约束原子创建：
     * 该告警没有活跃任务时插入 PENDING，已有 PENDING/RUNNING 时保持原任务不变，
     * 随后统一查询并返回当前活跃任务。
     *
     * <p>返回值语义：MySQL Connector/J 默认 {@code useAffectedRows=false}（CLIENT_FOUND_ROWS），
     * “重复无变更”也可能返回 1，因此不依赖影响行数区分新建 / 复用。
     * 真实数据库异常（NOT NULL、字段越界等）会直接抛出，由全局异常处理器返回错误。
     */
    @Override
    @Transactional
    public DiagnosisResultResponse manualDiagnose(Long alertId, Long userId) {
        // 归属校验必须在 Service 层完成：不能依赖 Controller 传参，也不能相信前端自报的 userId。
        // 系统告警（creator_id = NULL）对所有登录用户可诊断；私有告警只有创建者可诊断。
        alertService.assertAccessible(alertId, userId);

        Alert alert = alertRepository.findById(alertId)
                .orElseThrow(() -> new NotFoundException("告警不存在"));

        diagnosisResultRepository.insertPendingIfAbsent(
                alert.getId(), userId, "MANUAL", props.getMaxAttempts());

        DiagnosisResult dr = diagnosisResultRepository
                .findFirstByAlertIdAndStatusInOrderByCreatedAtDesc(alert.getId(), ACTIVE_STATUSES)
                .orElseThrow(() -> new NotFoundException("诊断任务创建失败: alertId=" + alertId));

        log.info("手动诊断任务已就绪（新建或复用已有活跃任务）: alertId={}, diagnosisId={}, status={}",
                alertId, dr.getId(), dr.getStatus());
        wakeAfterCommit(dr.getId());
        return DiagnosisResultResponse.from(dr);
    }

    /**
     * 接口方法：执行诊断。与其他入口共用同一领取机制。
     */
    @Override
    public void runDiagnosis(Long diagnosisId) {
        executeDiagnosis(diagnosisId);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<DiagnosisResultResponse> history(Long creatorId, String status, Pageable pageable) {
        Page<DiagnosisResult> page;
        Pageable safe = pageable == null ? Pageable.ofSize(20).first() : pageable;
        // 可见性与告警/事件一致：creator_id IS NULL（Webhook 自动诊断）对登录用户可见，他人私有记录不可见
        if (StringUtils.hasText(status)) {
            page = diagnosisResultRepository.findVisibleByCreatorIdAndStatusOrderByCreatedAtDesc(
                    creatorId, status, safe);
        } else {
            page = diagnosisResultRepository.findVisibleByCreatorIdOrderByCreatedAtDesc(creatorId, safe);
        }
        return page.map(DiagnosisResultResponse::from);
    }

    // =================================================================
    // 统一执行入口
    // =================================================================

    /** 异步提交入口 —— Scheduler / 手动诊断 / 事件唤醒统一使用。 */
    public void executeDiagnosisAsync(Long diagnosisId) {
        diagnosisExecutor.execute(() -> {
            try {
                executeDiagnosis(diagnosisId);
            } catch (Exception ex) {
                log.error("executeDiagnosis 外层异常: id={}, err={}", diagnosisId, ex.getMessage(), ex);
            }
        });
    }

    /**
     * 统一执行入口：只有成功领取（拿到本次 claim_token）的 Worker 才会调用 AI。
     * 遇到 RUNNING 不再直接执行；未领取到任务直接退出。
     */
    public void executeDiagnosis(Long diagnosisId) {
        String token = UUID.randomUUID().toString();
        Boolean claimed;
        try {
            claimed = txTemplate.execute(status -> {
                LocalDateTime now = LocalDateTime.now();
                int rows = diagnosisResultRepository.claimPending(diagnosisId, token, now);
                if (rows == 1) {
                    return Boolean.TRUE;
                }
                // 领取失败：可能存在次数已耗尽的 PENDING，需要收敛为 FAILED
                int failed = diagnosisResultRepository.failExhaustedPending(
                        diagnosisId, MAX_ATTEMPTS_MESSAGE, now);
                if (failed == 1) {
                    log.warn("诊断任务达到最大执行次数，标记 FAILED: id={}", diagnosisId);
                }
                return Boolean.FALSE;
            });
        } catch (Exception ex) {
            log.error("executeDiagnosis 领取阶段异常: id={}", diagnosisId, ex);
            return;
        }

        if (!Boolean.TRUE.equals(claimed)) {
            log.info("未获得诊断任务执行权，跳过: id={}", diagnosisId);
            return;
        }

        DiagnosisResult snapshot = diagnosisResultRepository.findById(diagnosisId).orElse(null);
        if (snapshot == null) {
            log.warn("领取后任务记录不存在: id={}", diagnosisId);
            return;
        }
        Long alertId = snapshot.getAlertId();
        Alert alert = alertRepository.findById(alertId).orElse(null);
        if (alert == null) {
            finishWithFailure(diagnosisId, token, snapshot.getAttempts(),
                    new NotFoundException("告警不存在: " + alertId), false);
            return;
        }

        AiDiagnoseRequest request = buildRequest(alert);
        Long knowledgeSubject = resolveKnowledgeSubject(snapshot, alert);
        long start = System.currentTimeMillis();
        try {
            AiDiagnoseResponse response = aiService.diagnose(request, knowledgeSubject);
            long elapsed = System.currentTimeMillis() - start;
            finishWithSuccess(diagnosisId, token, response, (int) elapsed);
        } catch (Exception ex) {
            long elapsed = System.currentTimeMillis() - start;
            boolean retryable = isRetryableException(ex);
            finishWithFailure(diagnosisId, token, snapshot.getAttempts(), ex, retryable);
            log.warn("AI 诊断失败: id={}, alert={}, retryable={}, err={}, ms={}",
                    diagnosisId, alertId, retryable, ex.getMessage(), elapsed, ex);
        }
    }

    // =================================================================
    // 结果写回（fencing）
    // =================================================================

    private void finishWithSuccess(Long id, String token, AiDiagnoseResponse response, int elapsedMs) {
        int rows = txTemplate.execute(status -> diagnosisResultRepository.completeSuccess(
                id, token,
                response.getSummary(),
                toJson(response.getPossibleCauses()),
                toJson(response.getEvidence()),
                toJson(response.getTroubleshootingSteps()),
                toJson(response.getRecommendations()),
                response.getModel(),
                response.isRagUsed(),
                toJson(response.getSources()),
                response.getPromptTokens(),
                response.getCompletionTokens(),
                elapsedMs,
                LocalDateTime.now()));

        if (rows == 1) {
            log.info("AI 诊断成功: id={}, model={}, ms={}, promptTokens={}, completionTokens={}, rag={}",
                    id, response.getModel(), elapsedMs, response.getPromptTokens(),
                    response.getCompletionTokens(), response.isRagUsed());
        } else {
            log.warn("诊断结果被丢弃：claim_token 已失效或任务已被接管（不覆盖新结果）: id={}", id);
        }
    }

    private void finishWithFailure(Long id, String token, Integer attempts, Exception ex, boolean retryable) {
        int attemptValue = attempts == null ? 1 : Math.max(1, attempts);
        String message = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
        String errorCode = ex.getClass().getSimpleName();
        // 429 携带的 Retry-After：可重试路径下作为退避下限，不得早于上游建议时间
        Long retryAfterMs = ex instanceof AiException ? ((AiException) ex).getRetryAfterMs() : null;

        Integer updated = txTemplate.execute(status -> {
            LocalDateTime now = LocalDateTime.now();
            if (retryable) {
                long backoffMs = DiagnosisBackoff.computeWithJitter(
                        props.getRetryBackoffBaseMs(), attemptValue, retryAfterMs);
                LocalDateTime nextRetryAt = now.plusNanos(backoffMs * 1_000_000L);
                int retryRows = diagnosisResultRepository.completeFailureRetry(
                        id, token, nextRetryAt, message, errorCode, now);
                if (retryRows == 1) {
                    return 1;
                }
                // token 有效但次数已耗尽 → 收敛为终态失败
                return diagnosisResultRepository.completeFailureFinal(id, token, message, errorCode, now);
            }
            return diagnosisResultRepository.completeFailureFinal(id, token, message, errorCode, now);
        });

        if (updated == null || updated == 0) {
            log.warn("诊断失败结果被丢弃：claim_token 已失效或任务已被接管（不覆盖新状态）: id={}", id);
        }
    }

    /**
     * 判断失败是否值得重试。
     *
     * <p>按<b>异常类型 + 错误码 + 状态码</b>分流，<b>不对异常文案做任何关键字匹配</b>：
     * <ul>
     *   <li>{@link AiException} 且错误码为「鉴权失败 / 未配置 / 上游格式不可解析」→ 不重试
     *       （重试只会重复失败，还会白烧 token）。</li>
     *   <li>{@link AiException} 其余情况：429（限流）与 5xx（超时 / 网关 / 服务端错误）可重试。</li>
     *   <li>其它 {@link IOException}（网络层）可重试。</li>
     *   <li>未预期的异常一律不重试。</li>
     * </ul>
     *
     * <p>历史问题：早期实现用 {@code msg.contains("timeout"|"429"|"503")} 匹配英文关键字，
     * 但 {@link AiException} 的文案是中文、状态码只存在于字段中，导致所有真实 AI 故障
     * 都被判为不可重试，任务一次即 FAILED。改为读错误码与状态码，避免同类回归。
     */
    private static boolean isRetryableException(Exception ex) {
        if (ex instanceof AiException) {
            String code = ((AiException) ex).getCode();
            if (AiException.CODE_AUTH_FAILED.equals(code)
                    || AiException.CODE_NOT_CONFIGURED.equals(code)
                    || AiException.CODE_INVALID_RESPONSE.equals(code)) {
                return false;
            }
            int status = ((AiException) ex).getStatus();
            return status == 429 || status >= 500;
        }
        return ex instanceof IOException;
    }

    // =================================================================
    // 事件监听 —— 任务已在 Alert 事务内落库，这里仅做唤醒
    // =================================================================

    /**
     * 事务提交后唤醒 Worker。任务创建已由 AlertServiceImpl 在同一业务事务内完成，
     * 本监听器不创建任务；即使事件丢失，DB 中的 PENDING 任务也会被 Scheduler 扫描恢复。
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Async("diagnosisExecutor")
    public void onAlertFiring(AlertFiringEvent event) {
        try {
            diagnosisResultRepository
                    .findFirstByAlertIdAndStatusInOrderByCreatedAtDesc(event.getAlertId(), WAKE_STATUSES)
                    .ifPresent(dr -> executeDiagnosisAsync(dr.getId()));
        } catch (Exception ex) {
            log.warn("告警唤醒诊断失败（将由 Scheduler 兜底）: alertId={}, err={}",
                    event.getAlertId(), ex.getMessage());
        }
    }

    // =================================================================
    // 内部工具
    // =================================================================

    /** 事务提交后再唤醒执行；当前无事务则立即提交。 */
    private void wakeAfterCommit(Long diagnosisId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    executeDiagnosisAsync(diagnosisId);
                }
            });
        } else {
            executeDiagnosisAsync(diagnosisId);
        }
    }

    /**
     * 解析本次诊断检索知识库的主体（用于 RAG 授权范围）。
     *
     * <ul>
     *   <li>MANUAL：用触发手动诊断的用户（诊断记录 creatorId）。</li>
     *   <li>AUTO：优先用告警归属 creatorId；告警也无归属时，用可配置默认主体
     *       （{@code aiops.diagnosis.knowledge-subject-user-id}）；两者都为空则返回 null，
     *       自动诊断只检索公共库。</li>
     * </ul>
     * 主体仅用于检索范围判定，不改变告警 / 诊断记录的归属字段。
     */
    private Long resolveKnowledgeSubject(DiagnosisResult snapshot, Alert alert) {
        if ("MANUAL".equals(snapshot.getSource())) {
            return snapshot.getCreatorId();
        }
        if (alert.getCreatorId() != null) {
            return alert.getCreatorId();
        }
        return props.getKnowledgeSubjectUserId();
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
}
