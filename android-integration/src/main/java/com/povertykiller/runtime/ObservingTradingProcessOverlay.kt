package com.povertykiller.runtime

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import kotlin.math.max
import kotlin.math.min

/**
 * Stage A only: owner-controlled, transparent observing-window shell.
 * The large display window is NOT_TOUCHABLE. Only its drag bar, STOP control,
 * and resize grip are separate touchable windows, so MT5 receives all other taps.
 * No capture, recording, Gemini, journal, or trading APIs are invoked here.
 */
internal class ObservingTradingProcessOverlay private constructor(private val context: Context) {
    private val prefs = context.getSharedPreferences("poverty_killer_settings", Context.MODE_PRIVATE)
    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density = context.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()
    private val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

    private var display: View? = null
    private var dragBar: TextView? = null
    private var stopButton: TextView? = null
    private var resizeGrip: TextView? = null
    private var displayParams: WindowManager.LayoutParams? = null
    private var dragParams: WindowManager.LayoutParams? = null
    private var stopParams: WindowManager.LayoutParams? = null
    private var resizeParams: WindowManager.LayoutParams? = null
    private val handler = Handler(Looper.getMainLooper())
    private var running = false

    private fun params(width: Int, height: Int, x: Int, y: Int, touchable: Boolean) =
        WindowManager.LayoutParams(
            width, height, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                if (touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x
            this.y = y
        }

    fun start(): Boolean {
        if (running) return true
        val metrics = context.resources.displayMetrics
        val width = prefs.getInt(KEY_WIDTH, dp(350)).coerceIn(dp(260), max(dp(260), metrics.widthPixels - dp(12)))
        val height = prefs.getInt(KEY_HEIGHT, dp(190)).coerceIn(dp(145), max(dp(145), metrics.heightPixels - dp(90)))
        val x = prefs.getInt(KEY_X, dp(12)).coerceIn(0, max(0, metrics.widthPixels - width))
        val y = prefs.getInt(KEY_Y, dp(90)).coerceIn(dp(24), max(dp(24), metrics.heightPixels - height))
        try {
            displayParams = params(width, height, x, y, false)
            display = ObservingDisplay(context).also { wm.addView(it, displayParams) }
            dragBar = makeControl("OBSERVING PROCESS  ·  DRAG", 0xCC17130C.toInt()).also {
                dragParams = params(width - dp(58), dp(34), x, y, true)
                wm.addView(it, dragParams)
                it.setOnTouchListener(DragTouch())
            }
            stopButton = makeControl("STOP", 0xEE4A1717.toInt()).also {
                stopParams = params(dp(58), dp(34), x + width - dp(58), y, true)
                wm.addView(it, stopParams)
                it.setOnClickListener { stop() }
            }
            resizeGrip = makeControl("◢", 0xDD342912.toInt()).also {
                resizeParams = params(dp(36), dp(36), x + width - dp(36), y + height - dp(36), true)
                wm.addView(it, resizeParams)
                it.setOnTouchListener(ResizeTouch())
            }
            running = true
            prefs.edit().putBoolean(KEY_ENABLED, true).apply()
            handler.post(refresh)
            return true
        } catch (error: Exception) {
            removeWindows()
            prefs.edit().putBoolean(KEY_ENABLED, false).apply()
            android.util.Log.e(TAG, "Observing overlay Stage A attach failed", error)
            return false
        }
    }

    fun stop() {
        handler.removeCallbacksAndMessages(null)
        removeWindows()
        running = false
        prefs.edit().putBoolean(KEY_ENABLED, false).apply()
        active = null
    }

    private fun removeWindows() {
        listOf(resizeGrip, stopButton, dragBar, display).forEach { view ->
            try { if (view?.isAttachedToWindow == true) wm.removeViewImmediate(view) } catch (_: Exception) { }
        }
        resizeGrip = null
        stopButton = null
        dragBar = null
        display = null
        resizeParams = null
        stopParams = null
        dragParams = null
        displayParams = null
    }

    private fun makeControl(label: String, color: Int) = TextView(context).apply {
        text = label
        textSize = 9f
        gravity = Gravity.CENTER
        setTextColor(0xFFFFE7B5.toInt())
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        background = GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(8).toFloat()
            setStroke(dp(1), 0xFFE0B65F.toInt())
        }
        isClickable = true
        isFocusable = false
        elevation = dp(8).toFloat()
    }

    private fun saveGeometry() {
        val p = displayParams ?: return
        prefs.edit().putInt(KEY_X, p.x).putInt(KEY_Y, p.y)
            .putInt(KEY_WIDTH, p.width).putInt(KEY_HEIGHT, p.height).apply()
    }

    private fun updateControlPositions() {
        val p = displayParams ?: return
        dragParams?.let {
            it.x = p.x; it.y = p.y; it.width = max(dp(120), p.width - dp(58))
            try { dragBar?.let { v -> wm.updateViewLayout(v, it) } } catch (_: Exception) { }
        }
        stopParams?.let {
            it.x = p.x + p.width - dp(58); it.y = p.y
            try { stopButton?.let { v -> wm.updateViewLayout(v, it) } } catch (_: Exception) { }
        }
        resizeParams?.let {
            it.x = p.x + p.width - dp(36); it.y = p.y + p.height - dp(36)
            try { resizeGrip?.let { v -> wm.updateViewLayout(v, it) } } catch (_: Exception) { }
        }
    }

