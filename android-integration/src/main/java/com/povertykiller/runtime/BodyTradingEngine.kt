package com.povertykiller.runtime

import android.content.Context
/**
 * Deterministic, Gemini-independent Robot strategy engine.
 * It consumes validated OHLC snapshots supplied by the Body; it never fabricates chart data
 * and never dispatches a screen gesture or order.
 */
object BodyTradingEngine {
    fun assess(context: Context, evidence: BodyMarketEvidence): BodyStrategyAssessment {
        if (!evidence.accountMode.equals("DEMO", ignoreCase = true)) return BodyStrategyAssessment("WAIT", "ROBOT_SAFETY_GATE", 0.0, listOf("A visibly verified DEMO account is required; REAL or unobserved account mode is blocked."))
        val modes = BodyTradingModes.snapshot(context)
        if (modes.usesExistingRobotBehaviour) return BodyStrategyEvaluator.assess(evidence)

        val scalp = if (modes.scalpingEnabled) assessScalping(evidence) else null
        val professional = if (modes.professionalEnabled) BodyStrategyEvaluator.assess(evidence) else null
        val decision = when {
            scalp != null && professional != null ->
                if (scalp.decision == professional.decision && scalp.decision != "WAIT") scalp.decision else "WAIT"
            scalp != null -> scalp.decision
            professional != null -> professional.decision
            else -> "WAIT"
        }
        val selected = listOfNotNull(scalp, professional)
        val reasons = selected.flatMap { it.reasons } +
            if (scalp != null && professional != null && decision == "WAIT")
                listOf("Both selected modes must independently agree on the same direction; disagreement or either WAIT blocks entry.")
            else emptyList()
        val chosen = selected.firstOrNull { it.decision == decision } ?: selected.first()
        return chosen.copy(
            decision = decision,
            strategyId = selected.joinToString("+") { it.strategyId },
            reasons = reasons,
            executionAuthorized = selected.all { it.executionAuthorized }
        )
    }

