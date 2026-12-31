package com.povertykiller.runtime

import android.app.Service
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min
import java.util.concurrent.Executors

/**
 * AssistiveTouch-style floating control.
 * Only the compact bubble remains on screen; the popup is touchable only in its
 * own bounds and dismisses on outside taps so MT5 remains usable.
 */
class OverlayControlService : Service() {
    private var wm: WindowManager? = null
    private var bubble: TextView? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var popup: PopupWindow? = null
    private var panelTemporarilyHidden = false
    private var monitorPopup: PopupWindow? = null
    private var monitorText: TextView? = null
    private var guidancePopup: PopupWindow? = null
    private var ownerPopup: PopupWindow? = null
    private var guidanceTranscript: TextView? = null
    private var guidanceInput: EditText? = null
    private var guidanceSend: TextView? = null
    private var guidanceApprove: TextView? = null
    private var lastGuidanceMessage: String = ""
    private val guidanceExecutor = Executors.newSingleThreadExecutor { task -> Thread(task, "PK-Gemini-Guidance").apply { isDaemon = true } }
    private val guidanceClient by lazy { GeminiGuidanceChatClient(GeminiApiKeyStore(applicationContext), GeminiGuidanceMemory(applicationContext)) }
    private var startButton: TextView? = null
    private var stopButton: TextView? = null
    private var voiceButton: TextView? = null
    private var statusText: TextView? = null
    private var aiIndicator: TextView? = null
    private var robotIndicator: TextView? = null
    private val handler = Handler(Looper.getMainLooper())
    private val monitorRefresh = object : Runnable {
        override fun run() {
            refreshMonitorText()
            if (monitorPopup?.isShowing == true) handler.postDelayed(this, 700)
        }
    }
    private val refresh = object : Runnable {
        override fun run() {
            updateMenuState()
            if (popup?.isShowing == true) handler.postDelayed(this, 900)
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun rounded(fill: Int, stroke: Int = GOLD, radius: Int = 16) =
        GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(fill, 0xFF090B0E.toInt())).apply {
            cornerRadius = dp(radius).toFloat()
            setStroke(dp(1), stroke)
        }

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        createNotificationChannel()
        startAsForeground()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        showBubble()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(
                CHANNEL_ID, "Floating control", NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Keeps the optional Poverty Killer floating control available over MT5." }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun startAsForeground() {
        val openApp = PendingIntent.getActivity(
            this, 611, Intent(this, com.povertykiller.app.MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val notification = builder
            .setSmallIcon(com.povertykiller.app.R.drawable.ic_stat_pk)
            .setContentTitle("POVERTY KILLER floating control")
            .setContentText("Your movable MT5 control ball is enabled.")
            .setContentIntent(openApp)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID, notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun showBubble() {
        if (bubble != null) return
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val metrics = resources.displayMetrics
        val savedX = prefs.getInt("overlay_x", -1)
        val savedY = prefs.getInt("overlay_y", dp(170))
        val initialX = if (savedX >= 0) savedX else (metrics.widthPixels - dp(94)).coerceAtLeast(dp(8))
        val chip = TextView(this).apply {
            text = "PK"
            val appIcon = packageManager.getApplicationIcon(packageName).mutate().apply { setBounds(0, 0, dp(31), dp(31)) }
            setCompoundDrawables(null, appIcon, null, null)
            compoundDrawablePadding = dp(1)
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(0xFFFFE7B5.toInt())
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                colors = intArrayOf(0xFF3A2A12.toInt(), 0xFF11100D.toInt())
                setStroke(dp(2), GOLD)
            }
            elevation = dp(10).toFloat()
            contentDescription = "Poverty Killer floating oval · tap for controls · drag to move"
        }
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(
            dp(62), dp(66), type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = initialX.coerceIn(0, (metrics.widthPixels - dp(86)).coerceAtLeast(0))
            y = savedY.coerceIn(dp(24), (metrics.heightPixels - dp(70)).coerceAtLeast(dp(24)))
        }
        chip.setOnTouchListener(BubbleTouch())
        try {
            wm?.addView(chip, params)
            bubble = chip
            bubbleParams = params
        } catch (_: Exception) {
            stopSelf()
        }
    }

    private inner class BubbleTouch : View.OnTouchListener {
        private var downRawX = 0f
        private var downRawY = 0f
        private var startX = 0
        private var startY = 0
        private var moved = false
        private val slop by lazy { ViewConfiguration.get(this@OverlayControlService).scaledTouchSlop }
        override fun onTouch(view: View, event: MotionEvent): Boolean {
            val params = bubbleParams ?: return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    moved = false
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).toInt()
                    val dy = (event.rawY - downRawY).toInt()
                    if (!moved && (kotlin.math.abs(dx) > slop || kotlin.math.abs(dy) > slop)) moved = true
                    if (moved) {
                        val maxX = (resources.displayMetrics.widthPixels - dp(86)).coerceAtLeast(0)
                        val maxY = (resources.displayMetrics.heightPixels - dp(48)).coerceAtLeast(0)
                        params.x = (startX + dx).coerceIn(0, maxX)
                        params.y = (startY + dy).coerceIn(dp(24), maxY)
                        try { wm?.updateViewLayout(bubble, params) } catch (_: Exception) { }
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        val dx = event.rawX - downRawX
                        val dy = event.rawY - downRawY
                        if (kotlin.math.abs(dx) > dp(70) && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.25f) {
                            if (dx < 0) showActivityMonitor() else showGuidanceChat()
                        } else getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                            .putInt("overlay_x", params.x).putInt("overlay_y", params.y).apply()
                    } else toggleMenu()
                    return true
                }
                MotionEvent.ACTION_CANCEL -> return true
            }
            return false
        }
    }

