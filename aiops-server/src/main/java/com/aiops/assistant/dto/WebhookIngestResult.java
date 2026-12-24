package com.aiops.assistant.dto;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Webhook 批量处理结果 —— 让"哪条告警成功了、哪条被拒绝、为什么"可追踪。
 *
 * <p>设计语义（与 Alertmanager 的重试行为对齐）：
 * <ul>
 *   <li>{@code responded 2xx}：本批已消费。单条永久性错误（如字段超长、非法时间）
 *       记入 {@link #getFailures()}，但整批不再让 Alertmanager 重试，
 *       避免一条坏数据把整批打成无限重试；</li>
 *   <li>{@code responded 503}：本批存在**瞬时**数据库故障（{@link #isRetryable()}），
 *       需要 Alertmanager 重投；重投是幂等的（fingerprint upsert + 唯一约束）。</li>
 * </ul>
 */
public class WebhookIngestResult {

    /** 单条告警的处理失败明细。 */
    public static class Failure {

        private final int index;
        private final String fingerprint;
        private final String error;
        private final boolean retryable;

        public Failure(int index, String fingerprint, String error, boolean retryable) {
            this.index = index;
            this.fingerprint = fingerprint;
            this.error = error;
            this.retryable = retryable;
        }

        public int getIndex() {
            return index;
        }

        public String getFingerprint() {
            return fingerprint;
        }

        public String getError() {
            return error;
        }

        public boolean isRetryable() {
            return retryable;
        }
    }

    private final int total;
    private final List<Failure> failures = new ArrayList<Failure>();

    public WebhookIngestResult(int total) {
        this.total = total;
    }

    public void addFailure(Failure failure) {
        failures.add(failure);
    }

    public int getTotal() {
        return total;
    }

    public int getAccepted() {
        return total - failures.size();
    }

    public int getRejected() {
        return failures.size();
    }

    public List<Failure> getFailures() {
        return Collections.unmodifiableList(failures);
    }

    /** 存在瞬时故障 → 调用方应返回 5xx，让投递方重试。 */
    public boolean isRetryable() {
        for (Failure f : failures) {
            if (f.isRetryable()) {
                return true;
            }
        }
        return false;
    }
}