    private fun assessScalping(input: BodyMarketEvidence): BodyStrategyAssessment {
        fun wait(reason: String) = BodyStrategyAssessment("WAIT", "ROBOT_SCALPING_V1", 0.0, listOf(reason))
        val pip = BodyInstrumentRules.pipSize(input.symbol, input.instrumentSpec)
            ?: return wait("Scalping needs a recognized FX pair or verified instrument tick/contract specification.")
        if (input.instrumentSpec != null && !input.instrumentSpec.isValid()) return wait("Instrument contract metadata is invalid.")
        if (!input.currentPrice.isFinite() || input.currentPrice <= 0.0 ||
            !input.spreadPips.isFinite() || input.spreadPips < 0.0 ||
            input.spreadPips > (input.instrumentSpec?.maxSpreadPips ?: 2.5)
        ) return wait("Price or spread evidence is invalid or outside the configured limit.")
        if (input.nowEpochMs <= 0L || !input.dailyEquityChangePercent.isFinite() || input.highImpactNewsBlocked || input.dailyEquityChangePercent <= -3.0 ||
            input.dailyEquityChangePercent >= 4.0 || input.dailyLosses >= 2 ||
            input.dailyEntries >= 3 || input.openPositions > 0 || input.martingaleActive
        ) return wait("A news, daily-risk, position, volume-risk or anti-martingale safety gate blocked scalping.")

        val m1 = input.m1.filter { it.completed }
        val m5 = input.m5.filter { it.completed }
        val m15 = input.m15.filter { it.completed }
        if (m1.size < 20 || m5.size < 75 || m15.size < 250) return wait("Scalping requires warmed-up completed M1, M5 and M15 candle history.")
        if (m1.last().closeTimeEpochMs <= 0L || input.nowEpochMs - m1.last().closeTimeEpochMs !in 0L..120_000L ||
            m5.last().closeTimeEpochMs <= 0L || input.nowEpochMs - m5.last().closeTimeEpochMs !in 0L..480_000L ||
            m15.last().closeTimeEpochMs <= 0L || input.nowEpochMs - m15.last().closeTimeEpochMs !in 0L..1_200_000L) {
            return wait("Scalping candle evidence is stale.")
        }
        if (listOf(m1, m5, m15).any { candles ->
                candles.any { it.closeTimeEpochMs <= 0L } ||
                    candles.zipWithNext().any { (previous, current) -> current.closeTimeEpochMs <= previous.closeTimeEpochMs } ||
                    candles.any {
                !it.open.isFinite() || !it.high.isFinite() || !it.low.isFinite() || !it.close.isFinite() ||
                    it.low <= 0.0 || it.high < maxOf(it.open, it.close, it.low) ||
                    it.low > minOf(it.open, it.close, it.high)
            } }) return wait("Scalping OHLC evidence is invalid.")

        val m5Closes = m5.map { it.close }
        val ema20 = ema(m5Closes, 20)
        val ema50 = ema(m5Closes, 50)
        val m15Fast = ema(m15.map { it.close }, 50)
        val m15Slow = ema(m15.map { it.close }, 200)
        val rsiNow = rsi(m1.map { it.close }, 14)
        val rsiPrevious = rsi(m1.dropLast(1).map { it.close }, 14)
        if (listOf(ema20, ema50, m15Fast, m15Slow, rsiNow, rsiPrevious).any { !it.isFinite() })
            return wait("Scalping indicators could not be calculated from the available candles.")

        val previous = m1[m1.lastIndex - 1]
        val current = m1.last()
        val bullishCandle = current.close > current.open &&
            (current.close >= previous.high || current.low < previous.low && current.close > previous.close)
        val bearishCandle = current.close < current.open &&
            (current.close <= previous.low || current.high > previous.high && current.close < previous.close)
        val buy = ema20 > ema50 && m5.last().close > ema20 && m15Fast >= m15Slow &&
            rsiPrevious <= 50.0 && rsiNow > 50.0 && bullishCandle
        val sell = ema20 < ema50 && m5.last().close < ema20 && m15Fast <= m15Slow &&
            rsiPrevious >= 50.0 && rsiNow < 50.0 && bearishCandle
        if (buy == sell) return wait("M5 trend, M15 context, M1 RSI crossing and completed candle do not agree.")

        val direction = if (buy) "BUY" else "SELL"
        val swing = m1.takeLast(5)
        val stop = if (buy) (input.currentPrice - swing.minOf { it.low }) / pip
            else (swing.maxOf { it.high } - input.currentPrice) / pip
        val minimumStop = input.instrumentSpec?.scalpingMinStopPips ?: 1.0
        val maximumStop = input.instrumentSpec?.scalpingMaxStopPips ?: 18.0
        if (!stop.isFinite() || stop !in minimumStop..maximumStop || stop < input.spreadPips * 1.5)
            return wait("Scalping structural stop is invalid or too small for the current spread.")
        val calculatedRisk = BodyRiskCalculator.riskPercent(input, stop)
            ?: return wait("Account equity, configured MT5 volume or broker tick-value metadata is missing; risk cannot be verified.")
        if (calculatedRisk > 1.0) return wait("Configured MT5 volume would risk more than the 1% equity ceiling.")
        return BodyStrategyAssessment(
            direction, "ROBOT_SCALPING_V1", 0.0,
            listOf("M5 EMA 20/50 direction, M15 EMA context, M1 RSI 14 crossing and completed candle aligned.",
                "Instrument-aware price units and spread/stop checks passed.",
                "Local scalping strategy and its spread, structural-stop and 1% risk checks passed."),
            stopLossPips = stop,
            executionAuthorized = true
        )
    }

    private fun ema(values: List<Double>, period: Int): Double {
        if (values.size < period) return Double.NaN
        val alpha = 2.0 / (period + 1.0)
        var value = values.take(period).average()
        for (next in values.drop(period)) value += alpha * (next - value)
        return value
    }

    private fun rsi(values: List<Double>, period: Int): Double {
        if (values.size <= period) return Double.NaN
        val changes = values.zipWithNext { a, b -> b - a }
        var gains = changes.take(period).sumOf { maxOf(it, 0.0) } / period
        var losses = changes.take(period).sumOf { maxOf(-it, 0.0) } / period
        for (change in changes.drop(period)) {
            gains = (gains * (period - 1) + maxOf(change, 0.0)) / period
            losses = (losses * (period - 1) + maxOf(-change, 0.0)) / period
        }
        return if (losses == 0.0) 100.0 else 100.0 - 100.0 / (1.0 + gains / losses)
    }
}
