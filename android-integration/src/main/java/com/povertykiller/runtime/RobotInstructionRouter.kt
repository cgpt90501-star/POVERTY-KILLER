package com.povertykiller.runtime

import android.content.Context

/**
 * Validates short-lived visible-screen instructions before forwarding them to Android Accessibility.
 * Gemini trading instructions are MT5-only; explicitly owner-issued local body commands
 * may act in the current foreground app.
 */

enum class RobotActionType { WAIT, TAP, SWIPE, TYPE_TEXT, CLICK_TEXT }

data class RobotInstruction(
    val id: String,
    val issuedAtEpochMs: Long,
    val expiresAtEpochMs: Long,
    val targetPackage: String,
    val action: RobotActionType,
    val x: Float = 0f,
    val y: Float = 0f,
    val endX: Float = 0f,
    val endY: Float = 0f,
    val durationMs: Long = 350L,
    val text: String = "",
    val reason: String = "",
    val ownerAuthorizedLocal: Boolean = false
)

enum class RobotInstructionStatus {
    WAIT, EXECUTION_ACCEPTED, REJECTED, DUPLICATE, SERVICE_UNAVAILABLE
}

data class RobotInstructionResult(
    val instructionId: String,
    val status: RobotInstructionStatus,
    val message: String
)

/**
 * Validates short-lived, uniquely identified UI gestures before forwarding
 * them to the user-enabled AccessibilityService. A gesture is not treated as
 * a completed MT5 trade; callers must separately read and verify MT5 results.
 */
