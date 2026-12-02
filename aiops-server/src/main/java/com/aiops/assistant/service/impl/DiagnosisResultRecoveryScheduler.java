package com.aiops.assistant.service.impl;

import com.aiops.assistant.common.DiagnosisBackoff;
import com.aiops.assistant.config.DiagnosisProperties;
import com.aiops.assistant.entity.DiagnosisResult;
import com.aiops.assistant.repository.DiagnosisResultRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * AI 诊断恢复调度器（兜底）。
 *
 * <p>职责：
 * <ol>
 *   <li>把长时间停留在 RUNNING 的任务收敛：未达上限 → PENDING（旧 token 失效 + 退避）；已达上限 → FAILED。</li>
 *   <li>枚举到期的 PENDING 任务，提交给统一的执行入口 {@link DiagnosisServiceImpl#executeDiagnosisAsync}。</li>
 * </ol>
 *
 * <p>注意：本调度器<b>不直接领取任务</b>。领取统一在 executeDiagnosis 内通过条件 UPDATE 完成，
 * 保证 Scheduler / 事件唤醒 / 手动诊断共用同一套原子领取与 fencing 逻辑。
 */
@Component
public class DiagnosisResultRecoveryScheduler {

    private static final Logger log = LoggerFactory.getLogger(DiagnosisResultRecoveryScheduler.class);
    private static final String PENDING = "PENDING";
    private static final String RUNNING = "RUNNING";
    private static final String TIMEOUT_RESET_MESSAGE = "RUNNING 超时重置";
    private static final String MAX_ATTEMPTS_MESSAGE = "达到最大执行次数，任务终止";

    private final DiagnosisResultRepository repo;
    private final DiagnosisProperties props;
    private final TransactionTemplate txTemplate;
    private final DiagnosisServiceImpl diagnosisService;

    public DiagnosisResultRecoveryScheduler(DiagnosisResultRepository repo,
                                            DiagnosisProperties props,
                                            TransactionTemplate txTemplate,
                                            DiagnosisServiceImpl diagnosisService) {
        this.repo = repo;
        this.props = props;
        this.txTemplate = txTemplate;
        this.diagnosisService = diagnosisService;
    }

    @Scheduled(fixedDelayString = "${aiops.diagnosis.recovery-scan-ms:3000}")
    public void recover() {
        List<Long> toRun = new ArrayList<>();
        try {
            txTemplate.executeWithoutResult(status -> {
                LocalDateTime now = LocalDateTime.now();

                // 1. RUNNING 超时收敛
                LocalDateTime runDeadline = now.minusNanos(props.getRunTimeoutMs() * 1_000_000L);
                List<DiagnosisResult> stale = repo
                        .findTop10ByStatusAndUpdatedAtBeforeOrderByIdAsc(RUNNING, runDeadline);
                for (DiagnosisResult dr : stale) {
                    int failed = repo.failExhaustedStaleRunning(
                            dr.getId(), runDeadline, MAX_ATTEMPTS_MESSAGE, now);
                    if (failed == 1) {
                        log.warn("诊断任务 RUNNING 超时且达到最大次数，标记 FAILED: id={}, attempts={}",
                                dr.getId(), dr.getAttempts());
                        continue;
                    }
                    long backoffMs = DiagnosisBackoff.compute(
                            props.getRetryBackoffBaseMs(), dr.getAttempts() == null ? 1 : dr.getAttempts());
                    LocalDateTime nextRetryAt = now.plusNanos(backoffMs * 1_000_000L);
                    int reset = repo.resetStaleRunning(
                            dr.getId(), runDeadline, nextRetryAt, TIMEOUT_RESET_MESSAGE);
                    if (reset == 1) {
                        log.warn("诊断任务 RUNNING 超时，重置 PENDING: id={}, attempts={}, nextRetry={}",
                                dr.getId(), dr.getAttempts(), nextRetryAt);
                    }
                }

                // 2. 枚举到期 PENDING（次数耗尽的直接收敛为 FAILED，不提交执行）
                List<DiagnosisResult> pending = repo
                        .findTop10ByStatusAndNextRetryAtReady(PENDING, now, PageRequest.of(0, 10));
                for (DiagnosisResult dr : pending) {
                    int attempts = dr.getAttempts() == null ? 0 : dr.getAttempts();
                    int maxAttempts = dr.getMaxAttempts() == null ? 3 : dr.getMaxAttempts();
                    if (attempts >= maxAttempts) {
                        int failed = repo.failExhaustedPending(dr.getId(), MAX_ATTEMPTS_MESSAGE, now);
                        if (failed == 1) {
                            log.warn("诊断任务达到最大执行次数，标记 FAILED: id={}, attempts={}",
                                    dr.getId(), attempts);
                        }
                        continue;
                    }
                    toRun.add(dr.getId());
                }
            });
        } catch (RuntimeException ex) {
            log.warn("诊断恢复扫描失败: {}", ex.getMessage());
            return;
        }

        // 事务已提交，再提交执行（领取在 executeDiagnosis 内部原子完成）
        for (Long taskId : toRun) {
            diagnosisService.executeDiagnosisAsync(taskId);
        }
    }
}
