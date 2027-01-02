package com.povertykiller.runtime

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class ApprovedMindset(
    val version: Long,
    val approvedAtEpochMs: Long,
    val instruction: String
)

data class PendingGuidanceTask(
    val id: String,
    val createdAtEpochMs: Long,
    val kind: String,
    val expiresAtEpochMs: Long,
    val instruction: String
)

/** Shared local Instruction Room; only explicit approval creates a new mindset version. */
class GeminiGuidanceMemory(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    fun saveNextWake(atEpochMs: Long, delayMs: Long, reason: String) {
        check(prefs.edit().putLong(KEY_NEXT_WAKE_AT, atEpochMs)
            .putLong(KEY_NEXT_WAKE_DELAY, delayMs)
            .putString(KEY_NEXT_WAKE_REASON, reason.take(180)).commit()) {
            "Gemini next wake could not be saved."
        }
    }

    @Synchronized
    fun saveQuotaState(retryAtEpochMs: Long, reason: String) {
        check(prefs.edit().putLong(KEY_QUOTA_RETRY_AT, retryAtEpochMs)
            .putString(KEY_QUOTA_REASON, reason.take(160)).commit()) {
            "Gemini quota state could not be saved."
        }
    }

    @Synchronized
    fun saveNote(note: String) {
        val clean = note.trim().take(MAX_NOTE_CHARS)
        if (clean.isBlank()) return
        val notes = readNotes().lineSequence().filter { it.isNotBlank() }.toMutableList()
        notes.add(clean)
        val bounded = notes.takeLast(MAX_NOTES).joinToString("\n").takeLast(MAX_TOTAL_CHARS)
        prefs.edit().putString(KEY_NOTES, bounded).apply()
    }

    @Synchronized
    fun readNotes(): String = prefs.getString(KEY_NOTES, "").orEmpty()

    /** Shared bounded conversation history used by both typed chat and background voice. */
    fun readConversationHistory(): List<Pair<String, String>> = synchronized(CONVERSATION_LOCK) {
        val raw = prefs.getString(KEY_CONVERSATION_HISTORY, null) ?: return@synchronized emptyList()
        try {
            val items = JSONArray(raw)
            (0 until items.length()).mapNotNull { index ->
                val item = items.optJSONObject(index) ?: return@mapNotNull null
                val role = item.optString("role")
                val text = item.optString("text").take(MAX_CONVERSATION_TURN_CHARS)
                if (role in setOf("user", "model") && text.isNotBlank()) role to text else null
            }.takeLast(MAX_CONVERSATION_TURNS)
        } catch (_: Exception) { emptyList() }
    }

    fun appendConversationTurn(role: String, text: String) = synchronized(CONVERSATION_LOCK) {
        val normalizedRole = role.trim().lowercase()
        val clean = text.trim().take(MAX_CONVERSATION_TURN_CHARS)
        require(normalizedRole in setOf("user", "model") && clean.isNotBlank())
        val items = JSONArray()
        readConversationHistory().forEach { (savedRole, savedText) ->
            items.put(JSONObject().put("role", savedRole).put("text", savedText))
        }
        items.put(JSONObject().put("role", normalizedRole).put("text", clean))
        while (items.length() > MAX_CONVERSATION_TURNS) items.remove(0)
        check(prefs.edit().putString(KEY_CONVERSATION_HISTORY, items.toString()).commit()) {
            "Gemini conversation history could not be saved."
        }
    }

    fun approveMindset(instruction: String): ApprovedMindset = synchronized(APPROVAL_LOCK) {
        val clean = instruction.trim().take(MAX_MINDSET_CHARS)
        require(clean.isNotBlank()) { "An approved mindset instruction cannot be empty." }
        val version = prefs.getLong(KEY_MINDSET_VERSION, 0L) + 1L
        val now = System.currentTimeMillis()
        val approved = ApprovedMindset(version, now, clean)
        val history = readMindsetHistory()
        history.put(JSONObject()
            .put("version", version)
            .put("approvedAtEpochMs", now)
            .put("instruction", clean))
        while (history.length() > MAX_MINDSET_VERSIONS) history.remove(0)
        val saved = prefs.edit()
            .putLong(KEY_MINDSET_VERSION, version)
            .putString(KEY_APPROVED_MINDSET, JSONObject()
                .put("version", version)
                .put("approvedAtEpochMs", now)
                .put("instruction", clean).toString())
            .putString(KEY_MINDSET_HISTORY, history.toString())
            .commit()
        check(saved) { "The approved mindset could not be saved to the Instruction Room." }
        approved
    }

    /** Exact owner instruction is durable and is never paraphrased before being sent to Gemini. */
    @Synchronized
    fun saveOwnerInstruction(instruction: String): String {
        val exact = instruction
        require(exact.isNotBlank()) { "Owner instruction cannot be empty." }
        check(prefs.edit().putString(KEY_OWNER_INSTRUCTION, exact).commit()) {
            "Owner instruction could not be saved."
        }
        return prefs.getString(KEY_OWNER_INSTRUCTION, "").orEmpty()
    }

    @Synchronized
    fun readOwnerInstruction(): String = prefs.getString(KEY_OWNER_INSTRUCTION, "").orEmpty()

    /** Install only the locally monitorable watch conditions from an accepted Gemini analysis. */
    @Synchronized
    fun replaceLocalWatchConditions(conditions: List<RobotWatchCondition>) {
        RobotLocalObservationEngine.replaceGeminiWatchConditions(appContext, conditions)
    }

    /** Durable state bundle included in every Gemini request, independent of API session state. */
    @Synchronized
    fun readBossStateJson(): String {
        val task = readPendingGuidanceTask()
        val mindset = readApprovedMindset()
        return JSONObject()
            .put("owner_instruction_verbatim", readOwnerInstruction())
            .put("approved_mindset", mindset?.let {
                JSONObject().put("version", it.version).put("instruction", it.instruction)
                    .put("approved_at_epoch_ms", it.approvedAtEpochMs)
            } ?: JSONObject.NULL)
            .put("active_task", task?.let {
                JSONObject().put("id", it.id).put("kind", it.kind)
                    .put("instruction_verbatim", it.instruction)
                    .put("created_at_epoch_ms", it.createdAtEpochMs)
                    .put("expires_at_epoch_ms", it.expiresAtEpochMs)
            } ?: JSONObject.NULL)
            .put("latest_mt5_observation", readLatestMarketContext())
            .put("local_watch_state", RobotLocalObservationEngine.snapshotJson(appContext))
            .put("execution_journal_latest", RobotExecutionLedger(appContext).latest() ?: JSONObject.NULL)
            .put("next_wake", JSONObject()
                .put("at_epoch_ms", prefs.getLong(KEY_NEXT_WAKE_AT, 0L))
                .put("delay_ms", prefs.getLong(KEY_NEXT_WAKE_DELAY, 0L))
                .put("reason", prefs.getString(KEY_NEXT_WAKE_REASON, "").orEmpty()))
            .put("quota_state", JSONObject()
                .put("retry_after_epoch_ms", prefs.getLong(KEY_QUOTA_RETRY_AT, 0L))
                .put("reason", prefs.getString(KEY_QUOTA_REASON, "").orEmpty()))
            .put("runtime_state", JSONObject(readRuntimeStateJson()))
            .put("verified_procedures", readVerifiedProcedureHistoryJson())
            .put("body_training_lessons", JSONArray().also { array ->
                BodyLearningEngine.recentLessons(appContext, 25, "MT5_UI_TRAINING").forEach { lesson -> array.put(lesson.take(1200)) }
                BodyLearningEngine.recentLessons(appContext, 15, "TRADING_STRATEGY_TRAINING").forEach { lesson -> array.put(lesson.take(1200)) }
                BodyLearningEngine.recentLessons(appContext, 10, "BODY_EYES_HANDS_TRAINING").forEach { lesson -> array.put(lesson.take(1200)) }
            })
            .put("recent_gemini_decisions", JSONArray().also { array ->
                BodyLearningEngine.recentLessons(appContext, 20, "GEMINI_VISUAL_DECISION").forEach { lesson -> array.put(lesson.take(1000)) }
            })
            .put("conversation_history", JSONArray().also { array ->
                readConversationHistory().forEach { (role, content) ->
                    array.put(JSONObject().put("role", role).put("text", content))
                }
            })
            .toString()
    }

    /**
     * Compact context for repeated Gemini vision turns. Keep current instructions,
     * live watch state and recent evidence while avoiding replaying the full training
     * and conversation archive on every screenshot.
     */
    @Synchronized
    fun readCompactVisionBossStateJson(): String {
        val task = readPendingGuidanceTask()
        val mindset = readApprovedMindset()
        val procedures = readProcedureHistory()
        val compactProcedures = JSONArray().also { out ->
            val start = (procedures.length() - 4).coerceAtLeast(0)
            for (index in start until procedures.length()) {
                val item = procedures.optJSONObject(index) ?: continue
                out.put(JSONObject()
                    .put("symbol", item.optString("symbol").take(16))
                    .put("timeframe", item.optString("timeframe").take(8))
                    .put("dispatch", item.optString("dispatch").take(160))
                    .put("verification", item.optString("verification").take(160))
                    .put("mindsetVersion", item.optLong("mindsetVersion"))
                    .put("verifiedAtEpochMs", item.optLong("verifiedAtEpochMs")))
            }
        }
        return JSONObject()
            .put("owner_instruction_verbatim", readOwnerInstruction())
            .put("approved_mindset", mindset?.let {
                JSONObject().put("version", it.version).put("instruction", it.instruction)
                    .put("approved_at_epoch_ms", it.approvedAtEpochMs)
            } ?: JSONObject.NULL)
            .put("active_task", task?.let {
                JSONObject().put("id", it.id).put("kind", it.kind)
                    .put("instruction_verbatim", it.instruction)
                    .put("created_at_epoch_ms", it.createdAtEpochMs)
                    .put("expires_at_epoch_ms", it.expiresAtEpochMs)
            } ?: JSONObject.NULL)
            .put("latest_mt5_observation", readLatestMarketContext())
            .put("local_watch_state", RobotLocalObservationEngine.snapshotJson(appContext))
            .put("execution_journal_latest", RobotExecutionLedger(appContext).latest() ?: JSONObject.NULL)
            .put("next_wake", JSONObject()
                .put("at_epoch_ms", prefs.getLong(KEY_NEXT_WAKE_AT, 0L))
                .put("delay_ms", prefs.getLong(KEY_NEXT_WAKE_DELAY, 0L))
                .put("reason", prefs.getString(KEY_NEXT_WAKE_REASON, "").orEmpty()))
            .put("quota_state", JSONObject()
                .put("retry_after_epoch_ms", prefs.getLong(KEY_QUOTA_RETRY_AT, 0L))
                .put("reason", prefs.getString(KEY_QUOTA_REASON, "").orEmpty()))
            .put("runtime_state", JSONObject(readRuntimeStateJson()))
            .put("verified_procedures", compactProcedures)
            .put("body_training_lessons", JSONArray().also { array ->
                BodyLearningEngine.recentLessons(appContext, 4, "MT5_UI_TRAINING").forEach { array.put(it.take(360)) }
                BodyLearningEngine.recentLessons(appContext, 4, "TRADING_STRATEGY_TRAINING").forEach { array.put(it.take(360)) }
                BodyLearningEngine.recentLessons(appContext, 4, "BODY_EYES_HANDS_TRAINING").forEach { array.put(it.take(360)) }
            })
            .put("recent_gemini_decisions", JSONArray().also { array ->
                BodyLearningEngine.recentLessons(appContext, 4, "GEMINI_VISUAL_DECISION").forEach { array.put(it.take(320)) }
            })
            .put("conversation_history", JSONArray().also { array ->
                readConversationHistory().takeLast(4).forEach { (role, content) ->
                    array.put(JSONObject().put("role", role).put("text", content.take(600)))
                }
            })
            .toString()
    }

    /**
     * Durable structured state written by the local Robot and execution bridge.
     * Gemini receives this state on every chat and autonomous request.
     */
    @Synchronized
    fun saveRuntimeState(section: String, value: JSONObject): Boolean {
        require(section in setOf("trade", "robot", "strategy", "decision"))
        val key = KEY_RUNTIME_STATE
        val state = try { JSONObject(prefs.getString(key, "{}").orEmpty()) }
            catch (_: Exception) { JSONObject() }
        state.put(section, JSONObject(value.toString()))
        state.put("updated_at_epoch_ms", System.currentTimeMillis())
        return prefs.edit().putString(key, state.toString()).commit()
    }

    @Synchronized
    fun readRuntimeStateJson(): String {
        val raw = prefs.getString(KEY_RUNTIME_STATE, "{}").orEmpty()
        return try { JSONObject(raw).toString() } catch (_: Exception) { "{}" }
    }

    /** An explicit user request from Gemini Guidance Chat for visible Robot/monitoring work. */
    @Synchronized
    fun saveGuidanceTask(
        instruction: String,
        kind: String = "MT5_CONTROL",
        expiresAfterMs: Long? = null
    ): PendingGuidanceTask {
        val clean = instruction.trim().take(MAX_GUIDANCE_TASK_CHARS)
        require(clean.isNotBlank()) { "A guidance task cannot be empty." }
        val normalizedKind = kind.uppercase()
        require(normalizedKind in setOf("MT5_CONTROL", "MONITORING", "EXECUTE_ORDER")) { "Unsupported Robot guidance task kind." }
        val now = System.currentTimeMillis()
        val task = PendingGuidanceTask(
            id = "chat-task-${UUID.randomUUID()}",
            createdAtEpochMs = now,
            kind = normalizedKind,
            expiresAtEpochMs = expiresAfterMs?.let { if (it <= 0L) 0L else now + it } ?: when (normalizedKind) {
                "MT5_CONTROL" -> now + MAX_GUIDANCE_TASK_LIFETIME_MS
                "EXECUTE_ORDER" -> now + MAX_ORDER_TASK_LIFETIME_MS
                else -> 0L
            },
            instruction = clean
        )
        val saved = prefs.edit().putString(KEY_PENDING_GUIDANCE_TASK, JSONObject()
            .put("id", task.id)
            .put("createdAtEpochMs", task.createdAtEpochMs)
            .put("kind", task.kind)
            .put("expiresAtEpochMs", task.expiresAtEpochMs)
            .put("instruction", task.instruction).toString()).commit()
        check(saved) { "The Robot guidance task could not be saved." }
        return task
    }

    @Synchronized
    fun readPendingGuidanceTask(): PendingGuidanceTask? {
        val raw = prefs.getString(KEY_PENDING_GUIDANCE_TASK, null) ?: return null
        return try {
            val item = JSONObject(raw)
            PendingGuidanceTask(
                item.optString("id"),
                item.optLong("createdAtEpochMs"),
                item.optString("kind", "MT5_CONTROL").uppercase(),
                item.optLong("expiresAtEpochMs", 0L),
                item.optString("instruction").take(MAX_GUIDANCE_TASK_CHARS)
            ).takeIf {
                val valid = it.id.isNotBlank() && it.instruction.isNotBlank() &&
                    it.kind in setOf("MT5_CONTROL", "MONITORING", "EXECUTE_ORDER")
                if (valid && it.expiresAtEpochMs > 0L && System.currentTimeMillis() > it.expiresAtEpochMs) {
                    prefs.edit().remove(KEY_PENDING_GUIDANCE_TASK).apply()
                    false
                } else valid
            }
        } catch (_: Exception) { null }
    }

    @Synchronized
    fun clearGuidanceTask(taskId: String): Boolean {
        if (taskId.isBlank()) return false
        val current = readPendingGuidanceTask() ?: return false
        if (current.id != taskId) return false
        return prefs.edit().remove(KEY_PENDING_GUIDANCE_TASK).commit()
    }

    @Synchronized
    fun readApprovedMindset(): ApprovedMindset? {
        val raw = prefs.getString(KEY_APPROVED_MINDSET, null) ?: return null
        return try {
            val item = JSONObject(raw)
            ApprovedMindset(
                item.optLong("version", 0L),
                item.optLong("approvedAtEpochMs", 0L),
                item.optString("instruction", "").take(MAX_MINDSET_CHARS)
            ).takeIf { it.version > 0L && it.instruction.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    @Synchronized
    fun readMindsetHistoryJson(): String = readMindsetHistory().toString()

    @Synchronized
    fun saveVerifiedProcedure(
        commandId: String,
        dispatchDetail: String,
        verificationDetail: String,
        symbol: String,
        timeframe: String,
        verifiedAtEpochMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (commandId.isBlank() || dispatchDetail.isBlank() || verificationDetail.isBlank()) return false
        val history = readProcedureHistory()
        if ((0 until history.length()).any { history.optJSONObject(it)?.optString("commandId") == commandId }) {
            return true
        }
        history.put(JSONObject()
            .put("commandId", commandId.take(80))
            .put("verifiedAtEpochMs", verifiedAtEpochMs)
            .put("mindsetVersion", readApprovedMindset()?.version ?: 0L)
            .put("symbol", symbol.uppercase().take(16))
            .put("timeframe", timeframe.uppercase().take(8))
            .put("dispatch", dispatchDetail.take(240))
            .put("verification", verificationDetail.take(240)))
        while (history.length() > MAX_VERIFIED_PROCEDURES) history.remove(0)
        val saved = prefs.edit().putString(KEY_VERIFIED_PROCEDURES, history.toString()).commit()
        if (saved) {
            BodyLearningEngine.recordLesson(
                appContext,
                "GEMINI VERIFIED MT5 PROCEDURE: ${dispatchDetail.take(240)} Result: ${verificationDetail.take(240)}",
                source = "GEMINI_WORKER",
                strategyId = "VERIFIED_MT5_UI_PROCEDURE",
                evidence = "Owner-authorized command=${commandId.take(80)}; symbol=${symbol.uppercase()}; timeframe=${timeframe.uppercase()}; verifiedAtEpochMs=${verifiedAtEpochMs}."
            )
        }
        return saved
    }

    @Synchronized
    fun recordWorkerLesson(lesson: String, strategyId: String, evidence: String = ""): String =
        BodyLearningEngine.recordLesson(appContext, lesson, source = "GEMINI_WORKER", strategyId = strategyId, evidence = evidence)

    @Synchronized
    fun readVerifiedProcedures(): String {
        val history = readProcedureHistory()
        return (0 until history.length()).mapNotNull { index ->
            val item = history.optJSONObject(index) ?: return@mapNotNull null
            "Verified procedure on ${item.optString("symbol")} ${item.optString("timeframe")}: " +
                "${item.optString("dispatch")} Result: ${item.optString("verification")} " +
                "(mindset v${item.optLong("mindsetVersion")})."
        }.joinToString("\n").take(MAX_PROCEDURE_CONTEXT_CHARS)
    }

    @Synchronized
    fun readVerifiedProcedureHistoryJson(): String = readProcedureHistory().toString()

    private fun readProcedureHistory(): JSONArray {
        val raw = prefs.getString(KEY_VERIFIED_PROCEDURES, null) ?: return JSONArray()
        return try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
    }

    @Synchronized
    fun saveLatestMarketContext(context: String) {
        prefs.edit().putString(KEY_MARKET_CONTEXT, context.trim().take(1200)).apply()
    }

    @Synchronized
    fun readLatestMarketContext(): String = prefs.getString(KEY_MARKET_CONTEXT, "").orEmpty()

    private fun readMindsetHistory(): JSONArray {
        val raw = prefs.getString(KEY_MINDSET_HISTORY, null) ?: return JSONArray()
        return try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
    }

    companion object {
        private val APPROVAL_LOCK = Any()
        private val CONVERSATION_LOCK = Any()
        private const val PREFS = "pk_gemini_guidance"
        private const val KEY_NOTES = "advisory_notes"
        private const val KEY_OWNER_INSTRUCTION = "owner_instruction_verbatim"
        private const val KEY_MARKET_CONTEXT = "latest_market_context"
        private const val KEY_PENDING_GUIDANCE_TASK = "pending_guidance_task"
        private const val KEY_CONVERSATION_HISTORY = "conversation_history"
        private const val KEY_MINDSET_VERSION = "approved_mindset_version"
        private const val KEY_APPROVED_MINDSET = "approved_mindset_current"
        private const val KEY_MINDSET_HISTORY = "approved_mindset_history"
        private const val KEY_VERIFIED_PROCEDURES = "verified_mt5_procedures"
        private const val KEY_NEXT_WAKE_AT = "next_wake_at_epoch_ms"
        private const val KEY_NEXT_WAKE_DELAY = "next_wake_delay_ms"
        private const val KEY_NEXT_WAKE_REASON = "next_wake_reason"
        private const val KEY_QUOTA_RETRY_AT = "quota_retry_at_epoch_ms"
        private const val KEY_QUOTA_REASON = "quota_reason"
        private const val KEY_RUNTIME_STATE = "boss_runtime_state"
        private const val MAX_OWNER_INSTRUCTION_CHARS = 5000
        private const val MAX_NOTES = 12
        private const val MAX_NOTE_CHARS = 700
        private const val MAX_TOTAL_CHARS = 3200
        private const val MAX_MINDSET_CHARS = 1200
        private const val MAX_GUIDANCE_TASK_CHARS = 3000
        private const val MAX_CONVERSATION_TURNS = 8
        private const val MAX_CONVERSATION_TURN_CHARS = 1800
        private const val MAX_GUIDANCE_TASK_LIFETIME_MS = 10 * 60 * 1000L
        private const val MAX_ORDER_TASK_LIFETIME_MS = 5 * 60 * 1000L
        private const val MAX_MINDSET_VERSIONS = 20
        private const val MAX_VERIFIED_PROCEDURES = 30
        private const val MAX_PROCEDURE_CONTEXT_CHARS = 3600
    }
}
