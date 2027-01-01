package com.povertykiller.runtime

import java.time.Instant
import java.time.ZoneId

data class BodyCandle(
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val closeTimeEpochMs: Long,
    val completed: Boolean = true
)

data class BodyInstrumentSpec(
    val pipSize: Double,
    val tickSize: Double,
    val tickValue: Double,
    val contractSize: Double,
    val digits: Int,
    val maxSpreadPips: Double = 2.5,
    val minStopPips: Double = 12.0,
    val maxStopPips: Double = 18.0,
    val scalpingMinStopPips: Double = 1.0,
    val scalpingMaxStopPips: Double = 18.0
) {
    fun isValid(): Boolean = pipSize.isFinite() && pipSize > 0.0 &&
        tickSize.isFinite() && tickSize > 0.0 &&
        tickValue.isFinite() && tickValue > 0.0 &&
        contractSize.isFinite() && contractSize > 0.0 &&
        digits in 0..10 && maxSpreadPips.isFinite() && maxSpreadPips > 0.0 &&
        minStopPips.isFinite() && minStopPips > 0.0 &&
        maxStopPips.isFinite() && maxStopPips >= minStopPips &&
        scalpingMinStopPips.isFinite() && scalpingMinStopPips > 0.0 &&
        scalpingMaxStopPips.isFinite() && scalpingMaxStopPips >= scalpingMinStopPips
}

data class BodyMarketEvidence(
    val symbol: String,
    val accountMode: String,
    val nowEpochMs: Long,
    val currentPrice: Double,
    val spreadPips: Double,
    val h4: List<BodyCandle>,
    val h1: List<BodyCandle>,
    val m15: List<BodyCandle>,
    val highImpactNewsBlocked: Boolean,
    val dailyEquityChangePercent: Double,
    val dailyLosses: Int,
    val dailyEntries: Int,
    val openPositions: Int,
    val plannedRiskPercent: Double = Double.NaN,
    val martingaleActive: Boolean = false,
    val m1: List<BodyCandle> = emptyList(),
    val m5: List<BodyCandle> = emptyList(),
    val instrumentSpec: BodyInstrumentSpec? = null,
    val accountEquity: Double = Double.NaN,
    val configuredVolume: Double = Double.NaN
)

data class BodyStrategyAssessment(
    val decision: String,
    val strategyId: String,
    val confidence: Double,
    val reasons: List<String>,
    val stopLossPips: Double = 0.0,
    val firstTargetR: Double = 2.0,
    val finalTargetR: Double = 4.0,
    val firstScaleOutFraction: Double = 0.50,
    val executionAuthorized: Boolean = false
)

/**
 * Local, deterministic evaluation of the owner's multi-instrument strategy rules.
 * This consumes verified, completed OHLC evidence only. It never places orders.
 */
object BodyStrategyEvaluator {
    private const val MAX_SPREAD_PIPS = 2.5
    private const val MAX_M15_AGE_MS = 20 * 60 * 1000L
    private const val MAX_H1_AGE_MS = 75 * 60 * 1000L
    private const val MAX_H4_AGE_MS = 5 * 60 * 60 * 1000L
    // Seed EMA with its period SMA, then require 50 additional smoothing steps.
    private const val MIN_EMA_50_BARS = 75
    private const val MIN_EMA_200_BARS = 250