    private inner class DragTouch : View.OnTouchListener {
        private var rawX = 0f
        private var rawY = 0f
        private var startX = 0
        private var startY = 0
        override fun onTouch(view: View, event: MotionEvent): Boolean {
            val p = displayParams ?: return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { rawX = event.rawX; rawY = event.rawY; startX = p.x; startY = p.y; return true }
                MotionEvent.ACTION_MOVE -> {
                    val m = context.resources.displayMetrics
                    p.x = (startX + event.rawX - rawX).toInt().coerceIn(0, max(0, m.widthPixels - p.width))
                    p.y = (startY + event.rawY - rawY).toInt().coerceIn(dp(24), max(dp(24), m.heightPixels - p.height))
                    try { display?.let { wm.updateViewLayout(it, p) } } catch (_: Exception) { }
                    updateControlPositions()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { saveGeometry(); return true }
            }
            return true
        }
    }

    private inner class ResizeTouch : View.OnTouchListener {
        private var rawX = 0f
        private var rawY = 0f
        private var startW = 0
        private var startH = 0
        override fun onTouch(view: View, event: MotionEvent): Boolean {
            val p = displayParams ?: return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { rawX = event.rawX; rawY = event.rawY; startW = p.width; startH = p.height; return true }
                MotionEvent.ACTION_MOVE -> {
                    val m = context.resources.displayMetrics
                    p.width = (startW + event.rawX - rawX).toInt().coerceIn(dp(260), max(dp(260), m.widthPixels - p.x))
                    p.height = (startH + event.rawY - rawY).toInt().coerceIn(dp(145), max(dp(145), m.heightPixels - p.y))
                    try { display?.let { wm.updateViewLayout(it, p) } } catch (_: Exception) { }
                    updateControlPositions()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { saveGeometry(); return true }
            }
            return true
        }
    }

    private val refresh = object : Runnable {
        override fun run() {
            (display as? ObservingDisplay)?.invalidate()
            if (running) handler.postDelayed(this, 1000L)
        }
    }

    private inner class ObservingDisplay(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            paint.style = Paint.Style.FILL
            paint.color = 0x55303942
            canvas.drawRoundRect(0f, 0f, w, h, dp(10).toFloat(), dp(10).toFloat(), paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(1).toFloat()
            paint.color = 0xDDE0B65F.toInt()
            canvas.drawRoundRect(0f, 0f, w, h, dp(10).toFloat(), dp(10).toFloat(), paint)
            val split = w * 0.56f
            paint.color = 0x88E0B65F.toInt()
            canvas.drawLine(split, dp(40).toFloat(), split, h - dp(8), paint)
            paint.style = Paint.Style.FILL
            paint.color = 0xFFFFE7B5.toInt()
            paint.typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            paint.textSize = dp(10).toFloat()
            canvas.drawText("CHART COPY · STAGE A", dp(10).toFloat(), dp(51).toFloat(), paint)
            canvas.drawText("OBSERVATION · STAGE A", split + dp(9), dp(51).toFloat(), paint)
            paint.color = 0xFFDAE1E8.toInt()
            paint.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            paint.textSize = dp(9).toFloat()
            val mt5 = Mt5RobotAccessibilityService.activePackage() == RobotInstructionRouter.MT5_PACKAGE
            val chartStatus = if (mt5) "MT5 OPEN · LIVE CHART NOT YET CONNECTED" else "NO MT5 CHART · WAITING FOR MT5"
            canvas.drawText(chartStatus, dp(10).toFloat(), dp(73).toFloat(), paint)
            canvas.drawText("No candles or patterns are invented.", dp(10).toFloat(), dp(91).toFloat(), paint)
            canvas.drawText("Gemini/journal connection comes in Stage B.", split + dp(9), dp(73).toFloat(), paint)
            canvas.drawText("This window only displays; it cannot trade.", split + dp(9), dp(91).toFloat(), paint)
            paint.color = 0xFFFFD77B.toInt()
            paint.textSize = dp(8).toFloat()
            canvas.drawText("DRAG TOP BAR  ·  RESIZE LOWER-RIGHT CORNER  ·  STOP TOP-RIGHT", dp(10).toFloat(), h - dp(12).toFloat(), paint)
        }
    }

    companion object {
        private const val TAG = "PkObservingOverlay"
        private const val KEY_ENABLED = "observing_process_overlay_enabled"
        private const val KEY_X = "observing_process_overlay_x"
        private const val KEY_Y = "observing_process_overlay_y"
        private const val KEY_WIDTH = "observing_process_overlay_width"
        private const val KEY_HEIGHT = "observing_process_overlay_height"
        @Volatile private var active: ObservingTradingProcessOverlay? = null

        @JvmStatic fun isRunning(context: Context): Boolean =
            active?.running == true || context.getSharedPreferences("poverty_killer_settings", Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

        @JvmStatic fun toggle(context: Context): Boolean {
            val current = active
            if (current?.running == true) { current.stop(); return false }
            val overlay = ObservingTradingProcessOverlay(context.applicationContext)
            active = overlay
            return overlay.start()
        }

        @JvmStatic fun restoreIfRequested(context: Context) {
            val prefs = context.getSharedPreferences("poverty_killer_settings", Context.MODE_PRIVATE)
            if (!prefs.getBoolean(KEY_ENABLED, false)) return
            if (active?.running == true) return
            val overlay = ObservingTradingProcessOverlay(context.applicationContext)
            active = overlay
            if (!overlay.start()) active = null
        }
    }
}
