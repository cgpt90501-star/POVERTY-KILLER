package com.povertykiller.runtime

import android.content.Context

/**
 * Bounded local store for the user's market conversation and latest MT5 observation.
 * User preferences/instructions inform Gemini's next market analysis; they never become
 * direct Robot commands.
 */
class GeminiGuidanceMemory(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    fun saveNote(note: String) {
        val clean = note.trim().take(MAX_NOTE_CHARS)
        if (clean.isBlank()) return
        val notes = readNotes().lineSequence().filter { it.isNotBlank() }.toMutableList()
        notes.add(clean)
        val bounded = notes.takeLast(MAX_NOTES).joinToString("\n")
            .takeLast(MAX_TOTAL_CHARS)
        prefs.edit().putString(KEY_NOTES, bounded).apply()
    }

    @Synchronized
    fun readNotes(): String = prefs.getString(KEY_NOTES, "").orEmpty()

    @Synchronized
    fun saveLatestMarketContext(context: String) {
        prefs.edit().putString(KEY_MARKET_CONTEXT, context.trim().take(1200)).apply()
    }

    @Synchronized
    fun readLatestMarketContext(): String = prefs.getString(KEY_MARKET_CONTEXT, "").orEmpty()

    companion object {
        private const val PREFS = "pk_gemini_guidance"
        private const val KEY_NOTES = "advisory_notes"
        private const val KEY_MARKET_CONTEXT = "latest_market_context"
        private const val MAX_NOTES = 12
        private const val MAX_NOTE_CHARS = 700
        private const val MAX_TOTAL_CHARS = 3200
    }
}
