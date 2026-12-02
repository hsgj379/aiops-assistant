package com.aiops.assistant.common;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 退避计算边界：不得返回负数、不得溢出。
 */
class DiagnosisBackoffTest {

    @Test
    void nonPositiveAttemptsFallsBackToBase() {
        assertEquals(30000L, DiagnosisBackoff.compute(30000L, 0));
        assertEquals(30000L, DiagnosisBackoff.compute(30000L, -5));
    }

    @Test
    void attemptsGrowExponentially() {
        assertEquals(30000L, DiagnosisBackoff.compute(30000L, 1));
        assertEquals(60000L, DiagnosisBackoff.compute(30000L, 2));
        assertEquals(120000L, DiagnosisBackoff.compute(30000L, 3));
    }

    @Test
    void hugeAttemptsAreCappedNotNegative() {
        long capped = DiagnosisBackoff.compute(30000L, 1000);
        assertEquals(DiagnosisBackoff.MAX_BACKOFF_MS, capped);
        assertTrue(capped > 0);
    }

    @Test
    void overflowIsCappedNotNegative() {
        long result = DiagnosisBackoff.compute(Long.MAX_VALUE / 2, 60);
        assertEquals(DiagnosisBackoff.MAX_BACKOFF_MS, result);
        assertTrue(result > 0);
    }

    @Test
    void nonPositiveBaseDoesNotProduceZeroOrNegative() {
        assertTrue(DiagnosisBackoff.compute(0L, 1) > 0);
        assertTrue(DiagnosisBackoff.compute(-100L, 1) > 0);
    }
}