class RobotInstructionRouter(
    context: Context,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val appContext = context.applicationContext
    private val ledger = RobotExecutionLedger(appContext)

    @Synchronized
    fun execute(
        instruction: RobotInstruction,
        onGestureCompleted: ((Boolean) -> Unit)? = null
    ): RobotInstructionResult {
        val now = clock()
        if (instruction.id.length !in 16..80 ||
            !instruction.id.matches(Regex("[A-Za-z0-9._:-]+"))
        ) return reject(instruction, "Invalid instruction identifier.")

        if (ledger.hasSeen(instruction.id)) {
            return RobotInstructionResult(
                instruction.id, RobotInstructionStatus.DUPLICATE,
                "This instruction has already been received; duplicate action blocked."
            )
        }
        if (!ledger.record(instruction.id, "RECEIVED", "Command received for validation.", now)) {
            return reject(instruction, "Command ledger could not persist this instruction.")
        }

        if (instruction.issuedAtEpochMs <= 0L ||
            instruction.expiresAtEpochMs <= instruction.issuedAtEpochMs ||
            instruction.issuedAtEpochMs > now + MAX_FUTURE_SKEW_MS ||
            now - instruction.issuedAtEpochMs > MAX_INSTRUCTION_AGE_MS ||
            instruction.expiresAtEpochMs < now ||
            instruction.expiresAtEpochMs - instruction.issuedAtEpochMs > MAX_INSTRUCTION_LIFETIME_MS
        ) {
            ledger.record(instruction.id, "EXPIRED", "Instruction was stale, expired or had an invalid lifetime.", now)
            return reject(instruction, "Instruction is stale, expired or has an invalid lifetime.")
        }

        val ownerLocalAction = instruction.ownerAuthorizedLocal
        if (instruction.targetPackage.isBlank() ||
            (!ownerLocalAction && instruction.targetPackage != MT5_PACKAGE)
        ) {
            ledger.record(instruction.id, "REJECTED", "Target package was not allowed for this command source.", now)
            return reject(instruction, "This command source is not allowed to control the requested app.")
        }
        if (!Mt5RobotAccessibilityService.isEnabled(appContext) ||
            !Mt5RobotAccessibilityService.isConnected()
        ) {
            ledger.record(instruction.id, "BLOCKED", "Android Accessibility service was unavailable.", now)
            RuntimeRecoveryManager.recordFailure("ACCESSIBILITY")
            return RobotInstructionResult(
                instruction.id, RobotInstructionStatus.SERVICE_UNAVAILABLE,
                "Android Robot Accessibility service is not connected."
            )
        }
        if (Mt5RobotAccessibilityService.activePackage() != instruction.targetPackage) {
            ledger.record(instruction.id, "BLOCKED", "The requested app was not the active foreground window.", now)
            RuntimeRecoveryManager.recordFailure("FOREGROUND_APP")
            return reject(instruction, "The requested app is not the active foreground window.")
        }
        if (!ownerLocalAction && instruction.targetPackage != MT5_PACKAGE) {
            ledger.record(instruction.id, "BLOCKED", "Non-owner trading instruction did not target MT5.", now)
            return reject(instruction, "Trading instructions are restricted to the visible MT5 app.")
        }
        ledger.record(instruction.id, "VALIDATED", "Target, freshness and Accessibility checks passed.", now)

        if (instruction.action == RobotActionType.WAIT) {
            ledger.record(instruction.id, "WAIT", "Gemini explicitly requested no screen action.", now)
            return RobotInstructionResult(
                instruction.id, RobotInstructionStatus.WAIT,
                "AI requested WAIT; no screen gesture was sent."
            )
        }

        if (instruction.action == RobotActionType.TYPE_TEXT || instruction.action == RobotActionType.CLICK_TEXT) {
            if (instruction.text.isBlank() || instruction.text.length > 120 ||
                instruction.text.any { it.isISOControl() }
            ) {
                ledger.record(instruction.id, "REJECTED", "Text input was empty or invalid.", now)
                return reject(instruction, "Robot text action is empty or invalid.")
            }
        } else {
            val values = listOf(instruction.x, instruction.y, instruction.endX, instruction.endY)
            if (values.any { !it.isFinite() || it < 0f || it > 1f }) {
                ledger.record(instruction.id, "REJECTED", "Gesture coordinates were outside the normalized screen.", now)
                return reject(instruction, "Gesture coordinates must be normalized between 0 and 1.")
            }
        }

        // Persist before dispatch so a process restart or network retry cannot repeat a tap.
        if (!ledger.record(
                instruction.id, "DISPATCHING",
                "Dispatching ${instruction.action.name}; reason=${instruction.reason.take(160)}. Result must be checked on a later MT5 frame.",
                now
            )) {
            return RobotInstructionResult(
                instruction.id, RobotInstructionStatus.SERVICE_UNAVAILABLE,
                "Command ledger could not persist dispatch state; no gesture was sent."
            )
        }
        val width = appContext.resources.displayMetrics.widthPixels.toFloat()
        val height = appContext.resources.displayMetrics.heightPixels.toFloat()
        val accepted = when (instruction.action) {
            RobotActionType.TAP -> Mt5RobotAccessibilityService.tap(
                instruction.x * width, instruction.y * height, onGestureCompleted
            )
            RobotActionType.SWIPE -> Mt5RobotAccessibilityService.swipe(
                instruction.x * width, instruction.y * height,
                instruction.endX * width, instruction.endY * height,
                instruction.durationMs.coerceIn(150L, 1200L), onGestureCompleted
            )
            RobotActionType.TYPE_TEXT -> Mt5RobotAccessibilityService.setFocusedText(instruction.text)
            RobotActionType.CLICK_TEXT -> Mt5RobotAccessibilityService.clickText(instruction.text)
            RobotActionType.WAIT -> false
        }
        return if (accepted) {
            RuntimeRecoveryManager.recordSuccess("ACCESSIBILITY")
            RuntimeRecoveryManager.recordSuccess("FOREGROUND_APP")
            ledger.record(
                instruction.id, "AWAITING_FRESH_EVIDENCE",
                "Android accepted ${instruction.action.name}; reason=${instruction.reason.take(160)}. MT5 result is not yet verified."
            )
            RobotInstructionResult(
                instruction.id, RobotInstructionStatus.EXECUTION_ACCEPTED,
                "Android accepted the gesture request. MT5 outcome still requires independent confirmation."
            )
        } else {
            ledger.record(instruction.id, "FAILED", "Android did not accept the gesture; no MT5 outcome is assumed.")
            RobotInstructionResult(
                instruction.id, RobotInstructionStatus.SERVICE_UNAVAILABLE,
                "Android did not accept the gesture. No MT5 outcome is assumed."
            )
        }
    }

    private fun reject(
        instruction: RobotInstruction,
        message: String
    ) = RobotInstructionResult(
        instruction.id, RobotInstructionStatus.REJECTED, message
    )

    companion object {
        const val MT5_PACKAGE = "net.metaquotes.metatrader5"
        private const val MAX_INSTRUCTION_AGE_MS = 5_000L
        private const val MAX_INSTRUCTION_LIFETIME_MS = 10_000L
        private const val MAX_FUTURE_SKEW_MS = 2_000L
    }
}
