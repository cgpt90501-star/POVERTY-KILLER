package com.povertykiller.runtime

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Small durable owner-controlled memory for body commands, observations and strategy notes. */
object BodyMemoryStore {
    private const val PREFS = "pk_system_b_body_memory"
    private const val KEY_RECORDS = "records"
    private const val KEY_LAST_SCREEN_FINGERPRINT = "last_screen_fingerprint"
    private const val MAX_RECORDS = 500

    @Synchronized
    fun add(context: Context, kind: String, text: String, source: String = "LOCAL_BODY", status: String = "RECORDED"): String {
        val clean = text.trim().take(4000)
        require(clean.isNotBlank())
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val records = try { JSONArray(prefs.getString(KEY_RECORDS, "[]")) } catch (_: Exception) { JSONArray() }
        val next = JSONArray()
        val start = (records.length() - MAX_RECORDS + 1).coerceAtLeast(0)
        for (i in start until records.length()) records.optJSONObject(i)?.let(next::put)
        val id = UUID.randomUUID().toString()
        next.put(JSONObject()
            .put("id", id)
            .put("timestamp", System.currentTimeMillis())
            .put("kind", kind.take(40))
            .put("source", source.take(40))
            .put("status", status.take(40))
            .put("text", clean))
        check(prefs.edit().putString(KEY_RECORDS, next.toString()).commit()) { "Body memory could not be saved." }
        return id
    }


    @Synchronized
    fun recordScreenObservation(context: Context, packageName: String, visibleText: String) {
        val clean = visibleText.trim().take(3000)
        if (packageName.isBlank() || clean.isBlank()) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val fingerprint = (packageName + "\\n" + clean).hashCode().toString()
        if (prefs.getString(KEY_LAST_SCREEN_FINGERPRINT, null) == fingerprint) return
        if (prefs.edit().putString(KEY_LAST_SCREEN_FINGERPRINT, fingerprint).commit()) {
            add(context, "SCREEN_OBSERVATION", "app=$packageName\\n$clean", "ANDROID_ACCESSIBILITY", "OBSERVED")
        }
    }

    fun recent(context: Context, limit: Int = 10): List<String> {
        val raw = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_RECORDS, "[]") ?: "[]"
        val records = try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
        return (records.length() - 1 downTo 0).take(limit.coerceIn(1, 50)).mapNotNull {
            records.optJSONObject(it)?.let { item ->
                "${item.optString("kind")}: ${item.optString("text")}"
            }
        }
    }
}
