package com.povertykiller.runtime

import android.content.Context

/** Owner-controlled switch for Gemini visual automatic trading. */
object GeminiAutoMode {
    private const val PREFS = "pk_gemini_auto_mode"
    private const val KEY_ENABLED = "enabled"

    @Volatile private var enabled = false

    fun initialize(context: Context) {
        enabled = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)
    }

    fun setEnabled(context: Context, value: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, value).apply()
        enabled = value
        GeminiRobotActivityLog.record(
            "IN", if (value) "GEMINI AUTOMATIC MODE ENABLED" else "GEMINI AUTOMATIC MODE DISABLED",
            if (value) "Gemini may act only when fresh visible MT5 evidence supports an approved action." else "Autonomous trading is disabled."
        )
    }

    fun isEnabled(): Boolean = enabled
}
