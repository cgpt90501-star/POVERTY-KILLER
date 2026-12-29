package com.povertykiller.ai

import org.json.JSONObject
import java.util.Locale

/**
 * POVERTY KILLER's provider-neutral port of the ISAAC-AI Brain orchestration.
 *
 * Only the thinking interface and decision-parsing boundary are carried over.
 * No ISAAC UI, phone actions, Hands/Robot code, Groq client, credentials or
 * provider-specific networking are included here.
 *
 * A future AI provider implements TradingBrainPlanner. This class never
 * executes trades; it returns a proposal for the independent safety gate.
 */
enum class TradingDecision { BUY, SELL, WAIT }

data class TradingBrainRequest(
    val voiceInstruction: String = "",
    val chartJpeg: ByteArray?,
    val chartCapturedAtEpochMs: Long,
    val chartIdentityVerified: Boolean,
    val symbol: String,
    val timeframe: String,
    val positionContext: String = "",
    val demoAccountVerified: Boolean
)

data class TradingBrainResult(
    val decision: TradingDecision,
    val confidence: Double,
    val rationale: String,
    val invalidation: String,
    val entryPrice: Double?,
    val stopLoss: Double?,
    val takeProfit: Double?,
    val suggestedLot: Double?,
    val requestedTimeframes: List<String>,
    val requestedIndicators: List<String>,
    val providerReady: Boolean,
    val requiresRiskGate: Boolean = true
)

/** Provider adapter only. It must not execute broker or Robot actions. */
fun interface TradingBrainPlanner {
    suspend fun plan(request: TradingBrainRequest, systemPrompt: String): String?
}

