package com.aiops.assistant.common;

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
}