    fun assess(input: BodyMarketEvidence): BodyStrategyAssessment {
        val reasons = mutableListOf<String>()
        fun wait(reason: String) = BodyStrategyAssessment("WAIT", "OWNER_MULTI_ASSET_V1", 0.0, reasons + reason)

        if (!input.accountMode.equals("DEMO", ignoreCase = true)) return wait("A visibly verified DEMO account is required; REAL or unobserved account mode is blocked.")
        val pipSize = BodyInstrumentRules.pipSize(input.symbol, input.instrumentSpec)
            ?: return wait("Instrument price specification is missing or unsupported; no pip or risk values will be guessed.")
        if (input.instrumentSpec != null && !input.instrumentSpec.isValid()) return wait("Instrument tick/contract specification is invalid.")
        if (input.nowEpochMs <= 0L || !input.currentPrice.isFinite() || input.currentPrice <= 0.0) return wait("Current price or clock evidence is invalid.")
        if (!input.spreadPips.isFinite() || input.spreadPips < 0.0 || input.spreadPips > (input.instrumentSpec?.maxSpreadPips ?: MAX_SPREAD_PIPS)) return wait("Spread is invalid or too high.")
        if (input.highImpactNewsBlocked) return wait("High-impact news blackout is active.")
        if (!input.dailyEquityChangePercent.isFinite()) return wait("Daily equity evidence is invalid.")
        if (input.dailyEquityChangePercent <= -3.0) return wait("Daily loss protection reached.")
        if (input.dailyEquityChangePercent >= 4.0) return wait("Daily profit protection reached.")
        if (input.dailyLosses >= 2) return wait("Daily losing-trade limit reached.")
        if (input.dailyEntries >= 3) return wait("Daily entry limit reached.")
        if (input.openPositions >= 1) return wait("One-position limit is already in use.")
        if (input.martingaleActive) return wait("Martingale and loss-recovery size increases are prohibited.")

        val h4 = completed(input.h4)
        val h1 = completed(input.h1)
        val m15 = completed(input.m15)
        if (h4.size < MIN_EMA_200_BARS || h1.size < MIN_EMA_200_BARS || m15.size < MIN_EMA_50_BARS) return wait("Insufficient warmed-up completed candles for EMA 50/200 and RSI/ATR 14.")
        if (!fresh(h4.last(), input.nowEpochMs, MAX_H4_AGE_MS) ||
            !fresh(h1.last(), input.nowEpochMs, MAX_H1_AGE_MS) ||
            !fresh(m15.last(), input.nowEpochMs, MAX_M15_AGE_MS)
        ) return wait("One or more timeframe candle sets are stale.")
        if (!validCandles(h4) || !validCandles(h1) || !validCandles(m15)) return wait("Candle data contains invalid OHLC values.")

        val h1Fast = ema(h1.map { it.close }, 50)
        val h1Slow = ema(h1.map { it.close }, 200)
        val h4Fast = ema(h4.map { it.close }, 50)
        val h4Slow = ema(h4.map { it.close }, 200)
        val m15Fast = ema(m15.map { it.close }, 50)
        val rsi = rsi(m15.map { it.close }, 14)
        val atrPips = atr(m15, 14) / pipSize
        if (listOf(h1Fast, h1Slow, h4Fast, h4Slow, m15Fast, rsi, atrPips).any { !it.isFinite() }) {
            return wait("Indicator calculation did not produce valid values.")
        }

        val local = Instant.ofEpochMilli(input.nowEpochMs).atZone(ZoneId.of("Africa/Kampala"))
        val minuteOfDay = local.hour * 60 + local.minute
        val london = minuteOfDay in (10 * 60)..(13 * 60)
        val newYork = minuteOfDay in (15 * 60 + 30)..(19 * 60)
        if (!london && !newYork) return wait("Outside the configured London and New York EAT sessions.")

        val h1Prior = h1.dropLast(1).takeLast(5)
        if (h1Prior.size < 5) return wait("Five completed H1 structure candles are required.")
        val resistance = h1Prior.maxOf { it.high }
        val support = h1Prior.minOf { it.low }
        val h1Last = h1.last()
        val m15Last = m15.last()
        val m15Previous = m15[m15.lastIndex - 1]

        val bullishTrend = h1Fast > h1Slow && h1Last.close > h1Fast && h4Fast >= h4Slow
        val bearishTrend = h1Fast < h1Slow && h1Last.close < h1Fast && h4Fast <= h4Slow
        val bullishBreak = h1Last.close > resistance
        val bearishBreak = h1Last.close < support
        val bullishCandle = bullishEngulfing(m15Previous, m15Last) || bullishPin(m15Last, pipSize)
        val bearishCandle = bearishEngulfing(m15Previous, m15Last) || bearishPin(m15Last, pipSize)
        val rsiBuy = rsi in 40.0..70.0
        val rsiSell = rsi in 30.0..60.0

        val retestTolerance = maxOf(2.0, 0.15 * atrPips) * pipSize
        val bullishRetest = m15Last.low <= resistance + retestTolerance && m15Last.close > resistance
        val bearishRetest = m15Last.high >= support - retestTolerance && m15Last.close < support
        val direction = when {
            bullishTrend && bullishBreak && bullishRetest && bullishCandle && rsiBuy && m15Last.close > m15Fast -> "BUY"
            bearishTrend && bearishBreak && bearishRetest && bearishCandle && rsiSell && m15Last.close < m15Fast -> "SELL"
            else -> return wait("Trend, five-candle structure break, M15 retest, candle confirmation and RSI evidence do not align.")
        }

        val swing = m15.takeLast(5)
        val stopPips = if (direction == "BUY") (input.currentPrice - swing.minOf { it.low }) / pipSize
            else (swing.maxOf { it.high } - input.currentPrice) / pipSize
        if (!stopPips.isFinite() || stopPips !in (input.instrumentSpec?.minStopPips ?: 12.0)..(input.instrumentSpec?.maxStopPips ?: 18.0)) return wait("Structural stop does not fit the configured instrument stop range.")
        val calculatedRisk = BodyRiskCalculator.riskPercent(input, stopPips)
            ?: return wait("Account equity, configured MT5 volume or broker tick-value metadata is missing; risk cannot be verified.")
        if (calculatedRisk > 1.0) return wait("Configured MT5 volume would risk more than the 1% equity ceiling.")
        val maxEmaDistance = maxOf(12.0, minOf(60.0, 1.5 * atrPips))
        if (kotlin.math.abs(input.currentPrice - m15Fast) / pipSize > maxEmaDistance) return wait("Entry is too far from EMA 50; chasing is blocked.")
        val recentStructure = h1.dropLast(1).takeLast(20)
        val nextStructureDistance = if (direction == "BUY") {
            recentStructure.map { it.high }.filter { it > input.currentPrice }.minOrNull()?.let { (it - input.currentPrice) / pipSize }
        } else {
            recentStructure.map { it.low }.filter { it < input.currentPrice }.maxOrNull()?.let { (input.currentPrice - it) / pipSize }
        }
        if (nextStructureDistance != null && nextStructureDistance < stopPips * 2.0) return wait("Less than 2R room remains before nearby H1 structure.")
        val minimumBreak = maxOf(2.0, 1.5 * input.spreadPips, 0.15 * atrPips)
        val breakoutPips = if (direction == "BUY") (h1Last.close - resistance) / pipSize else (support - h1Last.close) / pipSize
        if (breakoutPips < minimumBreak) return wait("Structure break is too small relative to spread and ATR.")
        reasons += "H1/H4 trend alignment confirmed."
        reasons += "Five-candle H1 structure break confirmed."
        reasons += "M15 candle and RSI confirmation aligned."
        reasons += "Session, spread, daily limits, structural stop and calculated 1% volume risk passed."
        reasons += "Signal strength is rule-based and not statistically calibrated; confidence is not claimed."
        return BodyStrategyAssessment(direction, "OWNER_MULTI_ASSET_V1", 0.0, reasons, stopPips, executionAuthorized = true)
    }

