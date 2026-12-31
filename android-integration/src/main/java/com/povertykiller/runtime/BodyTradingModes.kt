package com.povertykiller.runtime

import android.content.Context

enum class BodyTradingMode(val key: String) {
    SCALPING("scalping"),
    PROFESSIONAL("professional")
}

data class BodyTradingModeSnapshot(
    val scalpingEnabled: Boolean,
    val professionalEnabled: Boolean
) {
    val selected: Set<BodyTradingMode>
        get() = buildSet {
            if (scalpingEnabled) add(BodyTradingMode.SCALPING)
            if (professionalEnabled) add(BodyTradingMode.PROFESSIONAL)
        }

    /** No optional mode selected means the existing Robot behaviour is unchanged. */
    val usesExistingRobotBehaviour: Boolean get() = selected.isEmpty()
}

data class BodyTradingModeProfile(
    val mode: BodyTradingMode,
    val timeframes: List<String>,
    val summary: String,
    val entryRules: List<String>,
    val safetyRules: List<String>
)

/**
 * Optional local Robot-only mode preferences and strategy specifications.
 * Gemini is deliberately not read or controlled here. Selecting a mode does
 * not start/stop the Robot, capture, Accessibility, or the AI runtime.
 *
 * These profiles are strategy specifications only. No order is authorised by
 * this class; verified chart evidence and the separate execution safety gates
 * are required before an execution controller can act.
 * Selecting a mode does not start/stop the Robot.
 * No order is authorised by this class.
 */
object BodyTradingModes {
    private const val PREFS = "pk_body_trading_modes"
    private const val KEY_SCALPING = "scalping_enabled"
    private const val KEY_PROFESSIONAL = "professional_enabled"

    val scalpingProfile = BodyTradingModeProfile(
        mode = BodyTradingMode.SCALPING,
        timeframes = listOf("M1", "M5", "M15"),
        summary = "Short-horizon momentum and pullback scalping for supported MT5 symbols, including metals and FX.",
        entryRules = listOf(
            "Read the currently selected MT5 symbol and timeframe; never assume EUR/USD.",
            "Use the symbol's verified tick size, tick value, digits and contract specification before calculating spread, stop distance or risk.",
            "Require a directional M5 structure and EMA 20/50 alignment; use M15 EMA 50/200 as a trend-context filter when available.",
            "Use M1 only for a completed-candle pullback/rejection entry in the M5 direction; RSI 14 must recover through 50 for BUY or fall through 50 for SELL.",
            "Require a completed bullish/bearish rejection or engulfing candle and a fresh, uniquely read quote.",
            "Reject spread spikes, low-liquidity conditions, flat/choppy EMA structure, conflicting timeframes and entries too far from the pullback zone.",
            "For XAUUSD, calculate all distances from verified gold tick/point specifications; never reuse FX pip constants."
        ),
        safetyRules = listOf(
            "Do not inspect or restrict trading based on account type.",
            "Risk at most 1% of equity; preserve the MT5-configured lot size and reject if the calculated risk exceeds the ceiling.",
            "Maximum 3 entries and 2 losing trades per day; stop new entries at -3% or +4% daily equity change.",
            "No martingale, grid, averaging down or loss-recovery size increase.",
            "Use a structural stop beyond the confirmed micro swing and require positive net reward after spread/commission; do not force an unsuitable fixed pip stop.",
            "One unresolved action or position blocks another entry; verify every chart action from a fresh screen."
        )
    )

    val professionalProfile = BodyTradingModeProfile(
        mode = BodyTradingMode.PROFESSIONAL,
        timeframes = listOf("H4", "H1", "M15"),
        summary = "Selective multi-timeframe trend and market-structure trading using the owner's existing EMA/RSI rules.",
        entryRules = listOf(
            "Use H4 for broad direction, H1 for trend and five-candle support/resistance structure, and M15 for entry confirmation.",
            "Use EMA 50/200 and RSI 14; require aligned trend, a meaningful structure break and completed retest candle.",
            "Accept bullish/bearish engulfing or pin-bar confirmation; RSI is supporting evidence, never a standalone signal.",
            "Avoid chasing price far from EMA 50 and reject entries without at least 2R room before nearby structure.",
            "Trade only the configured London and New York EAT sessions; apply the high-impact-news blackout."
        ),
        safetyRules = listOf(
            "Do not inspect or restrict trading based on account type.",
            "Risk at most 1% of equity; maximum 3 entries and 2 losses per day.",
            "Stop new entries at -3% or +4% daily equity change; no martingale.",
            "Preserve the existing 50% scale-out at 2R and remaining 4R target where the instrument's verified contract/risk calculation supports it.",
            "One unresolved action or position blocks another entry; verify every chart action from a fresh screen."
        )
    )

    fun snapshot(context: Context): BodyTradingModeSnapshot {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return BodyTradingModeSnapshot(
            scalpingEnabled = prefs.getBoolean(KEY_SCALPING, false),
            professionalEnabled = prefs.getBoolean(KEY_PROFESSIONAL, false)
        )
    }

    fun setEnabled(context: Context, mode: BodyTradingMode, enabled: Boolean): BodyTradingModeSnapshot {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val key = when (mode) {
            BodyTradingMode.SCALPING -> KEY_SCALPING
            BodyTradingMode.PROFESSIONAL -> KEY_PROFESSIONAL
        }
        check(prefs.edit().putBoolean(key, enabled).commit()) { "Trading mode preference could not be saved." }
        return snapshot(context)
    }

    fun profile(mode: BodyTradingMode): BodyTradingModeProfile = when (mode) {
        BodyTradingMode.SCALPING -> scalpingProfile
        BodyTradingMode.PROFESSIONAL -> professionalProfile
    }

    /** Combined mode never creates duplicate orders; disagreement must resolve to WAIT. */
    fun combineSignals(scalping: String?, professional: String?): String {
        val scalp = scalping?.uppercase()?.takeIf { it in setOf("BUY", "SELL", "WAIT") }
        val pro = professional?.uppercase()?.takeIf { it in setOf("BUY", "SELL", "WAIT") }
        return when {
            scalp == null && pro == null -> "WAIT"
            scalp == null -> pro ?: "WAIT"
            pro == null -> scalp
            scalp == pro && scalp != "WAIT" -> scalp
            else -> "WAIT"
        }
    }
}
