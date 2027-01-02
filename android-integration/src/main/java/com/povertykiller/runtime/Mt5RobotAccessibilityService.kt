package com.povertykiller.runtime

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.graphics.Path
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Android-authorized touch adapter for the MT5 Robot.
 *
 * This service does not choose trades. It exposes verified screen text and
 * explicit tap/swipe primitives for a future AI-issued, validated instruction.
 * No gesture is generated automatically when the service connects.
 */
class Mt5RobotAccessibilityService : AccessibilityService() {

    private val watcherHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val localWatchdog = object : Runnable {
        override fun run() {
            if (activeService !== this@Mt5RobotAccessibilityService) return
            sampleVisibleWindow()
            watcherHandler.postDelayed(this, LOCAL_WATCHDOG_INTERVAL_MS)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        activeService = this
        watcherHandler.removeCallbacks(localWatchdog)
        watcherHandler.postDelayed(localWatchdog, LOCAL_WATCHDOG_INTERVAL_MS)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        lastWindowPackage = event?.packageName?.toString().orEmpty()
        sampleVisibleWindow()
    }


    private fun sampleVisibleWindow() {
        if (lastWindowPackage.isBlank() || !RobotLocalObservationEngine.shouldSample()) return
        val visibleText = readActiveWindowText(6000)
        if (visibleText.isBlank()) return
        BodyMemoryStore.recordScreenObservation(applicationContext, lastWindowPackage, visibleText)
        if (lastWindowPackage == RobotInstructionRouter.MT5_PACKAGE &&
            RobotLocalObservationEngine.hasActiveWatchConditions(applicationContext) &&
            RobotLocalObservationEngine.observe(applicationContext, lastWindowPackage, visibleText)
        ) {
            Mt5VisionCaptureService.requestImmediateCapture()
        }
    }

    override fun onInterrupt() {
        // An interrupted accessibility session must not generate new gestures.
    }

    override fun onDestroy() {
        watcherHandler.removeCallbacks(localWatchdog)
        if (activeService === this) activeService = null
        super.onDestroy()
    }

    private fun dispatchTap(x: Float, y: Float, onComplete: ((Boolean) -> Unit)?): Boolean {
        if (!x.isFinite() || !y.isFinite()) return false
        val width = resources.displayMetrics.widthPixels.toFloat()
        val height = resources.displayMetrics.heightPixels.toFloat()
        if (x < 0f || y < 0f || x >= width || y >= height) return false

        val path = Path().apply {
            moveTo(x, y)
            lineTo((x + 1f).coerceAtMost(width - 1f), (y + 1f).coerceAtMost(height - 1f))
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 90))
            .build()
        return dispatchGesture(gesture, callback(onComplete), null)
    }

