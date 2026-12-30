package com.povertykiller.runtime

import android.content.Context

/** Owner-approved EUR/USD strategy record, versioned and preserved locally by the body. */
data class BodyStrategyDefinition(
    val id: String,
    val version: Int,
    val symbol: String,
    val primaryTimeframe: String,
    val entryTimeframe: String,
    val emaFast: Int,
    val emaSlow: Int,
    val rsiPeriod: Int,
    val atrPeriod: Int,
    val structureLookbackCandles: Int,
    val riskPercent: Double,
    val stopMinPips: Double,
    val stopMaxPips: Double,
    val firstTargetR: Double,
    val finalTargetR: Double,
    val firstScaleOutFraction: Double,
    val maxDailyLosses: Int,
    val maxDailyEntries: Int,
    val dailyLossStopPercent: Double,
    val dailyProfitProtectionPercent: Double,
    val noMartingale: Boolean
)

object BodyStrategyLibrary {
    private const val PREFS = "pk_system_b_body_memory"
    private const val KEY_SEEDED_V2 = "owner_strategy_v2_seeded"

    val ownerEurUsdV1 = BodyStrategyDefinition(
        id = "OWNER_EURUSD_BREAKOUT_RETEST",
        version = 1,
        symbol = "EURUSD",
        primaryTimeframe = "H1",
        entryTimeframe = "M15",
        emaFast = 50,
        emaSlow = 200,
        rsiPeriod = 14,
        atrPeriod = 14,
        structureLookbackCandles = 5,
        riskPercent = 1.0,
        stopMinPips = 12.0,
        stopMaxPips = 18.0,
        firstTargetR = 2.0,
        finalTargetR = 4.0,
        firstScaleOutFraction = 0.50,
        maxDailyLosses = 2,
        maxDailyEntries = 3,
        dailyLossStopPercent = 3.0,
        dailyProfitProtectionPercent = 4.0,
        noMartingale = true
    )

    fun ensureOwnerStrategy(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_SEEDED_V2, false)) return
        val strategy = """
            ID: ${ownerEurUsdV1.id}
            Version: ${ownerEurUsdV1.version}
            Status: owner-supplied DEMO strategy specification; not independently proven profitable.
            Instrument: EUR/USD only.
            Timeframes: H1 primary direction and structure; H4 confirmation; M15 entry.
            Structure: use five completed H1 candles for the initial support/resistance lookback.
            Indicators: EMA 50, EMA 200, RSI 14 and ATR 14.
            Trend: H1 EMA alignment and price position must agree; H4 may agree or be neutral, but a clearly opposing H4 trend blocks entry.
            Support/resistance: H1 resistance break for BUY; H1 support break for SELL.
            Breakout quality: minimum distance is max(2 pips, 1.5 times spread, 0.15 times ATR14 in pips).
            Retest: require at least one completed M15 retest/confirmation candle; do not require two by default.
            Candle patterns: bullish/bearish engulfing, pin bar, or strong directional close with clear rejection.
            RSI: BUY 40–70 (preferred 45–65); SELL 30–60 (preferred 35–55). RSI is supporting evidence, never a standalone trigger.
            Avoid chasing: distance from EMA50 must not exceed the smaller of 60 pips or 1.5 times ATR14, with a 12-pip minimum allowance.
            Space to target: reject if there is not room for at least 2R before the next important H1 structure.
            Sessions: London 10:00–13:00 EAT; New York 15:30–19:00 EAT.
            News: 30-minute blackout around high-impact news.
            Stop loss: beyond the retest swing extreme; 12–18 pips. If structural stop does not fit, skip rather than tighten it artificially.
            Risk: 1% equity ceiling per trade. User-selected lot is passed through unchanged; reject if it exceeds the risk ceiling or broker min/max/step.
            Daily limits: maximum 3 entries and 2 losing trades.
            Daily protection: stop new entries at -3% daily equity change or +4% daily profit protection.
            Open positions: maximum one open position initially.
            Exits: close 50% at 2R; target remainder at 4R or earlier significant H1 structure, whichever comes first.
            Martingale: prohibited. No loss-recovery doubling and no automatic lot increase.
            Evaluation: once per newly completed M15 candle; deduplicate by symbol, mode and candle identifier.
            Execution boundary: this is strategy logic only. Revalidate DEMO identity, current quote, spread, SL/TP, volume, risk, daily limits and idempotency before any order.
            Evidence: requires unit tests, realistic historical/backtest review, separate market-regime results and forward DEMO validation. Passing code tests does not prove profitability.
        """.trimIndent()
        BodyMemoryStore.add(context, "STRATEGY_V2", strategy, "OWNER_EXISTING_RULES", "PRESERVED")
        check(prefs.edit().putBoolean(KEY_SEEDED_V2, true).commit()) {
            "Owner strategy version marker could not be saved."
        }
    }
}
