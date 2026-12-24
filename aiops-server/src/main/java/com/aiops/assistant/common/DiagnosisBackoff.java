package com.aiops.assistant.common;

import java.util.concurrent.ThreadLocalRandom;

/**
 * 诊断重试退避计算工具。
 *
 * <p>规则：第 N 次（attempts=N，N>=1）失败后的等待时间 = baseMs * 2^(N-1)，上限 {@link #MAX_BACKOFF_MS}。
 * 所有异常输入（attempts<=0、极大值）都必须返回非负、不溢出的结果。
 */
public final class DiagnosisBackoff {

    /** 最大退避 1 小时，避免无限增长与 long 溢出。 */
    public static final long MAX_BACKOFF_MS = 3_600_000L;

    /** 位移上限，2^20 ≈ 100 万倍，足够大且不会溢出。 */
    private static final int MAX_SHIFT = 20;

    private DiagnosisBackoff() {
    }

    /**
     * @param baseMs   基础间隔（毫秒），<=0 时按 1ms 处理
     * @param attempts 已执行次数（本次失败时的 attempts）
     * @return 非负且不超过 {@link #MAX_BACKOFF_MS} 的退避毫秒数
     */
    public static long compute(long baseMs, int attempts) {
        long base = baseMs <= 0 ? 1L : baseMs;
        int exponent = Math.max(0, Math.min(attempts - 1, MAX_SHIFT));
        long multiplier = 1L << exponent;
        long raw;
        try {
            raw = Math.multiplyExact(base, multiplier);
        } catch (ArithmeticException overflow) {
            raw = Long.MAX_VALUE;
        }
        return Math.min(raw, MAX_BACKOFF_MS);
    }

    /**
     * 指数退避 + 随机抖动（equal jitter）。
     *
     * <p>抖动区间：在 [0, {@link #compute(long, int)}] 内均匀随机取值；
     * 当上游通过 Retry-After 给出建议等待（retryAfterMs &gt; 0）时，实际等待不得早于该值，
     * 即 {@code wait = max(random(0, exp), retryAfterMs)}；最终仍受 {@link #MAX_BACKOFF_MS} 上限约束。
     *
     * <p>保留 {@link #compute(long, int)} 的纯指数语义不变，以兼容既有 DiagnosisBackoffTest。
     *
     * @param baseMs      基础间隔（毫秒），&lt;=0 时按 1ms 处理
     * @param attempts    已执行次数（本次失败时的 attempts）
     * @param retryAfterMs 上游 Retry-After 解析出的建议等待毫秒数，可为 {@code null}
     * @return 非负、不超过 {@link #MAX_BACKOFF_MS}、且不早于 retryAfterMs 的退避毫秒数
     */
    public static long computeWithJitter(long baseMs, int attempts, Long retryAfterMs) {
        long exponential = compute(baseMs, attempts);
        long jitter = exponential <= 0L ? 0L : ThreadLocalRandom.current().nextLong(exponential + 1L);
        long wait = jitter;
        if (retryAfterMs != null && retryAfterMs > 0L) {
            wait = Math.max(wait, retryAfterMs);
        }
        return Math.min(wait, MAX_BACKOFF_MS);
    }
}
