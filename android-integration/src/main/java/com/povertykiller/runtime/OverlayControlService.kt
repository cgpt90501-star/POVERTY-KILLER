package com.povertykiller.runtime

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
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
import android.util.Log
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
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
    private var observingButton: TextView? = null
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

    /** All overlay panels use the attached bubble token and report window failures. */
    private fun showPopupSafely(window: PopupWindow, gravity: Int, x: Int, y: Int, panelName: String): Boolean {
        return try {
            val anchor = bubble
            if (anchor == null || !anchor.isAttachedToWindow) {
                throw IllegalStateException("Floating control window is not attached")
            }
            window.showAtLocation(anchor, gravity, x, y)
            if (!window.isShowing) throw IllegalStateException("$panelName window did not become visible")
            true
        } catch (error: Exception) {
            Log.e(TAG, "Unable to show $panelName overlay panel", error)
            try { window.dismiss() } catch (_: Exception) { }
            Toast.makeText(this, "$panelName could not open: ${error.javaClass.simpleName}", Toast.LENGTH_LONG).show()
            false
        }
    }

    override fun onCreate() {
        super.onCreate()
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        overlayAttached = false
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            val reason = "Android Display over other apps permission is OFF. Enable it for Poverty Killer, then return to the app."
            prefs.edit().putBoolean("overlay_enabled", false).putString(KEY_LAST_ERROR, reason).apply()
            Log.e(TAG, reason)
            stopSelf()
            return
        }
        try {
            createNotificationChannel()
            // Promote the service before scheduling any overlay work.
            startAsForeground()
            wm = getSystemService(WINDOW_SERVICE) as WindowManager
        } catch (error: Exception) {
            val reason = "Floating control service startup failed: ${error.javaClass.simpleName}: ${error.message ?: "no details"}"
            Log.e(TAG, reason, error)
            overlayAttached = false
            prefs.edit().putBoolean("overlay_enabled", false).putString(KEY_LAST_ERROR, reason).apply()
            try { stopForeground(true) } catch (_: Exception) { }
            stopSelf()
        }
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
        if (bubble?.isAttachedToWindow == true) return
        bubble?.let { stale ->
            try { if (stale.isAttachedToWindow) wm?.removeViewImmediate(stale) } catch (_: Exception) { }
        }
        bubble = null
        bubbleParams = null
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val metrics = resources.displayMetrics
        val savedX = prefs.getInt("overlay_x", -1)
        val savedY = prefs.getInt("overlay_y", dp(170))
        val initialX = if (savedX >= 0) savedX else (metrics.widthPixels - dp(94)).coerceAtLeast(dp(8))
        // New square orange control. The old oval view is replaced; its menu and actions remain.
        val chip = TextView(this).apply {
            text = "PK"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(11).toFloat()
                setColor(0xBFFF8500.toInt())
                setStroke(dp(2), 0xFFFFB347.toInt())
            }
            elevation = dp(10).toFloat()
            isClickable = true
            isFocusable = false
            contentDescription = "Poverty Killer floating square · tap to open controls · drag to move"
        }
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(
            dp(58), dp(58), type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_SECURE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = initialX.coerceIn(0, (metrics.widthPixels - dp(86)).coerceAtLeast(0))
            y = savedY.coerceIn(dp(24), (metrics.heightPixels - dp(70)).coerceAtLeast(dp(24)))
        }
        chip.setOnTouchListener(BubbleTouch())
        try {
            (wm ?: throw IllegalStateException("WindowManager is not initialized")).addView(chip, params)
            bubble = chip
            bubbleParams = params
        } catch (error: Exception) {
            Log.e(TAG, "Unable to attach floating control window", error)
            Toast.makeText(this, "Floating control could not attach: ${error.javaClass.simpleName}", Toast.LENGTH_LONG).show()
            bubble = null
            bubbleParams = null
            overlayAttached = false
            val reason = "Floating control could not attach: ${error.javaClass.simpleName}: ${error.message ?: "no details"}"
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean("overlay_enabled", false).putString(KEY_LAST_ERROR, reason).apply()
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
                        try {
                            wm?.updateViewLayout(view, params)
                        } catch (error: Exception) {
                            Log.e(TAG, "Floating control drag update failed", error)
                            Toast.makeText(this@OverlayControlService, "Floating control move failed: ${error.javaClass.simpleName}", Toast.LENGTH_SHORT).show()
                        }
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        snapBubbleToNearestEdge(view, params)
                    } else {
                        view.performClick()
                        toggleMenu()
                    }
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                        .putInt("overlay_x", params.x).putInt("overlay_y", params.y).apply()
                    return true
                }
            }
            return false
        }
    }

    /** Keep the chat-head style control docked to a screen edge after a drag. */
    private fun snapBubbleToNearestEdge(view: View, params: WindowManager.LayoutParams) {
        val maxX = (resources.displayMetrics.widthPixels - view.width).coerceAtLeast(0)
        val targetX = if (params.x + view.width / 2 < resources.displayMetrics.widthPixels / 2) 0 else maxX
        val animator = ValueAnimator.ofInt(params.x, targetX).apply {
            duration = 180L
            interpolator = DecelerateInterpolator()
            addUpdateListener { animation ->
                params.x = animation.animatedValue as Int
                try {
                    wm?.updateViewLayout(view, params)
                } catch (error: Exception) {
                    Log.e(TAG, "Floating control edge docking failed", error)
                    cancel()
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                        .putInt("overlay_x", params.x).putInt("overlay_y", params.y).apply()
                }
            })
        }
        animator.start()
    }

    private var menuPageOne: LinearLayout? = null
    private var menuPageTwo: LinearLayout? = null
    private var menuPageIndicator: TextView? = null
    private var menuPrevious: TextView? = null
    private var menuNext: TextView? = null

    private fun toggleMenu() {
        if (popup?.isShowing == true) {
            popup?.dismiss()
            return
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(13), dp(12), dp(13), dp(12))
            background = rounded(0xFF17130C.toInt(), GOLD, 19)
            elevation = dp(18).toFloat()
        }
        val title = TextView(this).apply {
            text = "POVERTY KILLER REMOTE"
            textSize = 14f
            letterSpacing = .06f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setTextColor(0xFFFFE7B5.toInt())
            gravity = Gravity.CENTER
        }
        val subtitle = TextView(this).apply {
            text = "MT5 CONTROL · PAGE 1 OF 2"
            textSize = 9f
            letterSpacing = .10f
            setTextColor(0xFFC3A56A.toInt())
            gravity = Gravity.CENTER
            setPadding(0, dp(3), 0, dp(9))
        }
        statusText = TextView(this).apply {
            textSize = 9f
            gravity = Gravity.CENTER
            setTextColor(0xFFD8C49B.toInt())
            setPadding(0, 0, 0, dp(7))
        }
        aiIndicator = indicatorText()
        robotIndicator = indicatorText()
        root.addView(title, LinearLayout.LayoutParams(-1, dp(24)))
        root.addView(subtitle, LinearLayout.LayoutParams(-1, dp(22)))
        root.addView(statusText)
        root.addView(aiIndicator)
        root.addView(robotIndicator, LinearLayout.LayoutParams(-1, dp(22)).apply { bottomMargin = dp(8) })

        val pages = object : FrameLayout(this) {
            private var downX = 0f
            private var downY = 0f
            private var horizontalSwipe = false
            override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.x
                        downY = event.y
                        horizontalSwipe = false
                        return false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.x - downX
                        val dy = event.y - downY
                        if (kotlin.math.abs(dx) > dp(48) && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.25f) {
                            horizontalSwipe = true
                            return true
                        }
                    }
                }
                return false
            }
            override fun onTouchEvent(event: MotionEvent): Boolean {
                if (event.actionMasked == MotionEvent.ACTION_UP && horizontalSwipe) {
                    showMenuPage(if (event.x - downX < 0) 1 else 0)
                    horizontalSwipe = false
                    return true
                }
                if (event.actionMasked == MotionEvent.ACTION_CANCEL) horizontalSwipe = false
                return horizontalSwipe
            }
        }.apply {
            minimumHeight = dp(174)
            isFocusable = false
        }
        val first = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.VISIBLE
        }
        val second = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        menuPageOne = first
        menuPageTwo = second

        fun addGridButton(page: LinearLayout, label: String, fill: Int, ink: Int, action: () -> Unit): TextView {
            val button = menuButton(label, fill, ink, action).apply {
                textSize = 10f
                minHeight = dp(48)
                maxLines = 2
                setPadding(dp(4), dp(4), dp(4), dp(4))
            }
            val row = page.getChildAt(page.childCount - 1) as? LinearLayout
            if (row == null || row.childCount >= 2) {
                val newRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    weightSum = 2f
                }
                page.addView(newRow, LinearLayout.LayoutParams(-1, dp(51)).apply { bottomMargin = dp(6) })
                newRow.addView(button, LinearLayout.LayoutParams(0, -1, 1f).apply { rightMargin = dp(4) })
            } else {
                row.addView(button, LinearLayout.LayoutParams(0, -1, 1f).apply { leftMargin = dp(4) })
            }
            return button
        }

        startButton = addGridButton(first, "▶  START ROBOT", 0xFF26351F.toInt(), 0xFFC9F0B2.toInt()) {
            GeminiRobotActivityLog.record("IN", "REMOTE BUTTON", "START ROBOT tapped.")
            startRobotGeminiSession()
            updateMenuState()
        }
        stopButton = addGridButton(first, "Ⅱ  PAUSE", 0xFF351414.toInt(), 0xFFFFB7B7.toInt()) {
            stopSession()
            updateMenuState()
        }
        addGridButton(first, "◎  CAPTURE NOW", 0xFF202A32.toInt(), 0xFFB9DDF5.toInt()) {
            if (!Mt5VisionCaptureService.hasProjectionSession()) {
                GeminiRobotActivityLog.record("FAILED", "CAPTURE NOW", "No Android screen-capture session is active.")
                Toast.makeText(this, "Start screen capture first.", Toast.LENGTH_LONG).show()
            } else {
                Mt5VisionCaptureService.requestImmediateCapture()
                GeminiRobotActivityLog.record("IN", "CAPTURE NOW", "Immediate fresh MT5 screen observation requested.")
                Toast.makeText(this, "Fresh screen capture requested.", Toast.LENGTH_SHORT).show()
            }
        }
        addGridButton(first, "✦  CHAT GEMINI", 0xFF20251C.toInt(), 0xFFFFE7B5.toInt()) {
            popup?.dismiss()
            showGuidanceChat()
        }
        addGridButton(first, "▤  JOURNAL", 0xFF252017.toInt(), 0xFFF4D694.toInt()) {
            popup?.dismiss()
            showActivityMonitor()
        }
        addGridButton(first, "MORE  ›", 0xFF493515.toInt(), 0xFFFFE7B5.toInt()) {
            showMenuPage(1)
        }

        addGridButton(second, "◉  BOSS STATE", 0xFF202A32.toInt(), 0xFFB9DDF5.toInt()) {
            showBossStatePopup()
        }
        addGridButton(second, "BUY  TEST", 0xFF26351F.toInt(), 0xFFC9F0B2.toInt()) {
            queueOverlayTestAction("BUY")
        }
        addGridButton(second, "SELL  TEST", 0xFF26351F.toInt(), 0xFFC9F0B2.toInt()) {
            queueOverlayTestAction("SELL")
        }
        addGridButton(second, "CLOSE  TEST", 0xFF351414.toInt(), 0xFFFFB7B7.toInt()) {
            queueOverlayTestAction("CLOSE")
        }
        addGridButton(second, "⚙  SETTINGS", 0xFF252017.toInt(), 0xFFF4D694.toInt()) {
            popup?.dismiss()
            startActivity(Intent(this, com.povertykiller.app.MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }
        addGridButton(second, "‹  BACK", 0xFF493515.toInt(), 0xFFFFE7B5.toInt()) {
            showMenuPage(0)
        }

        pages.addView(first, FrameLayout.LayoutParams(-1, -2))
        pages.addView(second, FrameLayout.LayoutParams(-1, -2))
        root.addView(pages, LinearLayout.LayoutParams(-1, dp(174)))

        observingButton = menuButton(
            if (ObservingTradingProcessOverlay.isRunning(applicationContext)) "◉  OBSERVING TRADING PROCESS · STOP"
            else "◉  OBSERVING TRADING PROCESS · START",
            0xFF202A32.toInt(), 0xFFFFE7B5.toInt()
        ) {
            val wasRunning = ObservingTradingProcessOverlay.isRunning(applicationContext)
            val started = ObservingTradingProcessOverlay.toggle(applicationContext)
            val runningNow = ObservingTradingProcessOverlay.isRunning(applicationContext)
            GeminiRobotActivityLog.record(
                if (runningNow) "IN" else if (wasRunning) "OUT" else "FAILED",
                "OBSERVING TRADING PROCESS",
                if (runningNow) "Owner started the display-only Stage A observing overlay."
                else if (wasRunning) "Owner stopped the display-only observing overlay."
                else "Observing overlay failed to attach; owner state remains stopped."
            )
            observingButton?.text = if (runningNow) "◉  OBSERVING TRADING PROCESS · STOP"
                else "◉  OBSERVING TRADING PROCESS · START"
            if (!wasRunning && !started) {
                Toast.makeText(this, "Observing overlay could not start. Check overlay permission.", Toast.LENGTH_LONG).show()
            }
        }
        root.addView(observingButton, LinearLayout.LayoutParams(-1, dp(40)).apply { topMargin = dp(7) })

        val navigation = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(5), 0, 0)
        }
        menuPrevious = menuButton("‹", 0xFF29231A.toInt(), 0xFFFFE7B5.toInt()) { showMenuPage(0) }
        menuPageIndicator = TextView(this).apply {
            text = "●   ○"
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(0xFFFFD77B.toInt())
            isClickable = true
            setOnClickListener { showMenuPage(if (menuPageTwo?.visibility == View.VISIBLE) 0 else 1) }
        }
        menuNext = menuButton("›", 0xFF29231A.toInt(), 0xFFFFE7B5.toInt()) { showMenuPage(1) }
        navigation.addView(menuPrevious, LinearLayout.LayoutParams(dp(48), dp(36)))
        navigation.addView(menuPageIndicator, LinearLayout.LayoutParams(0, dp(36), 1f))
        navigation.addView(menuNext, LinearLayout.LayoutParams(dp(48), dp(36)))
        root.addView(navigation, LinearLayout.LayoutParams(-1, dp(41)))

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = true
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(root, android.view.ViewGroup.LayoutParams(-1, -2))
        }
        val width = min(dp(350), resources.displayMetrics.widthPixels - dp(20)).coerceAtLeast(dp(220))
        val height = min(dp(390), (resources.displayMetrics.heightPixels * 0.72f).toInt()).coerceAtLeast(dp(300))
        val window = PopupWindow(scroll, width, height, true).apply {
            setBackgroundDrawable(rounded(0xFF17130C.toInt(), GOLD, 19))
            isOutsideTouchable = true
            isFocusable = true
            isTouchable = true
            setClippingEnabled(true)
            if (Build.VERSION.SDK_INT >= 23) setWindowLayoutType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            setOnDismissListener {
                handler.removeCallbacks(refresh)
                popup = null
                startButton = null
                stopButton = null
                voiceButton = null
                statusText = null
                aiIndicator = null
                robotIndicator = null
                menuPageOne = null
                menuPageTwo = null
                menuPageIndicator = null
                menuPrevious = null
                menuNext = null
            }
        }
        popup = window
        updateMenuState()
        val metrics = resources.displayMetrics
        val anchor = bubbleParams
        val anchorX = anchor?.x ?: dp(12)
        val anchorY = anchor?.y ?: dp(170)
        val popupX = (anchorX + dp(62) - width).coerceIn(dp(6), (metrics.widthPixels - width - dp(6)).coerceAtLeast(dp(6)))
        val popupY = (anchorY - height + dp(66)).coerceIn(dp(26), (metrics.heightPixels - height - dp(30)).coerceAtLeast(dp(26)))
        try {
            val anchorView = bubble
            if (anchorView == null || !anchorView.isAttachedToWindow) throw IllegalStateException("Floating remote is not attached to the screen")
            window.showAtLocation(anchorView, Gravity.TOP or Gravity.START, popupX, popupY)
            if (!window.isShowing) throw IllegalStateException("Remote control panel did not become visible")
            handler.postDelayed(refresh, 900)
            GeminiRobotActivityLog.record("IN", "REMOTE PANEL OPENED", "AssistiveTouch-style two-page control panel opened.")
        } catch (error: Exception) {
            Log.e(TAG, "Unable to show floating control centre", error)
            try { window.dismiss() } catch (_: Exception) { }
            if (popup === window) popup = null
            GeminiRobotActivityLog.record("FAILED", "REMOTE PANEL OPEN", error.message ?: error.javaClass.simpleName)
            Toast.makeText(this, "Control centre could not open: ${error.javaClass.simpleName}", Toast.LENGTH_LONG).show()
        }
    }

    private fun showMenuPage(page: Int) {
        val selected = if (page <= 0) 0 else 1
        menuPageOne?.visibility = if (selected == 0) View.VISIBLE else View.GONE
        menuPageTwo?.visibility = if (selected == 1) View.VISIBLE else View.GONE
        menuPageIndicator?.text = if (selected == 0) "●   ○" else "○   ●"
        menuPrevious?.isEnabled = selected == 1
        menuNext?.isEnabled = selected == 0
        menuPrevious?.alpha = if (selected == 1) 1f else 0.35f
        menuNext?.alpha = if (selected == 0) 1f else 0.35f
        GeminiRobotActivityLog.record("IN", "REMOTE PAGE", "Control panel page ${selected + 1} selected.")
    }

    private fun queueOverlayTestAction(action: String) {
        val state = PovertyKillerRuntimeStatus.snapshot()
        if (!state.captureActive || !RobotBackgroundService.isRunning() ||
            !Mt5RobotAccessibilityService.isConnected() ||
            Mt5RobotAccessibilityService.activePackage() != RobotInstructionRouter.MT5_PACKAGE ||
            !state.visionReady) {
            val reason = "Test $action blocked: start Robot and capture, keep MT5 foreground, and wait for fresh accepted Gemini chart verification."
            GeminiRobotActivityLog.record("FAILED", "REMOTE TEST $action", reason)
            Toast.makeText(this, reason, Toast.LENGTH_LONG).show()
            return
        }
        if (GeminiGuidanceMemory(applicationContext).readPendingGuidanceTask() != null) {
            Toast.makeText(this, "Another Robot action is still active. Wait for it to finish.", Toast.LENGTH_LONG).show()
            return
        }
        val detail = when (action) {
            "BUY" -> "Open exactly one EURUSD BUY using only the lot size already configured in the visible MT5 ticket. Do not invent volume or SL/TP. Verify the resulting position from a later fresh screenshot."
            "SELL" -> "Open exactly one EURUSD SELL using only the lot size already configured in the visible MT5 ticket. Do not invent volume or SL/TP. Verify the resulting position from a later fresh screenshot."
            else -> "Close only one clearly identified EURUSD position if exactly one matching open position is visible. If none or multiple are visible, WAIT and report NEEDS_USER. Verify CLOSED from a later fresh screenshot."
        }
        val payload = JSONObject().put("action", action).put("symbol", "EURUSD")
            .put("ticket", "").put("require_sl_tp", false)
            .put("instruction", "OWNER-REQUESTED SINGLE MT5 TEST ACTION. $detail One visible action per fresh screenshot. A gesture is not proof; require later visual verification.")
        try {
            val task = GeminiGuidanceMemory(applicationContext).saveGuidanceTask(payload.toString(), "EXECUTE_ORDER", 1800000L)
            GeminiRobotActivityLog.record("OUT", "REMOTE TEST $action QUEUED", "Single visual MT5 action queued; task=${task.id}.")
            Mt5VisionCaptureService.requestImmediateCapture()
            Toast.makeText(this, "TEST $action queued. Waiting for MT5 visual verification.", Toast.LENGTH_LONG).show()
        } catch (error: Exception) {
            GeminiRobotActivityLog.record("FAILED", "REMOTE TEST $action", error.message ?: error.javaClass.simpleName)
            Toast.makeText(this, "TEST $action could not be queued.", Toast.LENGTH_LONG).show()
        }
    }

    private fun showBossStatePopup() {
        val state = PovertyKillerRuntimeStatus.snapshot()
        val body = listOf(
            "SCREEN CAPTURE: ${if (state.captureActive) "ACTIVE" else "STOPPED"}",
            "ROBOT: ${if (state.robotRunning) "RUNNING" else "PAUSED"}",
            "GEMINI VISION: ${if (state.visionReady) "READY" else "WAITING"}",
            "CHART: ${state.symbol.ifBlank { "NOT VERIFIED" }} ${state.timeframe}",
            "MT5 ACCESSIBILITY: ${if (Mt5RobotAccessibilityService.isConnected()) "CONNECTED" else "NOT CONNECTED"}",
            "",
            state.aiMessage
        ).joinToString("\n")
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(12))
            background = rounded(0xFF10151B.toInt(), GOLD, 18)
        }
        val heading = TextView(this).apply {
            text = "BOSS STATE"
            textSize = 14f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setTextColor(0xFFFFE7B5.toInt())
        }
        val details = TextView(this).apply {
            text = body
            textSize = 11f
            setTextColor(0xFFE0E7EF.toInt())
            setPadding(0, dp(10), 0, dp(12))
        }
        val close = menuButton("CLOSE", 0xFF29231A.toInt(), 0xFFFFE7B5.toInt()) { ownerPopup?.dismiss() }
        root.addView(heading)
        root.addView(details)
        root.addView(close, LinearLayout.LayoutParams(-1, dp(38)))
        val window = PopupWindow(root, min(dp(330), resources.displayMetrics.widthPixels - dp(20)), -2, true).apply {
            isFocusable = true
            isTouchable = true
            isOutsideTouchable = true
            setBackgroundDrawable(rounded(0xFF10151B.toInt(), GOLD, 18))
            if (Build.VERSION.SDK_INT >= 23) setWindowLayoutType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            setOnDismissListener { ownerPopup = null }
        }
        ownerPopup = window
        showPopupSafely(window, Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, dp(50), "Boss state")
    }

    private fun updateMenuState() {
        val state = PovertyKillerRuntimeStatus.snapshot()
        val active = state.captureActive
        val mindset = GeminiGuidanceMemory(applicationContext).readApprovedMindset()
        val latestCommand = RobotExecutionLedger(applicationContext).latest()
        startButton?.isEnabled = !state.robotRunning
        startButton?.alpha = if (state.robotRunning) 0.45f else 1f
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
        observingButton?.text = if (ObservingTradingProcessOverlay.isRunning(applicationContext))
            "◉  OBSERVING TRADING PROCESS · STOP"
        else "◉  OBSERVING TRADING PROCESS · START"
    }

    private var demoTestPopup: PopupWindow? = null

    /** TEST TRADING is a single-tap command; the controller runs all verified stages. */
    private fun showDemoPressTest() {
        startDemoTradingTest()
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
        val window = PopupWindow(root, width, height, true).apply {
            isFocusable = true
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
        if (showPopupSafely(window, Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, dp(42), "Activity monitor")) {
            handler.post(monitorRefresh)
        }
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
        val ownerScroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = true
            addView(root, android.view.ViewGroup.LayoutParams(-1, -2))
        }
        val window = PopupWindow(ownerScroll, width, height, false).apply {
            isFocusable = true
            isTouchable = true
            isOutsideTouchable = false
            setBackgroundDrawable(rounded(0xFF10151B.toInt(), GOLD, 18))
            setClippingEnabled(true)
            if (Build.VERSION.SDK_INT >= 23) setWindowLayoutType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            setOnDismissListener { ownerPopup = null }
        }
        ownerPopup = window
        showPopupSafely(window, Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, dp(42), "Owner instruction")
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
        if (showPopupSafely(window, Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, dp(42), "Gemini conversation")) {
            guidanceInput?.requestFocus()
        }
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
        startService(Intent(this, RobotBackgroundService::class.java).setAction(RobotBackgroundService.ACTION_PAUSE))
        GeminiRobotActivityLog.record("IN", "ROBOT + GEMINI PAUSED", "Owner paused screen observation and Robot. Both services remain alive for one-tap resume; Android screen-capture permission is retained.")
        updateMenuState()
    }

    private fun startScreenSession() {
        if (!Mt5VisionCaptureService.hasProjectionSession()) {
            openAppForStart()
            return
        }
        GeminiAutoMode.setEnabled(applicationContext, true)
        try {
            startService(Intent(this, Mt5VisionCaptureService::class.java).setAction(Mt5VisionCaptureService.ACTION_RESUME))
            val robotIntent = Intent(this, RobotBackgroundService::class.java).setAction(RobotBackgroundService.ACTION_RESUME)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(robotIntent) else startService(robotIntent)
        } catch (error: Exception) {
            GeminiAutoMode.setEnabled(applicationContext, false)
            GeminiRobotActivityLog.record("FAILED", "SCREEN SESSION START", error.message ?: error.javaClass.simpleName)
        }
        popup?.dismiss()
        updateMenuState()
    }

    private fun startRobotGeminiSession() {
        if (!Mt5VisionCaptureService.hasProjectionSession()) {
            openAppForStart()
            return
        }
        GeminiAutoMode.setEnabled(applicationContext, true)
        try {
            startService(Intent(this, Mt5VisionCaptureService::class.java).setAction(Mt5VisionCaptureService.ACTION_RESUME))
            val robotIntent = Intent(this, RobotBackgroundService::class.java).setAction(RobotBackgroundService.ACTION_RESUME)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(robotIntent) else startService(robotIntent)
            GeminiRobotActivityLog.record("IN", "ROBOT + GEMINI START", "Owner resumed the existing screen-capture session and started Robot.")
        } catch (error: Exception) {
            GeminiAutoMode.setEnabled(applicationContext, false)
            GeminiRobotActivityLog.record("FAILED", "ROBOT + GEMINI START", error.message ?: error.javaClass.simpleName)
        }
        popup?.dismiss()
        updateMenuState()
    }

    private fun startDemoTradingTest() {
        DemoTradingTestEngine.start(applicationContext)
    }

    override fun onDestroy() {
        overlayAttached = false
        if (activeInstance === this) activeInstance = null
        handler.removeCallbacksAndMessages(null)
        try { monitorPopup?.dismiss() } catch (_: Exception) { }
        try { guidancePopup?.dismiss() } catch (_: Exception) { }
        try { ownerPopup?.dismiss() } catch (_: Exception) { }
        try { demoTestPopup?.dismiss() } catch (_: Exception) { }
        try { popup?.dismiss() } catch (_: Exception) { }
        guidanceExecutor.shutdownNow()
        handler.removeCallbacksAndMessages(null)
        try { bubble?.let { view ->
            if (view.isAttachedToWindow) wm?.removeViewImmediate(view)
        } } catch (_: Exception) { }
        monitorPopup = null
        monitorText = null
        guidancePopup = null
        ownerPopup = null
        demoTestPopup = null
        popup = null
        bubble = null
        bubbleParams = null
        wm = null
        panelTemporarilyHidden = false
        activityMonitorVisible = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            val reason = "Android Display over other apps permission is OFF. Enable it for Poverty Killer, then return to the app."
            overlayAttached = false
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean("overlay_enabled", false).putString(KEY_LAST_ERROR, reason).apply()
            Log.e(TAG, reason)
            stopSelf(startId)
            return START_NOT_STICKY
        }

        // Attach after the service is promoted, then verify after WindowManager has
        // completed the attach/layout pass. Do not reject a valid window too early.
        handler.post {
            if (bubble?.isAttachedToWindow != true) showBubble()
            handler.postDelayed({
                try {
                    val attached = bubble?.isAttachedToWindow == true && wm != null
                    overlayAttached = attached
                    if (attached) {
                        overlayAttached = true
                        activeInstance = this
                        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                            .putBoolean("overlay_enabled", true).putString(KEY_LAST_ERROR, "").apply()
                        Log.i(TAG, "Square floating control attached and ready for touch input.")
                        ObservingTradingProcessOverlay.restoreIfRequested(applicationContext)
                    } else {
                        val reason = getSharedPreferences(PREFS, MODE_PRIVATE)
                            .getString(KEY_LAST_ERROR, null) ?: "Floating control window did not attach after the layout pass."
                        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                            .putBoolean("overlay_enabled", false).putString(KEY_LAST_ERROR, reason).apply()
                        Log.e(TAG, reason)
                        stopSelf(startId)
                    }
                } catch (error: Exception) {
                    overlayAttached = false
                    val reason = "Floating control attachment verification failed: ${error.javaClass.simpleName}: ${error.message ?: "no details"}"
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                        .putBoolean("overlay_enabled", false).putString(KEY_LAST_ERROR, reason).apply()
                    Log.e(TAG, reason, error)
                    stopSelf(startId)
                }
            }, 120L)
        }
        return START_STICKY
    }

    companion object {
        private const val TAG = "PkFloatingOverlay"
        private const val GOLD = 0xFFE0B65F.toInt()
        private const val PREFS = "poverty_killer_settings"
        private const val CHANNEL_ID = "pk_floating_control"
        private const val NOTIFICATION_ID = 4103
        private const val KEY_LAST_ERROR = "overlay_last_error"
        @Volatile private var activityMonitorVisible = false
        // Read by the WebView JavaScript bridge's background thread. Never inspect Android Views here.
        @Volatile private var overlayAttached = false
        @Volatile private var activeInstance: OverlayControlService? = null
        @JvmStatic fun isActivityMonitorVisible(): Boolean = activityMonitorVisible
        /** True only while the service owns an attached floating bubble window. */
        /** Thread-safe snapshot of the bubble attachment, updated only by the service lifecycle. */
        @JvmStatic fun isRunning(): Boolean = overlayAttached
        @JvmStatic fun lastError(context: android.content.Context): String =
            context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
                .getString(KEY_LAST_ERROR, "").orEmpty()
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
