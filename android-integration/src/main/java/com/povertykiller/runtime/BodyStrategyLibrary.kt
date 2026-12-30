package com.povertykiller.runtime

import android.content.Context

/** Versioned library entry for the owner's existing EUR/USD strategy; values are preserved as supplied. */
object BodyStrategyLibrary {
    private const val PREFS = "pk_system_b_body_memory"
    private const val KEY_SEEDED = "owner_strategy_v1_seeded"

    fun ensureOwnerStrategy(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_SEEDED, false)) return
        val strategy = """
            Strategy: Owner EUR/USD strategy v1
            Indicators: EMA 50 and EMA 200; RSI 14.
            Structure: H1 support and resistance.
            Context and confirmation: H1/H4 context with M15 confirmation.
            Price action: engulfing and pin-bar patterns.
            Trading sessions: London 10:00–13:00 EAT; New York 15:30–19:00 EAT.
            Stop loss: 12–18 pips.
            Planned risk: 1% per trade.
            Daily limits: maximum 2 losses and 3 trades.
            Daily thresholds: -3% loss and +4% profit.
            Martingale: not used.
            Exit plan: close 50% at 2R; final target up to 4R.
            Evidence status: owner-supplied strategy record; not independently proven profitable.
        """.trimIndent()
        BodyMemoryStore.add(context, "STRATEGY_V1", strategy, "OWNER_EXISTING_RULES", "PRESERVED")
        prefs.edit().putBoolean(KEY_SEEDED, true).commit()
    }
}
