package com.povertykiller.runtime

import android.content.Context
import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persistent, bounded command ledger. It stores command IDs and lifecycle stages only;
 * it never stores screenshots, credentials, or order-ticket text.
 */
class RobotExecutionLedger(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    fun hasSeen(commandId: String): Boolean =
        readRecords().any { it.optString("id") == commandId }

    @Synchronized
    fun record(commandId: String, stage: String, detail: String, atEpochMs: Long = System.currentTimeMillis()): Boolean {
        if (commandId.length !in 16..80 || !commandId.matches(Regex("[A-Za-z0-9._:-]+"))) return false
        val records = readRecords()
        val existing = records.indexOfFirst { it.optString("id") == commandId }
        val previous = if (existing >= 0) records[existing] else null
        val createdAt = previous?.optLong("createdAt", atEpochMs) ?: atEpochMs
        val dispatchDetail = if (stage == "DISPATCHING") detail else
            previous?.optString("dispatchDetail").orEmpty().ifBlank { previous?.optString("detail").orEmpty() }
        val item = JSONObject()
            .put("id", commandId)
            .put("stage", stage.take(40))
            .put("createdAt", createdAt)
            .put("updatedAt", atEpochMs)
            .put("detail", detail.replace(Regex("[\\r\\n]+"), " ").take(240))
            .put("dispatchDetail", dispatchDetail.take(240))
            .put("screenshotPath", previous?.optString("screenshotPath").orEmpty())
        if (existing >= 0) records[existing] = item else records.add(item)
        while (records.size > MAX_RECORDS) records.removeAt(0)
        val array = JSONArray()
        records.forEach { array.put(it) }
        return prefs.edit().putString(KEY_RECORDS, array.toString()).commit()
    }


    @Synchronized
    fun attachFailureScreenshot(commandId: String, jpeg: ByteArray): String? {
        if (jpeg.isEmpty() || commandId.isBlank()) return null
        val records = readRecords()
        val index = records.indexOfFirst { it.optString("id") == commandId }
        if (index < 0) return null
        return try {
            val safeId = commandId.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)
            val screenshotReference = if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, "PK_TEST_FAILURE_$safeId.jpg")
                    put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                    put(
                        MediaStore.MediaColumns.RELATIVE_PATH,
                        Environment.DIRECTORY_PICTURES + "/POVERTY KILLER Test Failures"
                    )
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = appContext.contentResolver.insert(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values
                ) ?: return null
                try {
                    val output = appContext.contentResolver.openOutputStream(uri)
                        ?: throw IllegalStateException("Could not open screenshot output.")
                    output.use { it.write(jpeg) }
                    val ready = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                    appContext.contentResolver.update(uri, ready, null, null)
                    uri.toString()
                } catch (error: Exception) {
                    appContext.contentResolver.delete(uri, null, null)
                    throw error
                }
            } else {
                val directory = java.io.File(appContext.filesDir, "mt5_test_failures")
                if (!directory.exists() && !directory.mkdirs()) return null
                val file = java.io.File(directory, "$safeId.jpg")
                file.writeBytes(jpeg)
                file.absolutePath
            }
            records[index].put("screenshotPath", screenshotReference)
            val array = JSONArray().also { values -> records.forEach { values.put(it) } }
            if (!prefs.edit().putString(KEY_RECORDS, array.toString()).commit()) return null
            screenshotReference
        } catch (_: Exception) { null }
    }

    @Synchronized
    fun latest(): JSONObject? = readRecords().lastOrNull()?.let { JSONObject(it.toString()) }

    @Synchronized
    fun get(commandId: String): JSONObject? =
        readRecords().firstOrNull { it.optString("id") == commandId }?.let { JSONObject(it.toString()) }

    private fun readRecords(): MutableList<JSONObject> {
        val raw = prefs.getString(KEY_RECORDS, null) ?: return mutableListOf()
        return try {
            val array = JSONArray(raw)
            MutableList(array.length()) { index -> array.optJSONObject(index) ?: JSONObject() }
                .filter { it.optString("id").isNotBlank() }.toMutableList()
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    companion object {
        private const val PREFS = "pk_robot_execution_ledger"
        private const val KEY_RECORDS = "command_records"
        private const val MAX_RECORDS = 128
    }
}
