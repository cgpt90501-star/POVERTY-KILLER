package com.povertykiller.runtime

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Durable learning ledger. It records lessons and measured outcomes without changing owner rules. */
object BodyLearningEngine {
    private const val PREFS = "pk_system_b_learning"
    private const val KEY_LESSONS = "lessons"
    private const val KEY_OUTCOMES = "outcomes"
    private const val MAX_LESSONS = 1000
    private const val MAX_OUTCOMES = 1000
    private const val MIN_REVIEW_SAMPLES = 30
    private const val MIN_PROFIT_FACTOR = 1.20

    @Synchronized
    fun recordLesson(context: Context, lesson: String, source: String = "OWNER",
                     strategyId: String = "GENERAL", evidence: String = ""): String {
        val clean = lesson.trim().take(3000)
        require(clean.isNotBlank()) { "Lesson cannot be empty." }
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val current = readArray(prefs.getString(KEY_LESSONS, "[]"))
        val next = JSONArray()
        for (i in (current.length() - MAX_LESSONS + 1).coerceAtLeast(0) until current.length()) {
            current.optJSONObject(i)?.let(next::put)
        }
        val id = UUID.randomUUID().toString()
        next.put(JSONObject().put("id", id).put("time", System.currentTimeMillis())
            .put("source", source.take(40)).put("strategyId", strategyId.take(80))
            .put("lesson", clean).put("evidence", evidence.trim().take(1200)))
        check(prefs.edit().putString(KEY_LESSONS, next.toString()).commit())
        BodyMemoryStore.add(context, "LEARNED_LESSON", clean, source, "STORED")
        return id
    }

    @Synchronized
    fun recordOutcome(context: Context, strategyId: String, outcomeR: Double,
                      evidence: String, demoOnly: Boolean = true): String {
        require(strategyId.matches(Regex("[A-Za-z0-9._:-]{1,80}"))) { "Invalid strategy ID." }
        require(outcomeR.isFinite() && outcomeR in -20.0..20.0) { "Outcome must be a finite R multiple between -20 and 20." }
        require(evidence.isNotBlank()) { "Measured outcome evidence is required." }
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val current = readArray(prefs.getString(KEY_OUTCOMES, "[]"))
        val next = JSONArray()
        for (i in (current.length() - MAX_OUTCOMES + 1).coerceAtLeast(0) until current.length()) {
            current.optJSONObject(i)?.let(next::put)
        }
        val id = UUID.randomUUID().toString()
        next.put(JSONObject().put("id", id).put("time", System.currentTimeMillis())
            .put("strategyId", strategyId).put("outcomeR", outcomeR)
            .put("demoOnly", demoOnly).put("evidence", evidence.trim().take(1200)))
        check(prefs.edit().putString(KEY_OUTCOMES, next.toString()).commit())
        return id
    }

    fun performance(context: Context, strategyId: String): JSONObject {
        val raw = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_OUTCOMES, "[]")
        val outcomes = readArray(raw).let { array ->
            (0 until array.length()).mapNotNull { array.optJSONObject(it) }
                .filter { it.optString("strategyId") == strategyId && it.optBoolean("demoOnly", false) }
                .map { it.optDouble("outcomeR", Double.NaN) }.filter { it.isFinite() }
        }
        val wins = outcomes.filter { it > 0.0 }
        val losses = outcomes.filter { it < 0.0 }
        val grossWin = wins.sum()
        val grossLoss = -losses.sum()
        val factor = if (grossLoss > 0.0) grossWin / grossLoss else 0.0
        val expectancy = if (outcomes.isEmpty()) 0.0 else outcomes.average()
        return JSONObject().put("strategyId", strategyId).put("sampleCount", outcomes.size)
            .put("wins", wins.size).put("losses", losses.size)
            .put("winRate", if (outcomes.isEmpty()) 0.0 else wins.size.toDouble() / outcomes.size)
            .put("expectancyR", expectancy).put("profitFactor", factor)
            .put("eligibleForReview", outcomes.size >= MIN_REVIEW_SAMPLES && expectancy > 0.0 && factor >= MIN_PROFIT_FACTOR)
            .put("promotionNote", "Review eligibility only. Owner approval and forward DEMO validation remain required.")
    }

    fun recentLessons(context: Context, limit: Int = 20, strategyId: String? = null): List<String> {
        val array = readArray(context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_LESSONS, "[]"))
        return (array.length() - 1 downTo 0).mapNotNull { i ->
            array.optJSONObject(i)?.takeIf { strategyId == null || it.optString("strategyId") == strategyId }
                ?.let { it.optString("strategyId") + ": " + it.optString("lesson") }
        }.take(limit.coerceIn(1, 100))
    }

    private fun readArray(raw: String?): JSONArray = try { JSONArray(raw ?: "[]") } catch (_: Exception) { JSONArray() }
}