class PovertyKillerBrain(
    private val planner: TradingBrainPlanner? = null
) {
    val providerConfigured: Boolean
        get() = planner != null

    suspend fun think(request: TradingBrainRequest): TradingBrainResult {
        val frame = request.chartJpeg
        try {
            if (planner == null) return waitResult("AI provider is not connected yet.")
            if (request.voiceInstruction.trim().length > MAX_INSTRUCTION_CHARS) {
                return waitResult("Voice instruction exceeds the safe input limit.")
            }
            if (frame == null || frame.isEmpty()) {
                return waitResult("MT5 chart image is not available.")
            }
            if (request.chartCapturedAtEpochMs <= 0L ||
                System.currentTimeMillis() - request.chartCapturedAtEpochMs !in 0L..MAX_FRAME_AGE_MS
            ) {
                return waitResult("MT5 chart frame is stale or has an invalid timestamp.")
            }
            if (!request.chartIdentityVerified ||
                request.symbol.trim().uppercase(Locale.ROOT).replace("/", "").let { it != "EURUSD" && it != "EURUSDM" } ||
                request.timeframe.trim().uppercase(Locale.ROOT) !in SUPPORTED_TIMEFRAMES
            ) {
                return waitResult("A verified EUR/USD chart on a supported timeframe is required.")
            }
            if (!request.demoAccountVerified) {
                return waitResult("DEMO account verification is required.")
            }

            val raw = try {
                planner.plan(request, SYSTEM_PROMPT)
            } catch (_: Exception) {
                null
            } ?: return waitResult("AI provider did not return a decision.")

            return parseDecision(raw) ?: waitResult("AI response was invalid; no trade decision accepted.")
        } finally {
            // Chart bytes are transient and are never retained by this class.
            frame?.fill(0)
        }
    }

    private fun parseDecision(raw: String): TradingBrainResult? {
        return try {
            val start = raw.indexOf('{')
            val end = raw.lastIndexOf('}')
            if (start < 0 || end <= start) return null
            val json = JSONObject(raw.substring(start, end + 1))
            val decision = TradingDecision.valueOf(json.getString("decision").uppercase(Locale.ROOT))
            val confidence = json.getDouble("confidence")
            if (!confidence.isFinite() || confidence !in 0.0..1.0) return null
            val rationale = json.getString("rationale").take(MAX_TEXT_CHARS)
            val invalidation = json.getString("invalidation").take(MAX_TEXT_CHARS)

            fun optionalPositive(name: String): Double? {
                if (json.isNull(name)) return null
                val value = json.getDouble(name)
                return value.takeIf { it.isFinite() && it > 0.0 }
            }

            val entry = optionalPositive("entry_price")
            val stop = optionalPositive("stop_loss")
            val target = optionalPositive("take_profit")
            val lot = optionalPositive("suggested_lot")

            // A directional answer without protective prices is reduced to WAIT.
            if (decision != TradingDecision.WAIT && (entry == null || stop == null || target == null)) {
                return waitResult("AI trade proposal is missing protective prices.")
            }

            TradingBrainResult(
                decision = decision,
                confidence = confidence,
                rationale = rationale,
                invalidation = invalidation,
                entryPrice = entry,
                stopLoss = stop,
                takeProfit = target,
                suggestedLot = lot,
                requestedTimeframes = parseStringList(json, "requested_timeframes", SUPPORTED_TIMEFRAMES),
                requestedIndicators = parseStringList(json, "requested_indicators", SUPPORTED_INDICATORS),
                providerReady = true
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun parseStringList(json: JSONObject, field: String, allowed: Set<String>): List<String> {
        val array = json.optJSONArray(field) ?: return emptyList()
        return buildList {
            for (index in 0 until array.length()) {
                val value = array.optString(index).uppercase(Locale.ROOT)
                if (value in allowed && value !in this) add(value)
            }
        }
    }

    private fun waitResult(reason: String) = TradingBrainResult(
        decision = TradingDecision.WAIT,
        confidence = 0.0,
        rationale = reason,
        invalidation = reason,
        entryPrice = null,
        stopLoss = null,
        takeProfit = null,
        suggestedLot = null,
        requestedTimeframes = emptyList(),
        requestedIndicators = emptyList(),
        providerReady = planner != null
    )

    companion object {
        private const val MAX_FRAME_AGE_MS = 120_000L
        private const val MAX_INSTRUCTION_CHARS = 2_000
        private const val MAX_TEXT_CHARS = 1_000
        val SUPPORTED_TIMEFRAMES = setOf("M1", "M5", "M15", "M30", "H1", "H4", "D1", "W1", "MN1")
        val SUPPORTED_INDICATORS = setOf("EMA", "SMA", "RSI", "MACD", "ATR", "BOLLINGER_BANDS", "STOCHASTIC", "ICHIMOKU", "VWAP", "SUPPORT_RESISTANCE")

        private val SYSTEM_PROMPT = """
            You are the single trading decision-making brain for POVERTY KILLER.
            Analyse the supplied in-memory MetaTrader 5 EUR/USD chart on its current timeframe. You may request further supported timeframes and indicators to inspect; do not assume M15 is always the best timeframe.
            Also consider the user's voice instruction and supplied position context.
            The chart is the visual market source. Do not invent candles, prices,
            indicators, account facts, news or broker facts that are not visible
            or supplied. If the chart is unclear, incomplete, stale or ambiguous,
            choose WAIT. Do not force a trade.

            Select the timeframes that best fit the market structure and trading opportunity.
            You may request any supported timeframe and indicators such as EMA, SMA, RSI,
            MACD, ATR, Bollinger Bands, Stochastic, Ichimoku, VWAP and support/resistance.
            Request additional chart views when evidence is incomplete; never assume a
            requested view has already been inspected.
            Protect capital. Never use martingale. A proposed lot is advisory only.
            Do not place, modify or close orders. Do not issue Robot commands.
            Every BUY or SELL proposal must include entry_price, stop_loss and
            take_profit. If any required value is uncertain, choose WAIT.

            Return only JSON with these exact fields:
            {
              "decision": "BUY" | "SELL" | "WAIT",
              "confidence": 0.0,
              "rationale": "brief explanation",
              "invalidation": "what invalidates the idea",
              "entry_price": null,
              "stop_loss": null,
              "take_profit": null,
                "suggested_lot": null,
              "requested_timeframes": ["H4", "H1", "M15"],
              "requested_indicators": ["EMA", "RSI", "ATR", "SUPPORT_RESISTANCE"]
            }
            """.trimIndent()
    }
}
