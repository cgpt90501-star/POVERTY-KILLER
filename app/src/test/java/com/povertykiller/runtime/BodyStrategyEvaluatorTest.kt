package com.povertykiller.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BodyStrategyEvaluatorTest {
    @Test
    fun requiresWarmedUpEma200History() {
        val now = System.currentTimeMillis()
        val result = BodyStrategyEvaluator.assess(evidence(now, h1Count = 200))
        assertEquals("WAIT", result.decision)
        assertTrue(result.reasons.last().contains("warmed-up completed candles"))
    }

    @Test
    fun rejectsDuplicateOrOutOfOrderCandleTimes() {
        val now = System.currentTimeMillis()
        val valid = candles(250, 60 * 60 * 1000L, now).toMutableList()
        valid[100] = valid[100].copy(closeTimeEpochMs = valid[99].closeTimeEpochMs)
        val result = BodyStrategyEvaluator.assess(evidence(now, h1 = valid))
        assertEquals("WAIT", result.decision)
        assertTrue(result.reasons.last().contains("invalid OHLC values"))
    }

    @Test
    fun blocksRealAndUnobservedAccountModes() {
        val now = System.currentTimeMillis()
        for (mode in listOf("REAL", "UNOBSERVED", "OWNER_SELECTED", "")) {
            val result = BodyStrategyEvaluator.assess(evidence(now).copy(accountMode = mode))
            assertEquals("WAIT", result.decision)
            assertTrue(result.reasons.last().contains("visibly verified DEMO account"))
            assertTrue(!result.executionAuthorized)
        }
    }

    private fun evidence(
        now: Long,
        h1Count: Int = 250,
        h1: List<BodyCandle> = candles(h1Count, 60 * 60 * 1000L, now)
    ) = BodyMarketEvidence(
        symbol = "EURUSD",
        accountMode = "DEMO",
        nowEpochMs = now,
        currentPrice = 1.1000,
        spreadPips = 1.0,
        h4 = candles(250, 4 * 60 * 60 * 1000L, now),
        h1 = h1,
        m15 = candles(75, 15 * 60 * 1000L, now),
        highImpactNewsBlocked = false,
        dailyEquityChangePercent = 0.0,
        dailyLosses = 0,
        dailyEntries = 0,
        openPositions = 0,
        instrumentSpec = BodyInstrumentSpec(
            pipSize = 0.0001,
            tickSize = 0.00001,
            tickValue = 1.0,
            contractSize = 100_000.0,
            digits = 5
        ),
        accountEquity = 10_000.0,
        configuredVolume = 0.01
    )

    private fun candles(count: Int, intervalMs: Long, now: Long): List<BodyCandle> {
        val lastClose = now - 60_000L
        return (0 until count).map { index ->
            val closeTime = lastClose - (count - 1 - index) * intervalMs
            BodyCandle(
                open = 1.1000,
                high = 1.1010,
                low = 1.0990,
                close = 1.1000,
                closeTimeEpochMs = closeTime,
                completed = true
            )
        }
    }
}