    private fun dispatchSwipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long,
        onComplete: ((Boolean) -> Unit)?
    ): Boolean {
        val values = listOf(startX, startY, endX, endY)
        if (values.any { !it.isFinite() }) return false
        val width = resources.displayMetrics.widthPixels.toFloat()
        val height = resources.displayMetrics.heightPixels.toFloat()
        if (values[0] < 0f || values[0] >= width || values[2] < 0f || values[2] >= width ||
            values[1] < 0f || values[1] >= height || values[3] < 0f || values[3] >= height
        ) return false

        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs.coerceIn(100L, 1500L)))
            .build()
        return dispatchGesture(gesture, callback(onComplete), null)
    }

    private fun callback(onComplete: ((Boolean) -> Unit)?) =
        object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                onComplete?.invoke(true)
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                onComplete?.invoke(false)
            }
        }


    private fun clickVisibleText(query: String): Boolean {
        val needle = query.trim()
        if (needle.isBlank() || needle.length > 80) return false
        val root = rootInActiveWindow ?: return false
        val pending = ArrayDeque<AccessibilityNodeInfo>()
        pending.add(root)
        var match: AccessibilityNodeInfo? = null
        while (pending.isNotEmpty() && match == null) {
            val node = pending.removeLast()
            val text = node.text?.toString().orEmpty()
            val description = node.contentDescription?.toString().orEmpty()
            if (text.contains(needle, ignoreCase = true) || description.contains(needle, ignoreCase = true)) {
                match = node
                break
            }
            for (index in 0 until node.childCount) node.getChild(index)?.let(pending::add)
        }
        var target = match
        while (target != null && !target.isClickable) target = target.parent
        return target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    private fun setFocusedText(text: String): Boolean {
        if (text.isBlank() || text.length > 120 || text.any { it.isISOControl() }) return false
        val root = rootInActiveWindow ?: return false
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        if (!focused.isEditable) return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun readActiveWindowText(maxChars: Int): String {
        val root = rootInActiveWindow ?: return ""
        val output = StringBuilder()
        val pending = ArrayDeque<AccessibilityNodeInfo>()
        pending.add(root)
        while (pending.isNotEmpty() && output.length < maxChars.coerceIn(1, 6000)) {
            val node = pending.removeLast()
            val text = node.text?.toString()?.trim().orEmpty()
            val description = node.contentDescription?.toString()?.trim().orEmpty()
            for (value in listOf(text, description)) {
                if (value.isNotEmpty() && !output.contains(value)) {
                    if (output.isNotEmpty()) output.append('\n')
                    output.append(value)
                    if (output.length >= maxChars) break
                }
            }
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let(pending::add)
            }
        }
        return output.toString().take(maxChars.coerceIn(1, 6000))
    }

    companion object {
        @Volatile
        private var activeService: Mt5RobotAccessibilityService? = null

        @Volatile
        private var lastWindowPackage: String = ""
        private const val LOCAL_WATCHDOG_INTERVAL_MS = 1_000L
        private const val IDLE_WATCHDOG_INTERVAL_MS = 10_000L

        fun isEnabled(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ).orEmpty()
            val expected = ComponentName(context, Mt5RobotAccessibilityService::class.java)
                .flattenToString()
            return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
        }

        fun isConnected(): Boolean = activeService != null

        /** Re-check the focused Accessibility window for Robot actions. */
        fun activePackage(): String {
            val service = activeService ?: return ""
            val root = try { service.rootInActiveWindow } catch (_: Exception) { null } ?: return ""
            val packageName = try { root.packageName?.toString().orEmpty() } catch (_: Exception) { "" }
            try { root.recycle() } catch (_: Exception) { }
            return packageName
        }

        /** MT5 visibility check for screenshot capture; floating app overlays may own the focused root. */
        fun visibleMt5Package(): String {
            val service = activeService ?: return ""
            val visibleWindows = try { service.windows } catch (_: Exception) { emptyList() }
            for (window in visibleWindows) {
                // Inspect every accessible window type: system/application overlays can sit above MT5
                // without changing the underlying MT5 application window that owns the chart.
                val root = try { window.root } catch (_: Exception) { null } ?: continue
                val packageName = try { root.packageName?.toString().orEmpty() } catch (_: Exception) { "" }
                try { root.recycle() } catch (_: Exception) { }
                if (packageName == RobotInstructionRouter.MT5_PACKAGE) return packageName
            }
            return activePackage()
        }

        /** Returns only text currently exposed by Android's active accessibility window. */
        fun readVisibleText(maxChars: Int = 3000): String =
            activeService?.readActiveWindowText(maxChars).orEmpty()

        /** Dispatches a tap only when an enabled service instance is connected. */
        fun tap(x: Float, y: Float, onComplete: ((Boolean) -> Unit)? = null): Boolean =
            activeService?.dispatchTap(x, y, onComplete) ?: false

        /** Clicks the first visible clickable Accessibility node matching a label. */
        fun clickText(query: String): Boolean = activeService?.clickVisibleText(query) ?: false

        /** Sets text only in the currently focused editable field of the visible app. */
        fun setFocusedText(text: String): Boolean =
            activeService?.setFocusedText(text) ?: false

        /** Dispatches a bounded swipe only when an enabled service instance is connected. */
        fun swipe(
            startX: Float,
            startY: Float,
            endX: Float,
            endY: Float,
            durationMs: Long = 350L,
            onComplete: ((Boolean) -> Unit)? = null
        ): Boolean = activeService?.dispatchSwipe(
            startX, startY, endX, endY, durationMs, onComplete
        ) ?: false
    }
}
