package com.povertykiller.runtime

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class BodyStrategyTemplate(
    val id: String,
    val family: String,
    val description: String,
    val requiredEvidence: List<String>
)

/** Research catalog. Templates are disabled and unvalidated until measured. */
object BodyStrategyCatalog {
    private const val PREFS = "pk_system_b_body_memory"
    private const val KEY_VERSION = "body_strategy_catalog_version"
    private const val KEY_CATALOG = "body_strategy_catalog_json"
    private const val VERSION = 1

    val templates = listOf(
        BodyStrategyTemplate("TREND_FOLLOWING", "Trend", "Trade only with confirmed higher-timeframe direction.", listOf("H1/H4 trend", "EMA alignment", "completed candles")),
        BodyStrategyTemplate("BREAKOUT_RETEST", "Breakout", "Require a confirmed structure break and retest.", listOf("support/resistance", "breakout close", "retest candle")),
        BodyStrategyTemplate("PULLBACK_CONTINUATION", "Trend", "Evaluate pullbacks inside a confirmed trend.", listOf("trend state", "pullback zone", "confirmation candle")),
        BodyStrategyTemplate("SUPPORT_RESISTANCE_REVERSAL", "Reversal", "Evaluate rejection at tested structure.", listOf("structure touches", "rejection", "risk distance")),
        BodyStrategyTemplate("RANGE_MEAN_REVERSION", "Range", "Evaluate reversals inside a confirmed range.", listOf("range boundaries", "low trend strength", "reversal evidence")),
        BodyStrategyTemplate("MOMENTUM_CONTINUATION", "Momentum", "Evaluate continuation after strong directional movement.", listOf("momentum measure", "spread", "late-entry filter")),
        BodyStrategyTemplate("VOLATILITY_EXPANSION", "Volatility", "Evaluate expansion after volatility contraction.", listOf("ATR history", "range expansion", "close confirmation")),
        BodyStrategyTemplate("SESSION_BREAKOUT", "Session", "Evaluate session range breaks with time and spread filters.", listOf("session window", "range high/low", "spread")),
        BodyStrategyTemplate("CANDLE_PATTERN_CONFIRMATION", "Price action", "Use engulfing and pin bars only at meaningful structure.", listOf("completed candle OHLC", "structure location", "directional context")),
        BodyStrategyTemplate("MULTI_TIMEFRAME_ALIGNMENT", "Trend", "Require compatible higher and entry timeframe evidence.", listOf("H4 context", "H1 structure", "M15 trigger")),
        BodyStrategyTemplate("LIQUIDITY_SWEEP_REVERSAL", "Liquidity", "Evaluate a swing sweep followed by a close back inside.", listOf("prior swing", "sweep wick", "close back inside")),
        BodyStrategyTemplate("FAILED_BREAKOUT", "Breakout", "Evaluate failed breaks that return into the prior range.", listOf("range boundary", "failed close", "reversal confirmation")),
        BodyStrategyTemplate("TREND_EXHAUSTION", "Reversal", "Identify possible exhaustion; never use an oscillator alone.", listOf("trend context", "momentum divergence", "structure shift")),
        BodyStrategyTemplate("VOLATILITY_CONTRACTION", "Volatility", "Track compression and wait for a confirmed release.", listOf("volatility history", "compression range", "breakout close")),
        BodyStrategyTemplate("NEWS_AND_EVENT_FILTER", "Risk filter", "Block entries around configured high-impact events.", listOf("trusted event schedule", "event time", "spread")),
        BodyStrategyTemplate("TRENDLINE_BREAKOUT", "Structure", "Evaluate confirmed breaks of validated trendlines.", listOf("multiple swing points", "close beyond line", "retest")),
        BodyStrategyTemplate("CHANNEL_BREAKOUT", "Structure", "Evaluate confirmed price-channel breaks.", listOf("channel boundaries", "completed close", "spread")),
        BodyStrategyTemplate("MOVING_AVERAGE_PULLBACK", "Trend", "Evaluate pullbacks toward a moving average in a confirmed trend.", listOf("EMA/SMA state", "pullback", "rejection candle")),
        BodyStrategyTemplate("MACD_CROSSOVER", "Momentum", "Use MACD crossover only with price-structure confirmation.", listOf("MACD line", "signal line", "structure context")),
        BodyStrategyTemplate("BOLLINGER_SQUEEZE", "Volatility", "Evaluate a volatility squeeze and confirmed release.", listOf("band width history", "breakout close", "volume or momentum")),
        BodyStrategyTemplate("ICHIMOKU_TREND", "Trend", "Evaluate cloud direction and conversion/base-line alignment.", listOf("cloud state", "tenkan/kijun", "timeframe confirmation")),
        BodyStrategyTemplate("ADX_TREND_STRENGTH", "Trend", "Use ADX to classify trend strength, not direction alone.", listOf("ADX value", "DI direction", "price structure")),
        BodyStrategyTemplate("FIBONACCI_RETRACEMENT", "Structure", "Evaluate retracements at measured swing levels.", listOf("confirmed swing high/low", "retracement zone", "reversal trigger")),
        BodyStrategyTemplate("PIVOT_POINT_REACTION", "Structure", "Evaluate reactions at calculated daily or weekly pivots.", listOf("prior period OHLC", "pivot levels", "rejection evidence")),
        BodyStrategyTemplate("VWAP_MEAN_REVERSION", "Range", "Evaluate VWAP deviations only when market regime is ranging.", listOf("session VWAP", "deviation", "range regime")),
        BodyStrategyTemplate("STOCHASTIC_REVERSAL", "Momentum", "Use stochastic extremes with structure and reversal evidence.", listOf("stochastic K/D", "structure zone", "candle confirmation")),
        BodyStrategyTemplate("RSI_DIVERGENCE", "Momentum", "Evaluate RSI divergence with a confirmed swing structure shift.", listOf("RSI series", "swing points", "structure break")),
        BodyStrategyTemplate("MACD_DIVERGENCE", "Momentum", "Evaluate MACD divergence with price confirmation.", listOf("MACD series", "price swings", "confirmation close")),
        BodyStrategyTemplate("VOLUME_PROFILE_REJECTION", "Volume", "Evaluate rejection at a trusted volume-profile level.", listOf("volume profile", "level provenance", "rejection candle")),
        BodyStrategyTemplate("ORDER_BLOCK_RETEST", "Liquidity", "Evaluate a retest of a clearly defined order-block zone.", listOf("impulse leg", "base zone", "retest and invalidation"))

    )

    fun ensureSeeded(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getInt(KEY_VERSION, 0) >= VERSION) return
        val array = JSONArray()
        templates.forEach { item ->
            array.put(JSONObject()
                .put("id", item.id)
                .put("family", item.family)
                .put("description", item.description)
                .put("requiredEvidence", JSONArray(item.requiredEvidence))
                .put("enabled", false)
                .put("validation", "NOT_VALIDATED")
                .put("version", VERSION))
        }
        check(prefs.edit().putString(KEY_CATALOG, array.toString()).putInt(KEY_VERSION, VERSION).commit())
        BodyMemoryStore.add(context, "STRATEGY_CATALOG",
            "Seeded " + templates.size + " disabled, unvalidated strategy research templates. Owner strategy remains separate.",
            "SYSTEM_B", "SAVED")
    }

    fun snapshot(context: Context): JSONArray {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return try { JSONArray(prefs.getString(KEY_CATALOG, "[]")) } catch (_: Exception) { JSONArray() }
    }
}
