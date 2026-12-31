package com.povertykiller.runtime

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import java.util.Locale
import java.util.UUID

/** Independent local command entry point. It does not require a remote AI service. */
object BodyCommandController {
    private const val MT5_PACKAGE = "net.metaquotes.metatrader5"

    fun handle(context: Context, spokenOrTyped: String): String {
        val app = context.applicationContext
        val command = spokenOrTyped.trim()
        if (command.isBlank()) return "I did not receive a command."
        BodyMemoryStore.add(app, "COMMAND", command, "OWNER", "RECEIVED")
        val normalized = command.lowercase(Locale.ROOT)

        if (normalized.matches(Regex(".*(?:\\b(open|launch|start|find)\\b.*\\b(meta ?trader ?5|mt5)\\b.*|\\b(meta ?trader ?5|mt5)\\b.*\\b(open|launch|start)\\b.*)"))) {
            val launch = try { app.packageManager.getLaunchIntentForPackage(MT5_PACKAGE) } catch (_: Exception) { null }
                ?: return "MetaTrader 5 is not installed or Android did not provide its launch screen."
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return try {
                app.startActivity(launch)
                BodyMemoryStore.add(app, "TASK", "Open MetaTrader 5", "LOCAL_BODY", "ACTION_DISPATCHED")
                Handler(Looper.getMainLooper()).postDelayed({
                    val foreground = Mt5RobotAccessibilityService.activePackage() == MT5_PACKAGE
                    BodyMemoryStore.add(app, "TASK_RESULT", "Open MetaTrader 5: ${if (foreground) "verified in foreground" else "not yet verified by Accessibility screen observation"}", "LOCAL_BODY", if (foreground) "VERIFIED" else "AWAITING_OBSERVATION")
                }, 1200L)
                "Opening MetaTrader 5. I will verify it when Android reports its screen."
            } catch (error: Exception) {
                "Android could not open MetaTrader 5: ${error.javaClass.simpleName}."
            }
        }



        val openAppName = when {
            normalized.startsWith("find and open ") -> command.substringAfter("find and open ", "")
            normalized.startsWith("find ") && normalized.contains(" and open it") -> command.substringAfter("find ", "").substringBefore(" and open it")
            normalized.startsWith("open ") -> command.substringAfter("open ", "")
            normalized.startsWith("launch ") -> command.substringAfter("launch ", "")
            normalized.startsWith("start ") -> command.substringAfter("start ", "")
            else -> ""
        }.trim()
        if (openAppName.isNotBlank()) return launchInstalledApp(app, openAppName)

        if (normalized.matches(Regex("^(tap|click)(?: at)?\\s+[0-9.]+[, ]+[0-9.]+%?$"))) {
            val values = Regex("[0-9]+(?:\\.[0-9]+)?").findAll(normalized).mapNotNull { it.value.toFloatOrNull() }.toList()
            if (values.size == 2) {
                val x = if (values[0] > 1f) values[0] / 100f else values[0]
                val y = if (values[1] > 1f) values[1] / 100f else values[1]
                return dispatch(app, RobotActionType.TAP, x, y)
            }
        }


        if (normalized.startsWith("click ") || normalized.startsWith("tap button ") || normalized.startsWith("press button ")) {
            val label = when {
                normalized.startsWith("tap button ") -> command.substringAfter("tap button ", "")
                normalized.startsWith("press button ") -> command.substringAfter("press button ", "")
                else -> command.substringAfter("click ", "")
            }.trim()
            if (label.isNotBlank()) return dispatch(app, RobotActionType.CLICK_TEXT, text = label)
        }

        if (normalized.matches(Regex("^swipe\\s+[0-9.]+[, ]+[0-9.]+\\s+to\\s+[0-9.]+[, ]+[0-9.]+$"))) {
            val values = Regex("[0-9]+(?:\\.[0-9]+)?").findAll(normalized).mapNotNull { it.value.toFloatOrNull() }.toList()
            if (values.size == 4) {
                val coords = values.map { if (it > 1f) it / 100f else it }
                return dispatch(app, RobotActionType.SWIPE, coords[0], coords[1], coords[2], coords[3])
            }
        }

        if (normalized.startsWith("type ")) {
            val value = command.substringAfter("type ").trim()
            if (value.isBlank() || value.length > 120) return "Text must be between 1 and 120 characters."
            return dispatch(app, RobotActionType.TYPE_TEXT, text = value)
        }

        if (normalized.startsWith("remember ") || normalized.startsWith("save instruction ")) {
            val instruction = if (normalized.startsWith("save instruction ")) command.substringAfter("save instruction ", "").trim() else command.substringAfter("remember ", "").trim()
            if (instruction.isBlank()) return "Tell me the instruction you want saved."
            return try {
                BodyMemoryStore.add(app, "OWNER_INSTRUCTION", instruction, "OWNER", "OWNER_APPROVED")
                "Saved your instruction in the body's memory."
            } catch (_: Exception) { "I could not save that instruction to body memory." }
        }


        if (normalized.contains("what is on screen") || normalized.contains("read the screen") ||
            normalized.contains("what do you see") || normalized.contains("read mt5")
        ) {
            val packageName = Mt5RobotAccessibilityService.activePackage().ifBlank { "unknown app" }
            val visibleText = Mt5RobotAccessibilityService.readVisibleText(2500)
            if (visibleText.isNotBlank()) {
                BodyMemoryStore.add(app, "SCREEN_READ_REQUEST", "app=$packageName\\n$visibleText", "OWNER_VOICE", "OBSERVED")
                return "The active screen is $packageName. Visible text: " + visibleText.take(1800)
            }
            val recent = BodyMemoryStore.recent(app, 12).firstOrNull { it.startsWith("SCREEN_OBSERVATION:") }
            return recent?.let { "The latest recorded screen text is: " + it.take(1800) }
                ?: "The Robot recording may be active, but Android has not exposed readable screen text yet."
        }

        if (normalized.contains("what do you remember") || normalized.contains("read memory")) {
            val items = BodyMemoryStore.recent(app, 8)
            return if (items.isEmpty()) "The body's memory is empty." else "Recent body memory: " + items.joinToString("; ")
        }

        if (normalized.startsWith("learn ") || normalized.startsWith("lesson ")) {
            val lesson = command.substringAfter(" ").trim()
            if (lesson.isBlank()) return "Tell me the lesson to save."
            return try {
                BodyLearningEngine.recordLesson(app, lesson, source = "OWNER_VOICE")
                "Saved that lesson in System B learning memory. It will not change the trading rules automatically."
            } catch (_: Exception) { "I could not save that lesson." }
        }

        if (normalized.contains("what have you learned") || normalized.contains("show lessons") || normalized.contains("read lessons")) {
            val lessons = BodyLearningEngine.recentLessons(app, 8)
            return if (lessons.isEmpty()) "System B has no saved lessons yet."
                else "Recent learned lessons: " + lessons.joinToString("; ")
        }

        if (normalized.contains("strategy catalog") || normalized.contains("list strategies")) {
            val catalog = BodyStrategyCatalog.snapshot(app)
            val names = (0 until catalog.length()).mapNotNull { catalog.optJSONObject(it)?.optString("id") }
            return "System B has " + names.size + " research templates: " + names.joinToString(", ") +
                ". They are disabled and not validated. The owner strategy remains separate."
        }

        if (normalized.contains("body status") || normalized.contains("system status")) {
            return BodyRuntimeCoordinator.status(app) + " Robot service: " +
                if (RobotBackgroundService.isRunning()) "running." else "stopped."
        }
        BodyMemoryStore.add(app, "OWNER_MESSAGE", command, "VOICE", "STORED")
        return "I heard you and saved the message. I can open installed apps by name, click visible controls by label, tap, swipe, enter text in a focused field, read the visible screen, save owner instructions, and read body memory. This message did not trigger a screen action."
    }
    private fun dispatch(
        context: Context,
        action: RobotActionType,
        x: Float = 0f,
        y: Float = 0f,
        endX: Float = 0f,
        endY: Float = 0f,
        text: String = ""
    ): String {
        val targetPackage = Mt5RobotAccessibilityService.activePackage()
        if (targetPackage.isBlank()) return "Android has not reported an active app screen yet."
        val now = System.currentTimeMillis()
        val instruction = RobotInstruction(
            id = UUID.randomUUID().toString(),
            issuedAtEpochMs = now,
            expiresAtEpochMs = now + 5_000L,
            targetPackage = targetPackage,
            action = action,
            x = x,
            y = y,
            endX = endX,
            endY = endY,
            text = text,
            reason = "Owner voice command",
            ownerAuthorizedLocal = true
        )
        val beforeText = Mt5RobotAccessibilityService.readVisibleText(3000)
        val ledger = RobotExecutionLedger(context)
        val result = RobotInstructionRouter(context).execute(instruction) { completed ->
            ledger.record(
                instruction.id,
                if (completed) "ANDROID_GESTURE_COMPLETED" else "ANDROID_GESTURE_CANCELLED",
                if (completed) "Android reports that the gesture finished; the app result still needs a fresh screen check."
                else "Android cancelled the gesture; no task outcome is assumed."
            )
            BodyMemoryStore.add(
                context,
                "TASK_GESTURE_RESULT",
                "${action.name}: ${if (completed) "Android gesture completed" else "Android gesture cancelled"}",
                "ANDROID_ACCESSIBILITY",
                if (completed) "GESTURE_COMPLETED" else "GESTURE_CANCELLED"
            )
            Handler(Looper.getMainLooper()).postDelayed({
                val afterText = Mt5RobotAccessibilityService.readVisibleText(3000)
                val changed = afterText.isNotBlank() && afterText != beforeText
                ledger.record(
                    instruction.id,
                    if (changed) "VISIBLE_SCREEN_CHANGE_OBSERVED" else "GESTURE_DONE_SCREEN_CHANGE_UNCONFIRMED",
                    if (changed) "Fresh Accessibility text differs from the pre-action screen."
                    else "No text change was detected. A visual result is not confirmed."
                )
                BodyMemoryStore.add(
                    context,
                    "TASK_SCREEN_CHECK",
                    "${action.name}: ${if (changed) "visible text changed" else "no text change detected"}",
                    "ANDROID_ACCESSIBILITY",
                    if (changed) "SCREEN_CHANGE_OBSERVED" else "UNCONFIRMED"
                )
            }, 900L)
        }
        BodyMemoryStore.add(context, "TASK", "${action.name}: ${result.message}", "LOCAL_BODY", result.status.name)
        if (result.status == RobotInstructionStatus.EXECUTION_ACCEPTED) {
            if (action == RobotActionType.TYPE_TEXT || action == RobotActionType.CLICK_TEXT) {
                Handler(Looper.getMainLooper()).postDelayed({
                    val afterText = Mt5RobotAccessibilityService.readVisibleText(3000)
                    val visible = if (action == RobotActionType.TYPE_TEXT) text.isNotBlank() && afterText.contains(text, ignoreCase = true) else afterText.isNotBlank() && afterText != beforeText
                    ledger.record(
                        instruction.id,
                        if (visible) "TEXT_VISIBLE_AFTER_ENTRY" else "TEXT_ENTRY_NOT_VISUALLY_CONFIRMED",
                        if (visible) "The entered text is visible in the active Accessibility window."
                        else "Text action was accepted but its result was not visible in the active window."
                    )
                    BodyMemoryStore.add(
                        context,
                        "TASK_SCREEN_CHECK",
                        "TYPE_TEXT: ${if (visible) "entered text visible" else "text not visually confirmed"}",
                        "ANDROID_ACCESSIBILITY",
                        if (visible) "SCREEN_CHANGE_OBSERVED" else "UNCONFIRMED"
                    )
                }, 900L)
            }
            return "Android accepted the ${action.name.lowercase(Locale.ROOT)} request. The body is checking the screen result; acceptance alone is not proof of success."
        }
        return result.message
    }