    private fun toggleMenu() {
        if (popup?.isShowing == true) {
            popup?.dismiss()
            return
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(13), dp(12), dp(13), dp(12))
            background = rounded(0xFF17130C.toInt(), GOLD, 19)
            elevation = dp(16).toFloat()
        }
        val title = TextView(this).apply {
            text = "BOSS CONTROL CENTRE"
            textSize = 13f
            letterSpacing = .07f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setTextColor(0xFFFFE7B5.toInt())
        }
        val subtitle = TextView(this).apply {
            text = "POVERTY KILLER  •  MT5 CONTROL  •  USER-SELECTED ACCOUNT"
            textSize = 8f
            letterSpacing = .13f
            setTextColor(0xFFC3A56A.toInt())
            setPadding(0, dp(3), 0, dp(8))
        }
        statusText = TextView(this).apply {
            textSize = 9f
            setTextColor(0xFFD8C49B.toInt())
            setPadding(0, 0, 0, dp(7))
        }
        aiIndicator = indicatorText()
        robotIndicator = indicatorText()
        startButton = menuButton("START", 0xFF493515.toInt(), 0xFFFFE7B5.toInt()) {
            startScreenSession()
            updateMenuState()
        }
        stopButton = menuButton("STOP", 0xFF351414.toInt(), 0xFFFFB7B7.toInt()) {
            stopSession()
            updateMenuState()
        }
        root.addView(title)
        root.addView(subtitle)
        root.addView(statusText)
        root.addView(aiIndicator)
        root.addView(robotIndicator, LinearLayout.LayoutParams(-1, dp(20)).apply { bottomMargin = dp(7) })
        val sessionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(startButton, LinearLayout.LayoutParams(0, dp(43), 1f).apply { rightMargin = dp(5) })
            addView(stopButton, LinearLayout.LayoutParams(0, dp(43), 1f).apply { leftMargin = dp(5) })
        }
        root.addView(sessionRow, LinearLayout.LayoutParams(-1, dp(43)).apply { bottomMargin = dp(7) })
        root.addView(voiceButton, LinearLayout.LayoutParams(-1, dp(41)).apply { bottomMargin = dp(6) })
        val guidanceButton = menuButton("GEMINI CONVERSATION", 0xFF20251C.toInt(), 0xFFFFE7B5.toInt()) {
            popup?.dismiss()
            showGuidanceChat()
        }
        root.addView(guidanceButton, LinearLayout.LayoutParams(-1, dp(39)).apply { bottomMargin = dp(6) })
        val activityButton = menuButton("ROBOT + GEMINI WORKING", 0xFF202A32.toInt(), 0xFFB9DDF5.toInt()) {
            startRobotGeminiSession()
            if (PovertyKillerRuntimeStatus.snapshot().captureActive) {
                popup?.dismiss()
                showActivityMonitor()
            }
        }
        root.addView(activityButton, LinearLayout.LayoutParams(-1, dp(39)).apply { bottomMargin = dp(6) })
        voiceButton = menuButton("VOICE CONVERSATION", 0xFF252017.toInt(), 0xFFF4D694.toInt()) {
            popup?.dismiss()
            if (VoiceConversationService.isRunning()) {
                stopService(Intent(this@OverlayControlService, VoiceConversationService::class.java)
                    .setAction(VoiceConversationService.ACTION_STOP))
            } else {
                try {
                    if (Build.VERSION.SDK_INT >= 23 &&
                        checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        startActivity(Intent(this@OverlayControlService, VoicePermissionActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } else {
                        val voiceIntent = Intent(this@OverlayControlService, VoiceConversationService::class.java)
                        if (Build.VERSION.SDK_INT >= 26) startForegroundService(voiceIntent)
                        else startService(voiceIntent)
                    }
                } catch (_: Exception) {
                    statusText?.text = "Voice could not start. Check microphone permission."
                }
            }
            updateMenuState()
        }
        root.addView(voiceButton, LinearLayout.LayoutParams(-1, dp(41)).apply { bottomMargin = dp(6) })
        val demoTestButton = menuButton("MT5 DEMO TEST SYSTEM", 0xFF26351F.toInt(), 0xFFC9F0B2.toInt()) {
            popup?.dismiss()
            showDemoPressTest()
        }
        root.addView(demoTestButton, LinearLayout.LayoutParams(-1, dp(39)).apply { bottomMargin = dp(6) })
        val ownerButton = menuButton("OWNER INSTRUCTION", 0xFF252017.toInt(), 0xFFF4D694.toInt()) { popup?.dismiss(); showOwnerInstructionEditor() }
        root.addView(ownerButton, LinearLayout.LayoutParams(-1, dp(39)).apply { bottomMargin = dp(6) })
        val fullAppButton = menuButton("OPEN FULL APPLICATION", 0xFF202A32.toInt(), 0xFFB9DDF5.toInt()) { popup?.dismiss(); startActivity(Intent(this@OverlayControlService, com.povertykiller.app.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)) }
        root.addView(fullAppButton, LinearLayout.LayoutParams(-1, dp(39)).apply { bottomMargin = dp(6) })
        val closePanelButton = menuButton("MINIMISE REMOTE", 0xFF29231A.toInt(), 0xFFFFE7B5.toInt()) { popup?.dismiss() }
        root.addView(closePanelButton, LinearLayout.LayoutParams(-1, dp(37)))
        val window = PopupWindow(ScrollView(this).apply { isFillViewport = true; addView(root, android.view.ViewGroup.LayoutParams(-1, -2)) }, min(dp(360), resources.displayMetrics.widthPixels - dp(20)), min((resources.displayMetrics.heightPixels * 0.78f).toInt(), dp(640)), false).apply {
            setBackgroundDrawable(rounded(0xFF17130C.toInt(), GOLD, 19))
            isOutsideTouchable = false
            isFocusable = false
            isTouchable = true
            setClippingEnabled(true)
            if (Build.VERSION.SDK_INT >= 23) {
                setWindowLayoutType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            }
            setOnDismissListener {
                handler.removeCallbacks(refresh)
                popup = null
                startButton = null
                stopButton = null
                voiceButton = null
                statusText = null
                aiIndicator = null
                robotIndicator = null
            }
        }
        popup = window
        updateMenuState()
        val params = bubbleParams
        val screen = resources.displayMetrics
        val anchorX = params?.x ?: dp(12)
        val anchorY = params?.y ?: dp(170)
        val popupX = (anchorX - dp(168)).coerceIn(dp(6), (screen.widthPixels - dp(232)).coerceAtLeast(dp(6)))
        val popupY = (anchorY - dp(6)).coerceIn(dp(26), (screen.heightPixels - dp(160)).coerceAtLeast(dp(26)))
        window.showAtLocation(bubble, Gravity.TOP or Gravity.START, popupX, popupY)
        handler.postDelayed(refresh, 900)
    }

    private fun updateMenuState() {
        val state = PovertyKillerRuntimeStatus.snapshot()
        val active = state.captureActive
        val mindset = GeminiGuidanceMemory(applicationContext).readApprovedMindset()
        val latestCommand = RobotExecutionLedger(applicationContext).latest()
        startButton?.isEnabled = !active
        startButton?.alpha = if (active) 0.45f else 1f
        stopButton?.isEnabled = active || state.robotRunning
        stopButton?.alpha = if (active || state.robotRunning) 1f else 0.45f
        voiceButton?.text = if (VoiceConversationService.isRunning()) "STOP VOICE" else "VOICE TALK"
        statusText?.text = (if (active) "SESSION ACTIVE" else "SESSION STOPPED") +
            "  ·  MINDSET v${mindset?.version ?: 0}"
        aiIndicator?.text = if (state.visionReady) {
            "●  AI VERIFIED — ${state.symbol.ifBlank { "MT5 CHART" }} ${state.timeframe} · ${(state.aiConfidence * 100).toInt()}% confidence"
        } else "●  AI NOT READY — " + state.aiMessage.take(46)
        aiIndicator?.setTextColor(if (state.visionReady) 0xFF70D69A.toInt() else 0xFFFF6666.toInt())
        val commandStage = latestCommand?.optString("stage").orEmpty()
        robotIndicator?.text = if (state.robotRunning) {
            "●  ROBOT RUNNING" + if (commandStage.isNotBlank()) " · ${commandStage.replace('_', ' ')}" else ""
        } else "●  ROBOT STOPPED" + if (commandStage.isNotBlank()) " · LAST ${commandStage.replace('_', ' ')}" else ""
        robotIndicator?.setTextColor(if (state.robotRunning) 0xFF70D69A.toInt() else 0xFFFF6666.toInt())
    }

    private var demoTestPopup: PopupWindow? = null

    private fun showDemoPressTest() {
        if (demoTestPopup?.isShowing == true) return
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(12))
            background = rounded(0xFF10151B.toInt(), GOLD, 18)
            elevation = dp(18).toFloat()
        }
        val heading = TextView(this).apply {
            text = "MT5 DEMO PRESS TEST"
            textSize = 14f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setTextColor(0xFFFFE7B5.toInt())
        }
        val hint = TextView(this).apply {
            text = "Manual button test only · EURUSD · 0.01 lot · no strategy or watch conditions"
            textSize = 9f
            setTextColor(0xFFB9C4CF.toInt())
            setPadding(0, dp(5), 0, dp(10))
        }
        fun queueTest(action: String, expectedPhase: String, nextPhase: String) {
            val testPrefs = getSharedPreferences("pk_demo_press_test", MODE_PRIVATE)
            val currentPhase = testPrefs.getString("phase", "READY_BUY").orEmpty()
            if (currentPhase != expectedPhase) {
                android.widget.Toast.makeText(this, "This test step is not ready yet.", android.widget.Toast.LENGTH_SHORT).show()
                return
            }
            if (expectedPhase != "READY_BUY") {
                val pending = GeminiGuidanceMemory(applicationContext).readPendingGuidanceTask()
                val latest = RobotExecutionLedger(applicationContext).latest()
                val queuedAt = testPrefs.getLong("queuedAt", 0L)
                val previousVerified = pending == null && latest != null && latest.optString("stage") == "VERIFIED" && latest.optLong("updatedAt", 0L) >= queuedAt
                if (!previousVerified) {
                    val stage = latest?.optString("stage").orEmpty().ifBlank { "WAITING" }
                    val screenshot = latest?.optString("screenshotPath").orEmpty()
                    GeminiRobotActivityLog.record(
                        if (stage == "FAILED") "FAILED" else "BLOCKED",
                        "DEMO TEST STEP GATE",
                        "Next $action blocked; previous step stage=$stage" +
                            if (screenshot.isNotBlank()) " · failure screenshot=$screenshot" else ""
                    )
                    android.widget.Toast.makeText(
                        this,
                        if (stage == "FAILED") "Previous test step FAILED. Check journal screenshot." else "Wait for the previous screenshot verification.",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                    return
                }
            }
            val runtime = PovertyKillerRuntimeStatus.snapshot()
            if (!runtime.captureActive || !RobotBackgroundService.isRunning() ||
                !Mt5RobotAccessibilityService.isConnected()
            ) {
                android.widget.Toast.makeText(
                    this,
                    "Start screen capture and Robot first. Keep MT5 open.",
                    android.widget.Toast.LENGTH_LONG
                ).show()
                return
            }
            val instruction = JSONObject()
                .put("action", action)
                .put("symbol", "EURUSD")
                .put("lot", 0.01)
                .put("sl", JSONObject.NULL)
                .put("tp", JSONObject.NULL)
                .put("ticket", "")
                .put("instruction", "OWNER DEMO PRESS TEST ONLY: perform exactly one $action test on the visible EURUSD DEMO account at 0.01 lot. Do not analyse the market, choose a strategy, add monitoring, or perform any other trade. Confirm DEMO account identity from the screenshot before any order submission. Use one visible action per screenshot and require a later screenshot proving the exact result. For CLOSE, close only the single unique EURUSD 0.01 lot position opened in the immediately preceding test step. If zero or multiple matching positions are visible, do not press anything; mark NEEDS_USER and explain the ambiguity.")
                .toString()
            try {
                val task = GeminiGuidanceMemory(applicationContext).saveGuidanceTask(instruction, "EXECUTE_ORDER")
                testPrefs.edit().putString("phase", nextPhase).putLong("queuedAt", System.currentTimeMillis()).apply()
                GeminiRobotActivityLog.record(
                    "OUT", "DEMO PRESS TEST QUEUED",
                    "TEST $action 0.01 · task=${task.id} · waiting for screenshot-guided visible MT5 control."
                )
                demoTestPopup?.dismiss()
                Mt5VisionCaptureService.requestImmediateCapture()
                android.widget.Toast.makeText(
                    this,
                    "TEST $action 0.01 queued. Waiting for screenshot verification.",
                    android.widget.Toast.LENGTH_LONG
                ).show()
            } catch (error: Exception) {
                GeminiRobotActivityLog.record("FAILED", "DEMO TEST QUEUE FAILED", "TEST $action 0.01: ${error.message ?: error.javaClass.simpleName}")
                android.widget.Toast.makeText(this, "TEST $action failed to queue.", android.widget.Toast.LENGTH_LONG).show()
            }
        }
        root.addView(heading)
        root.addView(hint)
        root.addView(menuButton("1 · TEST BUY 0.01", 0xFF26351F.toInt(), 0xFFC9F0B2.toInt()) {
            queueTest("BUY", "READY_BUY", "WAIT_BUY_VERIFIED")
        }, LinearLayout.LayoutParams(-1, dp(43)).apply { bottomMargin = dp(7) })
        root.addView(menuButton("2 · TEST CLOSE BUY", 0xFF35221B.toInt(), 0xFFFFD1A5.toInt()) {
            queueTest("CLOSE", "WAIT_BUY_VERIFIED", "WAIT_CLOSE_BUY_VERIFIED")
        }, LinearLayout.LayoutParams(-1, dp(43)).apply { bottomMargin = dp(7) })
        root.addView(menuButton("3 · TEST SELL 0.01", 0xFF26351F.toInt(), 0xFFC9F0B2.toInt()) {
            queueTest("SELL", "WAIT_CLOSE_BUY_VERIFIED", "WAIT_SELL_VERIFIED")
        }, LinearLayout.LayoutParams(-1, dp(43)).apply { bottomMargin = dp(7) })
        root.addView(menuButton("4 · TEST CLOSE SELL", 0xFF35221B.toInt(), 0xFFFFD1A5.toInt()) {
            queueTest("CLOSE", "WAIT_SELL_VERIFIED", "WAIT_CLOSE_SELL_VERIFIED")
        }, LinearLayout.LayoutParams(-1, dp(43)).apply { bottomMargin = dp(7) })
        root.addView(menuButton("CLOSE TEST PANEL", 0xFF29231A.toInt(), 0xFFFFE7B5.toInt()) {
            demoTestPopup?.dismiss()
        }, LinearLayout.LayoutParams(-1, dp(36)))
        val width = min(dp(350), resources.displayMetrics.widthPixels - dp(16)).coerceAtLeast(dp(220))
        val height = min(dp(360), resources.displayMetrics.heightPixels - dp(70)).coerceAtLeast(dp(300))
        val window = PopupWindow(root, width, height, false).apply {
            isFocusable = false
            isTouchable = true
            isOutsideTouchable = true
            setBackgroundDrawable(rounded(0xFF10151B.toInt(), GOLD, 18))
            setClippingEnabled(true)
            if (Build.VERSION.SDK_INT >= 23) setWindowLayoutType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            setOnDismissListener { demoTestPopup = null }
        }
        demoTestPopup = window
        window.showAtLocation(bubble, Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, dp(42))
    }

    private fun showActivityMonitor() {
        if (monitorPopup?.isShowing == true) return
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(10))
            background = rounded(0xFF10151B.toInt(), GOLD, 18)
            elevation = dp(18).toFloat()
        }
        val heading = TextView(this).apply {
            text = "GEMINI  ↔  ROBOT ACTIVITY"
            textSize = 13f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setTextColor(0xFFFFE7B5.toInt())
        }
        val hint = TextView(this).apply {
            text = "LIVE TRACE · panel auto-hides during MT5 capture"
            textSize = 9f
            setTextColor(0xFFB9C4CF.toInt())
            setPadding(0, dp(4), 0, dp(8))
        }
        monitorText = TextView(this).apply {
            textSize = 10f
            typeface = Typeface.MONOSPACE
            setTextColor(0xFFE0E7EF.toInt())
            setTextIsSelectable(true)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = rounded(0xFF090D12.toInt(), 0xFF46515D.toInt(), 10)
        }
        val scroll = ScrollView(this).apply { addView(monitorText, android.view.ViewGroup.LayoutParams(-1, -2)) }
        val close = menuButton("CLOSE MONITOR", 0xFF29231A.toInt(), 0xFFFFE7B5.toInt()) { monitorPopup?.dismiss() }
        root.addView(heading)
        root.addView(hint)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f).apply { bottomMargin = dp(8) })
        root.addView(close, LinearLayout.LayoutParams(-1, dp(38)))
        val metrics = resources.displayMetrics
        val width = min(dp(350), metrics.widthPixels - dp(16)).coerceAtLeast(dp(220))
        val height = (metrics.heightPixels - dp(100)).coerceAtLeast(dp(300))
        val window = PopupWindow(root, width, height, false).apply {
            isFocusable = false
            isTouchable = true
            isOutsideTouchable = true
            setBackgroundDrawable(rounded(0xFF10151B.toInt(), GOLD, 18))
            setClippingEnabled(true)
            if (Build.VERSION.SDK_INT >= 23) setWindowLayoutType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            setOnDismissListener {
                handler.removeCallbacks(monitorRefresh)
                activityMonitorVisible = false
                monitorPopup = null
                monitorText = null
            }
        }
        monitorPopup = window
        activityMonitorVisible = true
        refreshMonitorText()
        window.showAtLocation(bubble, Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, dp(42))
        handler.post(monitorRefresh)
    }

    private fun showOwnerInstructionEditor() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(12))
            background = rounded(0xFF10151B.toInt(), GOLD, 18)
        }
        val heading = TextView(this).apply {
            text = "OWNER INSTRUCTION — HIGHEST AUTHORITY"
            textSize = 13f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setTextColor(0xFFFFE7B5.toInt())
        }
        val hint = TextView(this).apply {
            text = "Saved exactly as written and included in every Gemini request."
            textSize = 10f
            setTextColor(0xFFB9C4CF.toInt())
            setPadding(0, dp(5), 0, dp(9))
        }
        val editor = EditText(this).apply {
            setText(GeminiGuidanceMemory(applicationContext).readOwnerInstruction())
            setTextColor(0xFFFFF4D9.toInt())
            setHintTextColor(0xFF9B927F.toInt())
            this.hint = "Write your exact permanent owner instruction..."
            minLines = 5
            maxLines = 10
            setPadding(dp(10), dp(9), dp(10), dp(9))
            setBackground(rounded(0xFF1A1B1C.toInt(), 0xFF9A7942.toInt(), 10))
        }
        val save = menuButton("SAVE EXACT OWNER INSTRUCTION", 0xFF26351F.toInt(), 0xFFC9F0B2.toInt()) {
            val exact = editor.text?.toString().orEmpty()
            try {
                if (exact.isBlank()) {
                    android.widget.Toast.makeText(this, "Owner instruction cannot be blank.", android.widget.Toast.LENGTH_SHORT).show()
                } else {
                    val saved = GeminiGuidanceMemory(applicationContext).saveOwnerInstruction(exact)
                    GeminiRobotActivityLog.record("IN", "OWNER INSTRUCTION SAVED", "Exact owner instruction saved and read back (${saved.length} characters).")
                    android.widget.Toast.makeText(this, "Owner instruction saved exactly.", android.widget.Toast.LENGTH_SHORT).show()
                    ownerPopup?.dismiss()
                }
            } catch (error: Exception) {
                android.widget.Toast.makeText(this, "Save failed: ${error.message ?: "storage error"}", android.widget.Toast.LENGTH_LONG).show()
            }
        }
        val close = menuButton("CLOSE", 0xFF29231A.toInt(), 0xFFFFE7B5.toInt()) { ownerPopup?.dismiss() }
        root.addView(heading)
        root.addView(hint)
        root.addView(editor, LinearLayout.LayoutParams(-1, dp(180)).apply { bottomMargin = dp(8) })
        root.addView(save, LinearLayout.LayoutParams(-1, dp(42)).apply { bottomMargin = dp(6) })
        root.addView(close, LinearLayout.LayoutParams(-1, dp(36)))
        val width = min(dp(350), resources.displayMetrics.widthPixels - dp(16)).coerceAtLeast(dp(220))
        val height = min(dp(390), resources.displayMetrics.heightPixels - dp(70)).coerceAtLeast(dp(300))
        val window = PopupWindow(root, width, height, false).apply {
            isFocusable = true
            isTouchable = true
            isOutsideTouchable = false
            setBackgroundDrawable(rounded(0xFF10151B.toInt(), GOLD, 18))
            setClippingEnabled(true)
            if (Build.VERSION.SDK_INT >= 23) setWindowLayoutType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            setOnDismissListener { ownerPopup = null }
        }
        ownerPopup = window
        window.showAtLocation(bubble, Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, dp(42))
    }

    private fun showGuidanceChat() {
        if (guidancePopup?.isShowing == true) return
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(10))
            background = rounded(0xFF10151B.toInt(), GOLD, 18)
            elevation = dp(18).toFloat()
        }
        val heading = TextView(this).apply {
            text = "MESSAGE GEMINI"
            textSize = 14f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setTextColor(0xFFFFE7B5.toInt())
        }
        val hint = TextView(this).apply {
            text = "GEMINI CHAT · direct MT5 screen + monitoring instructions"
            textSize = 9f
            setTextColor(0xFFB9C4CF.toInt())
            setPadding(0, dp(4), 0, dp(8))
        }
        guidanceTranscript = TextView(this).apply {
            text = "GEMINI: I am the boss controller. Robot is my eyes, hands and memory. Give me an instruction and I will direct MT5 through visible, verified steps. BUY, SELL, CLOSE and MODIFY commands are checked against fresh screenshots before I report success. Use APPROVE AS MINDSET to save a lasting operating rule."
            textSize = 11f
            setTextColor(0xFFE0E7EF.toInt())
            setPadding(dp(9), dp(9), dp(9), dp(9))
            background = rounded(0xFF090D12.toInt(), 0xFF46515D.toInt(), 10)
        }
        val scroll = ScrollView(this).apply { addView(guidanceTranscript, android.view.ViewGroup.LayoutParams(-1, -2)) }
        guidanceInput = EditText(this).apply {
            this.hint = "Tell Gemini what you want Robot to change or watch..."
            textSize = 13f
            setTextColor(0xFFFFF4D9.toInt())
            setHintTextColor(0xFF9B927F.toInt())
            setPadding(dp(10), dp(8), dp(10), dp(8))
            minLines = 2
            maxLines = 4
            setBackground(rounded(0xFF1A1B1C.toInt(), 0xFF9A7942.toInt(), 10))
            isSingleLine = false
        }
        guidanceSend = menuButton("SEND TO GEMINI", 0xFF493515.toInt(), 0xFFFFE7B5.toInt()) {
            val message = guidanceInput?.text?.toString()?.trim().orEmpty()
            if (message.isNotBlank() && guidanceSend?.isEnabled == true) {
                lastGuidanceMessage = ""
                guidanceApprove?.isEnabled = false
                guidanceApprove?.alpha = 0.45f
                appendGuidanceLine("YOU: $message")
                guidanceInput?.setText("")
                guidanceInput?.isEnabled = false
                guidanceSend?.isEnabled = false
                guidanceSend?.text = "GEMINI IS THINKING..."
                GeminiRobotActivityLog.record("OUT", "USER → GEMINI CHAT", "Gemini will classify this message and queue a Robot task only if it is a clear MT5 screen or monitoring request.")
                guidanceExecutor.execute {
                    val reply = try { guidanceClient.send(message) to true }
                    catch (error: Exception) { ("I couldn't reply right now: ${error.message ?: error.javaClass.simpleName}") to false }
                    handler.post {
                        if (guidancePopup?.isShowing == true) {
                            val answer = reply.first
                            lastGuidanceMessage = if (reply.second) extractMindsetProposal(answer) else ""
                            appendGuidanceLine("GEMINI: $answer")
                            guidanceInput?.isEnabled = true
                            guidanceSend?.isEnabled = true
                            guidanceSend?.text = "SEND TO GEMINI"
                            guidanceApprove?.isEnabled = lastGuidanceMessage.isNotBlank()
                            guidanceApprove?.alpha = if (lastGuidanceMessage.isNotBlank()) 1f else 0.45f
                        }
                        GeminiRobotActivityLog.record("IN", "GEMINI CHAT REPLY", "Gemini returned a separate informational reply; no Robot action was created.")
                    }
                }
            }
        }
        guidanceApprove = menuButton("APPROVE AS MINDSET", 0xFF26351F.toInt(), 0xFFC9F0B2.toInt()) {
            val instruction = lastGuidanceMessage.trim()
            if (instruction.isBlank() || guidanceApprove?.isEnabled != true) return@menuButton
            try {
                val approved = guidanceClient.approveMindset(instruction)
                appendGuidanceLine("INSTRUCTION ROOM: Approved mindset version #${approved.version} saved. Gemini and Robot will read this shared version.")
                GeminiRobotActivityLog.record("IN", "MINDSET APPROVED", "Version #${approved.version} was explicitly approved and stored in the shared Instruction Room.")
                guidanceApprove?.isEnabled = false
                guidanceApprove?.alpha = 0.45f
            } catch (error: Exception) {
                appendGuidanceLine("INSTRUCTION ROOM ERROR: ${error.message ?: error.javaClass.simpleName}")
            }
        }.apply { isEnabled = false; alpha = 0.45f }
        val close = menuButton("CLOSE", 0xFF29231A.toInt(), 0xFFFFE7B5.toInt()) { guidancePopup?.dismiss() }
        root.addView(heading)
        root.addView(hint)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f).apply { bottomMargin = dp(8) })
        root.addView(guidanceInput, LinearLayout.LayoutParams(-1, dp(76)).apply { bottomMargin = dp(7) })
        root.addView(guidanceSend, LinearLayout.LayoutParams(-1, dp(40)).apply { bottomMargin = dp(6) })
        root.addView(guidanceApprove, LinearLayout.LayoutParams(-1, dp(38)).apply { bottomMargin = dp(6) })
        root.addView(close, LinearLayout.LayoutParams(-1, dp(36)))
        val metrics = resources.displayMetrics
        val width = min(dp(350), metrics.widthPixels - dp(16)).coerceAtLeast(dp(220))
        val height = (metrics.heightPixels - dp(90)).coerceAtLeast(dp(320))
        val window = PopupWindow(root, width, height, false).apply {
            isFocusable = true
            isTouchable = true
            isOutsideTouchable = false
            setBackgroundDrawable(rounded(0xFF10151B.toInt(), GOLD, 18))
            setClippingEnabled(true)
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            if (Build.VERSION.SDK_INT >= 23) setWindowLayoutType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            setOnDismissListener {
                guidancePopup = null
                guidanceTranscript = null
                guidanceInput = null
                guidanceSend = null
                guidanceApprove = null
                lastGuidanceMessage = ""
            }
        }
        guidancePopup = window
        window.showAtLocation(bubble, Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, dp(42))
        guidanceInput?.requestFocus()
    }

    private fun extractMindsetProposal(reply: String): String {
        val marker = "MINDSET PROPOSAL:"
        val start = reply.indexOf(marker, ignoreCase = true)
        if (start < 0) return ""
        val tail = reply.substring(start + marker.length).trim()
        // Prefer the complete bracketed proposal; tolerate blank lines and wrapped text.
        val bracketed = Regex("(?s)^\\s*\\[(.*?)\\]").find(tail)
            ?.groupValues?.getOrNull(1)?.trim().orEmpty()
        if (bracketed.isNotBlank()) return bracketed.take(1200)
        val lines = tail.lineSequence().map { it.trim() }
            .dropWhile { it.isBlank() }
            .takeWhile { it.isNotBlank() && !it.startsWith("ROBOT TASK:", ignoreCase = true) }
            .toList()
        return lines.joinToString(" ").removePrefix("[").removeSuffix("]").trim().take(1200)
    }

    private fun appendGuidanceLine(line: String) {
        val view = guidanceTranscript ?: return
        view.text = view.text.toString() + "\n\n" + line
        (view.parent as? ScrollView)?.post { (view.parent as? ScrollView)?.fullScroll(View.FOCUS_DOWN) }
    }

    private fun refreshMonitorText() {
        val view = monitorText ?: return
        val events = GeminiRobotActivityLog.snapshot()
        val state = PovertyKillerRuntimeStatus.snapshot()
        val command = RobotExecutionLedger(applicationContext).latest()
        val mindset = GeminiGuidanceMemory(applicationContext).readApprovedMindset()
        val recovery = RuntimeRecoveryManager.snapshot().entries
            .joinToString("  ") { "${it.key}:${it.value}" }.ifBlank { "CLEAR" }
        val header = "SESSION  ${if (state.captureActive) "ACTIVE" else "STOPPED"}   AI  ${if (state.analysisAccepted) "READY" else "WAIT"}   ROBOT  ${if (state.robotRunning) "RUNNING" else "STOPPED"}\n" +
            "MINDSET v${mindset?.version ?: 0}   CONFIDENCE ${(state.aiConfidence * 100).toInt()}%   COMMAND ${command?.optString("stage") ?: "NONE"}\n" +
            "RECOVERY  $recovery\n"
        val body = if (events.isEmpty()) "\nWaiting for the first screen observation.\n\nWhen a frame is captured, this panel will show the hand-off to Gemini, Gemini's analysis, Robot's instruction and the visible action result." else events.asReversed().joinToString("\n\n") { event ->
            val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date(event.atEpochMs))
            "[$time] ${event.direction} · ${event.stage}\n${event.detail}"
        }
        view.text = header + "\n" + body
    }

    private fun indicatorText() = TextView(this).apply {
        textSize = 9f
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        setPadding(0, 0, 0, dp(4))
        setTextColor(0xFFFF6666.toInt())
    }

    private fun menuButton(label: String, fill: Int, ink: Int, action: () -> Unit) =
        TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            textSize = 11f
            letterSpacing = .08f
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setTextColor(ink)
            background = rounded(fill, 0xFFB68A43.toInt(), 11)
            isClickable = true
            setOnClickListener { action() }
        }

    private fun openAppForStart() {
        startActivity(Intent(this, ProjectionPermissionActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }

    private fun stopSession() {
        GeminiAutoMode.setEnabled(applicationContext, false)
        if (Mt5VisionCaptureService.hasProjectionSession()) {
            startService(Intent(this, Mt5VisionCaptureService::class.java).setAction(Mt5VisionCaptureService.ACTION_PAUSE))
        }
        stopService(Intent(this, RobotBackgroundService::class.java))
        GeminiRobotActivityLog.record("IN", "ROBOT + GEMINI PAUSED", "Owner paused screen observation and Robot without ending Android's screen-capture permission.")
        updateMenuState()
    }

    private fun startScreenSession() {
        GeminiAutoMode.setEnabled(applicationContext, false)
        if (!Mt5VisionCaptureService.hasProjectionSession()) {
            openAppForStart()
            return
        }
        try {
            startService(Intent(this, Mt5VisionCaptureService::class.java).setAction(Mt5VisionCaptureService.ACTION_RESUME))
            val robotIntent = Intent(this, RobotBackgroundService::class.java).setAction(RobotBackgroundService.ACTION_START)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(robotIntent) else startService(robotIntent)
        } catch (error: Exception) {
            GeminiRobotActivityLog.record("FAILED", "SCREEN SESSION START", error.message ?: error.javaClass.simpleName)
        }
        popup?.dismiss()
        updateMenuState()
    }

    private fun startRobotGeminiSession() {
        GeminiAutoMode.setEnabled(applicationContext, true)
        if (!Mt5VisionCaptureService.hasProjectionSession()) {
            openAppForStart()
            return
        }
        try {
            startService(Intent(this, Mt5VisionCaptureService::class.java).setAction(Mt5VisionCaptureService.ACTION_RESUME))
            val robotIntent = Intent(this, RobotBackgroundService::class.java).setAction(RobotBackgroundService.ACTION_START)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(robotIntent) else startService(robotIntent)
            GeminiRobotActivityLog.record("IN", "ROBOT + GEMINI START", "Owner resumed the existing screen-capture session and started Robot.")
        } catch (error: Exception) {
            GeminiRobotActivityLog.record("FAILED", "ROBOT + GEMINI START", error.message ?: error.javaClass.simpleName)
        }
        popup?.dismiss()
        updateMenuState()
    }

    private fun startDemoTradingTest() {
        DemoTradingTestEngine.start(applicationContext)
    }

    override fun onDestroy() {
        if (activeInstance === this) activeInstance = null
        handler.removeCallbacksAndMessages(null)
        try { monitorPopup?.dismiss() } catch (_: Exception) { }
        try { guidancePopup?.dismiss() } catch (_: Exception) { }
        guidanceExecutor.shutdownNow()
        try { popup?.dismiss() } catch (_: Exception) { }
        try { bubble?.let { wm?.removeView(it) } } catch (_: Exception) { }
        popup = null
        bubble = null
        bubbleParams = null
        wm = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY

    companion object {
        private const val GOLD = 0xFFE0B65F.toInt()
        private const val PREFS = "poverty_killer_settings"
        private const val CHANNEL_ID = "pk_floating_control"
        private const val NOTIFICATION_ID = 4103
        @Volatile private var activityMonitorVisible = false
        @Volatile private var activeInstance: OverlayControlService? = null
        @JvmStatic fun isActivityMonitorVisible(): Boolean = activityMonitorVisible
        @JvmStatic fun hidePanelsForCapture(): Boolean {
            val service = activeInstance ?: return false
            if (service.panelTemporarilyHidden) return false
            if (service.popup?.isShowing == true) {
                service.panelTemporarilyHidden = true
                service.popup?.contentView?.visibility = View.INVISIBLE
                service.handler.postDelayed({
                    if (service.popup?.isShowing == true) service.popup?.contentView?.visibility = View.VISIBLE
                    service.panelTemporarilyHidden = false
                }, 900L)
                return true
            }
            val visible = service.monitorPopup?.isShowing == true ||
                service.guidancePopup?.isShowing == true || service.ownerPopup?.isShowing == true ||
                service.demoTestPopup?.isShowing == true
            if (!visible) return false
            service.handler.post {
                try { service.monitorPopup?.dismiss() } catch (_: Exception) { }
                try { service.guidancePopup?.dismiss() } catch (_: Exception) { }
                try { service.ownerPopup?.dismiss() } catch (_: Exception) { }
                try { service.popup?.dismiss() } catch (_: Exception) { }
                try { service.demoTestPopup?.dismiss() } catch (_: Exception) { }
            }
            return true
        }
    }
}
