package com.povertykiller.runtime

import android.content.Context
import java.util.LinkedHashSet

/**
 * Fail-closed bridge between a future AI instruction adapter and Android's
 * MT5 accessibility hands. This class does not make trading decisions.
 *
 * DEMO identity must be supplied by an independent Android-side verifier;
 * the AI instruction itself cannot assert that the account is DEMO.
 */
fun interface DemoAccountProof {
    fun isVerifiedDemoAccount(): Boolean
}

enum class RobotActionType { WAIT, TAP, SWIPE, TYPE_TEXT }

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
    val text: String = ""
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
    private val demoProof: DemoAccountProof,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val appContext = context.applicationContext
    private val seenIds = LinkedHashSet<String>()

    @Synchronized
    fun execute(
        instruction: RobotInstruction,
        onGestureCompleted: ((Boolean) -> Unit)? = null
    ): RobotInstructionResult {
        val now = clock()
        if (instruction.id.length !in 16..80 ||
            !instruction.id.matches(Regex("[A-Za-z0-9._:-]+"))
        ) return reject(instruction, "Invalid instruction identifier.")

        if (instruction.issuedAtEpochMs <= 0L ||
            instruction.expiresAtEpochMs <= instruction.issuedAtEpochMs ||
            instruction.issuedAtEpochMs > now + MAX_FUTURE_SKEW_MS ||
            now - instruction.issuedAtEpochMs > MAX_INSTRUCTION_AGE_MS ||
            instruction.expiresAtEpochMs < now ||
            instruction.expiresAtEpochMs - instruction.issuedAtEpochMs > MAX_INSTRUCTION_LIFETIME_MS
        ) return reject(instruction, "Instruction is stale, expired or has an invalid lifetime.")

        if (instruction.targetPackage != MT5_PACKAGE) {
            return reject(instruction, "Instruction target is not the approved MT5 Android app.")
        }
        if (!Mt5RobotAccessibilityService.isEnabled(appContext) ||
            !Mt5RobotAccessibilityService.isConnected()
        ) return RobotInstructionResult(
            instruction.id, RobotInstructionStatus.SERVICE_UNAVAILABLE,
            "Android Robot Accessibility service is not connected."
        )
        if (Mt5RobotAccessibilityService.activePackage() != MT5_PACKAGE) {
            return reject(instruction, "MT5 is not the active target window.")
        }
        if (!demoProof.isVerifiedDemoAccount()) {
            return reject(instruction, "Independent DEMO account verification is required.")
        }
        if (seenIds.contains(instruction.id)) {
            return RobotInstructionResult(
                instruction.id, RobotInstructionStatus.DUPLICATE,
                "This instruction has already been received; duplicate action blocked."
            )
        }

        if (instruction.action == RobotActionType.WAIT) {
            remember(instruction.id)
            return RobotInstructionResult(
                instruction.id, RobotInstructionStatus.WAIT,
                "AI requested WAIT; no screen gesture was sent."
            )
        }

        if (instruction.action == RobotActionType.TYPE_TEXT) {
            if (instruction.text.isBlank() || instruction.text.length > 120 ||
                instruction.text.any { it.isISOControl() }
            ) return reject(instruction, "Robot text input is empty or invalid.")
        } else {
            val values = listOf(instruction.x, instruction.y, instruction.endX, instruction.endY)
            if (values.any { !it.isFinite() || it < 0f || it > 1f }) {
                return reject(instruction, "Gesture coordinates must be normalized between 0 and 1.")
            }
        }

        // Consume the ID before dispatch so a retry cannot double-tap.
        remember(instruction.id)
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
            RobotActionType.WAIT -> false
        }
        return if (accepted) {
            RobotInstructionResult(
                instruction.id, RobotInstructionStatus.EXECUTION_ACCEPTED,
                "Android accepted the gesture request. MT5 outcome still requires independent confirmation."
            )
        } else {
            RobotInstructionResult(
                instruction.id, RobotInstructionStatus.SERVICE_UNAVAILABLE,
                "Android did not accept the gesture. No MT5 outcome is assumed."
            )
        }
    }

    private fun remember(id: String) {
        seenIds.add(id)
        while (seenIds.size > MAX_REMEMBERED_IDS) {
            seenIds.iterator().run { if (hasNext()) { next(); remove() } }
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
        private const val MAX_REMEMBERED_IDS = 512
    }
}
