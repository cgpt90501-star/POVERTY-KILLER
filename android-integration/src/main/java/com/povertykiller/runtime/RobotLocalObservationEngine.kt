package com.povertykiller.runtime

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class RobotWatchCondition(
    val id: String,
    val type: String,
    val value: Double,
    val reason: String = "",
    val match: String = ""
)

/**
 * Small local MT5 text observer. It does not make trading decisions. It only
 * records visible MT5 text and wakes Gemini when an armed local condition is
 * observed. It never executes orders or makes trading decisions.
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
                condition.type in setOf("PRICE_ABOVE", "PRICE_BELOW", "CANDLE_CLOSE", "TIME_AT", "PNL_ABOVE", "PNL_BELOW", "SPREAD_ABOVE", "SPREAD_BELOW", "TEXT_CONTAINS") &&
                condition.value.isFinite() && (condition.type in setOf("PNL_ABOVE", "PNL_BELOW", "TEXT_CONTAINS") || condition.value > 0.0) &&
                (condition.type != "TEXT_CONTAINS" || condition.match.isNotBlank() && condition.match.length <= 80)
            ) {
                val old = previousById[condition.id]
                val unchanged = old != null &&
                    old.optString("type") == condition.type &&
                    old.optDouble("value", Double.NaN) == condition.value &&
                    old.optString("match", "") == condition.match
                val preserveTriggered = unchanged && condition.type != "CANDLE_CLOSE" &&
                    old?.optBoolean("triggered", false) == true
                val next = JSONObject()
                    .put("id", condition.id)
                    .put("type", condition.type)
                    .put("value", condition.value)
                    .put("reason", condition.reason.take(120))
                    .put("match", condition.match.take(80))
                    .put("triggered", preserveTriggered)
                    .put("triggeredAtEpochMs", if (preserveTriggered) old?.optLong("triggeredAtEpochMs", 0L) ?: 0L else 0L)
                if (unchanged && condition.type != "CANDLE_CLOSE" && old != null && old.has("observedPrice")) {
                    next.put("observedPrice", old.optDouble("observedPrice"))
                }
                array.put(next)
            }
        }
        prefs.edit().putString(KEY_CONDITIONS, array.toString()).commit()
    }

    /** Replace Gemini-owned watches without disturbing an active demo-test P/L watch. */
    fun replaceGeminiWatchConditions(context: Context, conditions: List<RobotWatchCondition>) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val existing = try { JSONArray(prefs.getString(KEY_CONDITIONS, "[]")) } catch (_: Exception) { JSONArray() }
        val existingNonGeminiWatches = (0 until existing.length()).mapNotNull { index ->
            val item = existing.optJSONObject(index) ?: return@mapNotNull null
            if (item.optString("id").startsWith("gemini-")) return@mapNotNull null
            RobotWatchCondition(
                id = item.optString("id"),
                type = item.optString("type"),
                value = item.optDouble("value", Double.NaN),
                reason = item.optString("reason"),
                match = item.optString("match")
            )
        }
        val geminiWatches = conditions.map { condition ->
            val id = condition.id.removePrefix("gemini-").take(56)
            condition.copy(id = "gemini-$id")
        }
        replaceWatchConditions(context, existingNonGeminiWatches + geminiWatches)
    }

    fun hasActiveWatchConditions(context: Context): Boolean {
        val raw = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_CONDITIONS, "[]") ?: "[]"
        return try {
            val items = JSONArray(raw)
            (0 until items.length()).any { index ->
                items.optJSONObject(index)?.optBoolean("triggered", false) == false
            }
        } catch (_: Exception) { false }
    }

    /** Returns true once when an armed price condition is met on the visible MT5 screen. */
    @Synchronized
    fun observe(context: Context, packageName: String, visibleText: String, now: Long = System.currentTimeMillis()): Boolean {
        if (packageName != RobotInstructionRouter.MT5_PACKAGE || visibleText.isBlank()) return false
        val text = visibleText.take(6_000)
        val explicitPrices = Regex("\\bPRICE\\D{0,16}([0-9]+(?:\\.[0-9]+)?)", RegexOption.IGNORE_CASE)
            .findAll(text).mapNotNull { it.groupValues.getOrNull(1)?.toDoubleOrNull() }
            .filter { it.isFinite() && it > 0.0 }.distinct().toList()
        val bidValues = Regex("\\bBID\\D{0,16}([0-9]+(?:\\.[0-9]+)?)", RegexOption.IGNORE_CASE)
            .findAll(text).mapNotNull { it.groupValues.getOrNull(1)?.toDoubleOrNull() }
            .filter { it.isFinite() && it > 0.0 }.distinct().toList()
        val askValues = Regex("\\bASK\\D{0,16}([0-9]+(?:\\.[0-9]+)?)", RegexOption.IGNORE_CASE)
            .findAll(text).mapNotNull { it.groupValues.getOrNull(1)?.toDoubleOrNull() }
            .filter { it.isFinite() && it > 0.0 }.distinct().toList()
        // Prefer a uniquely labelled PRICE. Two-sided BID/ASK quotes remain ambiguous.
        val price = explicitPrices.singleOrNull() ?: when {
            bidValues.size == 1 && askValues.isEmpty() -> bidValues.single()
            askValues.size == 1 && bidValues.isEmpty() -> askValues.single()
            else -> null
        }
        val pnlValues = Regex("(?:PROFIT|P/L|FLOATING\\s+P/L)\\D{0,16}(-?[0-9]+(?:\\.[0-9]+)?)", RegexOption.IGNORE_CASE)
            .findAll(text).mapNotNull { it.groupValues.getOrNull(1)?.toDoubleOrNull() }
            .filter { it.isFinite() }.distinct().toList()
        val pnl = pnlValues.singleOrNull()
        val spreadValues = Regex("SPREAD\\D{0,16}([0-9]+(?:\\.[0-9]+)?)", RegexOption.IGNORE_CASE)
            .findAll(text).mapNotNull { it.groupValues.getOrNull(1)?.toDoubleOrNull() }
            .filter { it.isFinite() && it >= 0.0 }.distinct().toList()
        val spread = spreadValues.singleOrNull()
        val symbol = Regex("\\b[A-Z]{3,8}[A-Z0-9._-]{0,8}\\b")
            .find(text.uppercase())?.value.orEmpty()
        val timeframe = Regex("\\b(?:M|H|D|W|MN)[0-9]{1,2}\\b", RegexOption.IGNORE_CASE)
            .find(text.uppercase())?.value.orEmpty()
        val snapshot = JSONObject()
            .put("observedAtEpochMs", now)
            .put("watcher_role", "LOCAL_CONDITION_DETECTOR_ONLY")
            .put("can_execute_orders", false)
            .put("package", packageName)
            .put("symbol", symbol)
            .put("timeframe", timeframe)
            .put("price", price ?: JSONObject.NULL)
            .put("pnl", pnl ?: JSONObject.NULL)
            .put("spread", spread ?: JSONObject.NULL)
            .put("priceConfidence", if (price != null) "UNIQUE_VISIBLE_TEXT_VALUE" else "UNKNOWN")
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_LAST_OBSERVATION, snapshot.toString()).apply()
        val raw = prefs.getString(KEY_CONDITIONS, null) ?: return false
        val conditions = try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
        var triggered = false
        var demoPnlTriggered = false
        for (index in 0 until conditions.length()) {
            val item = conditions.optJSONObject(index) ?: continue
            if (item.optBoolean("triggered", false)) continue
            val target = item.optDouble("value", Double.NaN)
            val type = item.optString("type")
            val observed = when (type) {
                "PRICE_ABOVE", "PRICE_BELOW" -> price
                "PNL_ABOVE", "PNL_BELOW" -> pnl
                "SPREAD_ABOVE", "SPREAD_BELOW" -> spread
                else -> null
            }
            val timeframeSeconds = Regex("\\b(M|H|D|W)([0-9]{1,2})\\b", RegexOption.IGNORE_CASE).find(timeframe)
                ?.let { match ->
                    val n = match.groupValues[2].toLongOrNull() ?: 0L
                    when (match.groupValues[1].uppercase()) { "M" -> n * 60L; "H" -> n * 3600L; "D" -> n * 86400L; "W" -> n * 604800L; else -> 0L }
                } ?: 0L
            val matchText = item.optString("match", "")
            val met = when (type) {
                "PRICE_ABOVE", "PNL_ABOVE", "SPREAD_ABOVE" -> observed != null && observed >= target
                "PRICE_BELOW", "PNL_BELOW", "SPREAD_BELOW" -> observed != null && observed <= target
                "TIME_AT" -> now.toDouble() >= target
                "TEXT_CONTAINS" -> matchText.isNotBlank() && text.contains(matchText, ignoreCase = true)
                "CANDLE_CLOSE" -> {
                    val candleSeconds = timeframeSeconds.takeIf { it > 0L } ?: target.toLong()
                    candleSeconds > 0L && (now / (candleSeconds * 1000L)) >
                        ((now - 1_000L) / (candleSeconds * 1000L))
                }
                else -> false
            }
            if (met && (target.isFinite() || type == "TEXT_CONTAINS")) {
                item.put("triggered", true).put("triggeredAtEpochMs", now)
                if (observed != null) item.put("observedValue", observed)
                triggered = true
                if (item.optString("id").startsWith("demo-") && type in setOf("PNL_ABOVE", "PNL_BELOW")) {
                    demoPnlTriggered = true
                }
                GeminiRobotActivityLog.record(
                    "IN", "LOCAL WATCH TRIGGERED",
                    "${item.optString("id")} $type ${if (type == "TEXT_CONTAINS") matchText else target}; observed=${observed ?: "visible text/time/candle event"}. Gemini will reassess."
                )
            }
        }
        if (triggered) {
            prefs.edit().putString(KEY_CONDITIONS, conditions.toString()).commit()
            if (demoPnlTriggered) DemoTradingTestEngine.onPnlWatchTriggered(context)
        }
        return triggered
    }

    fun snapshotJson(context: Context): JSONObject {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val conditions = try { JSONArray(prefs.getString(KEY_CONDITIONS, "[]")) } catch (_: Exception) { JSONArray() }
        val observation = lastObservation(context) ?: JSONObject()
        return JSONObject().put("conditions", conditions).put("last_observation", observation)
    }

    fun lastObservation(context: Context): JSONObject? = try {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LAST_OBSERVATION, null)?.let(::JSONObject)
    } catch (_: Exception) { null }
}
