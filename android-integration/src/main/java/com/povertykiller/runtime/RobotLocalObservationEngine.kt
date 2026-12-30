package com.povertykiller.runtime

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class RobotWatchCondition(
    val id: String,
    val type: String,
    val value: Double,
    val reason: String = ""
)

/**
 * Small local MT5 text observer. It does not make trading decisions. It only
 * records unambiguous visible text and wakes Gemini when an approved numeric
 * price condition can be verified from Android Accessibility text.
 */
object RobotLocalObservationEngine {
    private const val PREFS = "pk_robot_local_observer"
    private const val KEY_CONDITIONS = "watch_conditions"
    private const val KEY_LAST_OBSERVATION = "last_observation"
    private const val MAX_CONDITIONS = 12
    private const val SAMPLE_INTERVAL_MS = 1_000L
    @Volatile private var lastSampleAtMs = 0L

    @Synchronized
    fun shouldSample(now: Long = System.currentTimeMillis()): Boolean {
        if (now - lastSampleAtMs < SAMPLE_INTERVAL_MS) return false
        lastSampleAtMs = now
        return true
    }

    fun replaceWatchConditions(context: Context, conditions: List<RobotWatchCondition>) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val previous = try { JSONArray(prefs.getString(KEY_CONDITIONS, "[]")) } catch (_: Exception) { JSONArray() }
        val previousById = (0 until previous.length()).mapNotNull { previous.optJSONObject(it) }
            .associateBy { it.optString("id") }
        val array = JSONArray()
        conditions.take(MAX_CONDITIONS).forEach { condition ->
            if (condition.id.matches(Regex("[A-Za-z0-9._:-]{1,64}")) &&
                condition.type in setOf("PRICE_ABOVE", "PRICE_BELOW") &&
                condition.value.isFinite() && condition.value in 0.5..2.0
            ) {
                val old = previousById[condition.id]
                val unchanged = old != null &&
                    old.optString("type") == condition.type &&
                    old.optDouble("value", Double.NaN) == condition.value
                val next = JSONObject()
                    .put("id", condition.id)
                    .put("type", condition.type)
                    .put("value", condition.value)
                    .put("reason", condition.reason.take(120))
                    .put("triggered", unchanged && old?.optBoolean("triggered", false) == true)
                    .put("triggeredAtEpochMs", if (unchanged) old?.optLong("triggeredAtEpochMs", 0L) ?: 0L else 0L)
                if (unchanged && old != null && old.has("observedPrice")) {
                    next.put("observedPrice", old.optDouble("observedPrice"))
                }
                array.put(next)
            }
        }
        prefs.edit().putString(KEY_CONDITIONS, array.toString()).commit()
    }

    /** Returns true once when a currently armed EUR/USD price condition is met. */
    @Synchronized
    fun observe(context: Context, packageName: String, visibleText: String, now: Long = System.currentTimeMillis()): Boolean {
        if (packageName != RobotInstructionRouter.MT5_PACKAGE || visibleText.isBlank()) return false
        val text = visibleText.take(6_000)
        val symbolVisible = Regex("EUR\\s*/?\\s*USD(?:M)?", RegexOption.IGNORE_CASE).containsMatchIn(text)
        val prices = Regex("\\b[0-9]{1,2}\\.[0-9]{4,5}\\b")
            .findAll(text).mapNotNull { it.value.toDoubleOrNull() }
            .filter { it in 0.5..2.0 }.distinct().toList()
        val price = if (symbolVisible && prices.size == 1) prices.first() else null
        val timeframe = Regex("\\b(?:M1|M2|M3|M4|M5|M6|M10|M12|M15|M20|M30|H1|H2|H3|H4|H6|H8|H12|D1|W1|MN1)\\b")
            .find(text.uppercase())?.value.orEmpty()
        val accountMode = when {
            Regex("\\b(?:DEMO|PRACTICE)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text) -> "DEMO"
            Regex("\\bREAL\\b", RegexOption.IGNORE_CASE).containsMatchIn(text) -> "REAL"
            else -> "UNKNOWN"
        }
        val snapshot = JSONObject()
            .put("observedAtEpochMs", now)
            .put("package", packageName)
            .put("symbol", if (symbolVisible) "EURUSD" else "")
            .put("timeframe", timeframe)
            .put("price", price ?: JSONObject.NULL)
            .put("accountMode", accountMode)
            .put("priceConfidence", if (price != null) "UNIQUE_VISIBLE_TEXT_VALUE" else "UNKNOWN")
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_LAST_OBSERVATION, snapshot.toString()).apply()
        if (price == null) return false

        val raw = prefs.getString(KEY_CONDITIONS, null) ?: return false
        val conditions = try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
        var triggered = false
        for (index in 0 until conditions.length()) {
            val item = conditions.optJSONObject(index) ?: continue
            if (item.optBoolean("triggered", false)) continue
            val target = item.optDouble("value", Double.NaN)
            val type = item.optString("type")
            val met = when (type) {
                "PRICE_ABOVE" -> price >= target
                "PRICE_BELOW" -> price <= target
                else -> false
            }
            if (met && target.isFinite()) {
                item.put("triggered", true).put("triggeredAtEpochMs", now).put("observedPrice", price)
                triggered = true
                GeminiRobotActivityLog.record(
                    "IN", "LOCAL WATCH TRIGGERED",
                    "${item.optString("id")} $type ${target}; visible EUR/USD text price=$price. Gemini will reassess."
                )
            }
        }
        if (triggered) prefs.edit().putString(KEY_CONDITIONS, conditions.toString()).commit()
        return triggered
    }

    fun lastObservation(context: Context): JSONObject? = try {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LAST_OBSERVATION, null)?.let(::JSONObject)
    } catch (_: Exception) { null }
}
