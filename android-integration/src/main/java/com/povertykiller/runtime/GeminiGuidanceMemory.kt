package com.povertykiller.runtime

import android.content.Context

/**
 * Small, bounded local store for user reminders sent through the Gemini chat.
 * Notes are advisory context for future Gemini analysis, never Robot commands.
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

    companion object {
        private const val PREFS = "pk_gemini_guidance"
        private const val KEY_NOTES = "advisory_notes"
        private const val MAX_NOTES = 12
        private const val MAX_NOTE_CHARS = 700
        private const val MAX_TOTAL_CHARS = 3200
    }
}