    private fun completed(candles: List<BodyCandle>) = candles.filter { it.completed }
    private fun fresh(candle: BodyCandle, now: Long, maxAge: Long) =
        candle.closeTimeEpochMs in (now - maxAge)..(now + 5_000L)
    private fun validCandles(candles: List<BodyCandle>): Boolean {
        if (candles.isEmpty()) return false
        if (candles.any { it.closeTimeEpochMs <= 0L }) return false
        if (candles.zipWithNext().any { (previous, current) ->
                current.closeTimeEpochMs <= previous.closeTimeEpochMs
            }) return false
        return candles.all {
            listOf(it.open, it.high, it.low, it.close).all { value -> value.isFinite() && value > 0.0 } &&
                it.high >= maxOf(it.open, it.close, it.low) && it.low <= minOf(it.open, it.close, it.high)
        }
    }
    private fun ema(values: List<Double>, period: Int): Double {
        if (values.size < period) return Double.NaN
        val alpha = 2.0 / (period + 1.0)
        var result = values.take(period).average()
        for (value in values.drop(period)) result += alpha * (value - result)
        return result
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
    private fun atr(candles: List<BodyCandle>, period: Int): Double {
        if (candles.size <= period) return Double.NaN
        val ranges = candles.zipWithNext { previous, current ->
            maxOf(current.high - current.low, kotlin.math.abs(current.high - previous.close),
                kotlin.math.abs(current.low - previous.close))
        }
        return ranges.takeLast(period).average()
    }
    private fun bullishEngulfing(previous: BodyCandle, current: BodyCandle) =
        previous.close < previous.open && current.close > current.open &&
            current.open <= previous.close && current.close >= previous.open
    private fun bearishEngulfing(previous: BodyCandle, current: BodyCandle) =
        previous.close > previous.open && current.close < current.open &&
            current.open >= previous.close && current.close <= previous.open
    private fun bullishPin(candle: BodyCandle, pipSize: Double): Boolean {
        val body = kotlin.math.abs(candle.close - candle.open)
        val lower = minOf(candle.open, candle.close) - candle.low
        val upper = candle.high - maxOf(candle.open, candle.close)
        return lower >= maxOf(body * 2.0, pipSize * 2.0) && upper <= maxOf(body, pipSize * 2.0) && candle.close > candle.open
    }
    private fun bearishPin(candle: BodyCandle, pipSize: Double): Boolean {
        val body = kotlin.math.abs(candle.close - candle.open)
        val upper = candle.high - maxOf(candle.open, candle.close)
        val lower = minOf(candle.open, candle.close) - candle.low
        return upper >= maxOf(body * 2.0, pipSize * 2.0) && lower <= maxOf(body, pipSize * 2.0) && candle.close < candle.open
    }
}