    private fun launchInstalledApp(context: Context, requestedName: String): String {
        val query = requestedName.trim().removeSuffix(" app").trim()
        if (query.isBlank() || query.length > 80) return "Tell me the name of the app to open."
        val packageManager = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val matches = try { packageManager.queryIntentActivities(launcherIntent, 0) } catch (_: Exception) { emptyList() }
        val exact = matches.firstOrNull { info ->
            info.loadLabel(packageManager).toString().equals(query, ignoreCase = true)
        }
        val partialMatches = if (exact == null) matches.filter { info ->
            info.loadLabel(packageManager).toString().contains(query, ignoreCase = true)
        } else emptyList()
        val selected = exact ?: partialMatches.singleOrNull()
        if (selected == null) {
            val choices = partialMatches.take(4).joinToString { it.loadLabel(packageManager).toString() }
            return if (choices.isNotBlank()) "I found more than one matching app: $choices. Say the exact app name."
            else "I could not find an installed app named $query."
        }
        val packageName = selected.activityInfo.packageName
        val label = selected.loadLabel(packageManager).toString()
        val launch = packageManager.getLaunchIntentForPackage(packageName)
            ?: return "Android did not provide a launch action for $label."
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(launch)
            BodyMemoryStore.add(context, "TASK", "Open app: $label ($packageName)", "LOCAL_BODY", "ACTION_DISPATCHED")
            Handler(Looper.getMainLooper()).postDelayed({
                val foreground = Mt5RobotAccessibilityService.activePackage() == packageName
                BodyMemoryStore.add(
                    context,
                    "TASK_RESULT",
                    "Open $label: ${if (foreground) "verified in foreground" else "not yet verified by Accessibility"}",
                    "LOCAL_BODY",
                    if (foreground) "VERIFIED" else "AWAITING_OBSERVATION"
                )
            }, 1_200L)
            "Opening $label. I will check the active screen when Android reports it."
        } catch (error: Exception) {
            "Android could not open $label: ${error.javaClass.simpleName}."
        }
    }

}
