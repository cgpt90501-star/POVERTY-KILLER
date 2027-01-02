package com.povertykiller.runtime

import android.content.Context
import android.graphics.Canvas
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.RectF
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
import org.json.JSONObject
import android.widget.TextView
import kotlin.math.max
import kotlin.math.min

/**
 * Owner-controlled observing window. It displays the latest approved MT5 frame and
 * Gemini's structured chart interpretation. The display is NOT_TOUCHABLE; controls remain separate.
 */
/** Actual delivery and scheduling timestamps for the single-screenshot Gemini loop. */
object GeminiCaptureTiming {
    @Volatile private var lastScreenshotReceivedAtEpochMs: Long = 0L
    @Volatile private var nextScreenshotRequestedAtEpochMs: Long = 0L

    fun markScreenshotReceived(atEpochMs: Long) {
        if (atEpochMs > 0L) lastScreenshotReceivedAtEpochMs = atEpochMs
    }

    fun markNextScreenshotRequested(delayMs: Long, nowEpochMs: Long = System.currentTimeMillis()) {
        nextScreenshotRequestedAtEpochMs = nowEpochMs + delayMs.coerceIn(1_000L, 300_000L)
    }

    fun snapshot(): Pair<Long, Long> =
        lastScreenshotReceivedAtEpochMs to nextScreenshotRequestedAtEpochMs

    fun clear() {
        lastScreenshotReceivedAtEpochMs = 0L
        nextScreenshotRequestedAtEpochMs = 0L
    }
}

/** Latest evidence-backed chart interpretation for the passive observation window. */
object ChartAnalysisSnapshot {
    @Volatile private var value: JSONObject = JSONObject()
    fun update(parsed: JSONObject) {
        value = JSONObject()
            .put("decision", parsed.optString("decision", "WAIT"))
            .put("signal_status", parsed.optString("signal_status", parsed.optString("decision", "WAIT")))
            .put("symbol", parsed.optString("symbol", "").take(24))
            .put("timeframe", parsed.optString("timeframe", "").take(12))
            .put("market_context", parsed.optString("market_context", "Not confirmed").take(160))
            .put("plan", parsed.optString("plan", "Not confirmed").take(160))
            .put("current_price", parsed.optString("current_price", "NOT READABLE").take(64))
            .put("spread_summary", parsed.optString("spread_summary", "NOT READABLE").take(64))
            .put("trend_structure", parsed.optString("trend_structure", "Unclear"))
            .put("structure_events", parsed.optString("structure_events", "Not confirmed").take(180))
            .put("candle_patterns", parsed.optString("candle_patterns", "Not confirmed").take(160))
            .put("momentum_summary", parsed.optString("momentum_summary", "Not readable").take(160))
            .put("liquidity_sweeps", parsed.optString("liquidity_sweeps", "Not confirmed").take(160))
            .put("key_price_levels", parsed.optString("key_price_levels", "Not confirmed").take(180))
            .put("swing_highs", parsed.optString("swing_highs", "Not confirmed"))
            .put("swing_lows", parsed.optString("swing_lows", "Not confirmed"))
            .put("support_levels", parsed.optString("support_levels", "Not confirmed"))
            .put("resistance_levels", parsed.optString("resistance_levels", "Not confirmed"))
            .put("ema_summary", parsed.optString("ema_summary", "Not readable"))
            .put("rsi_summary", parsed.optString("rsi_summary", "Not readable"))
            .put("entry_level", parsed.optString("entry_level", ""))
            .put("stop_loss_level", parsed.optString("stop_loss_level", ""))
            .put("take_profit_level", parsed.optString("take_profit_level", ""))
            .put("chart_readability", parsed.optString("chart_readability", "UNKNOWN"))
            .put("chart_annotations", sanitizeAnnotations(parsed.optJSONArray("chart_annotations")))
            .put("next_capture_delay_ms", parsed.optLong("next_capture_delay_ms", 120_000L).coerceIn(1_000L, 300_000L))
            .put("updated_at_epoch_ms", System.currentTimeMillis())
    }
    fun latest(nowEpochMs: Long = System.currentTimeMillis()): JSONObject {
        val snapshot = JSONObject(value.toString())
        val updatedAt = snapshot.optLong("updated_at_epoch_ms", 0L)
        val age = nowEpochMs - updatedAt
        if (updatedAt <= 0L || age < 0L) {
            return JSONObject()
                .put("decision", "WAIT")
                .put("signal_status", "WAIT · NO FRESH ANALYSIS")
                .put("symbol", "")
                .put("timeframe", "")
                .put("market_context", "Not confirmed")
                .put("plan", "Not confirmed")
                .put("current_price", "NOT READABLE")
                .put("spread_summary", "NOT READABLE")
                .put("trend_structure", "Awaiting fresh MT5 analysis")
                .put("structure_events", "Not confirmed")
                .put("candle_patterns", "Not confirmed")
                .put("momentum_summary", "Not readable")
                .put("liquidity_sweeps", "Not confirmed")
                .put("key_price_levels", "Not confirmed")
                .put("swing_highs", "Not confirmed")
                .put("swing_lows", "Not confirmed")
                .put("support_levels", "Not confirmed")
                .put("resistance_levels", "Not confirmed")
                .put("ema_summary", "Awaiting fresh values")
                .put("rsi_summary", "Awaiting fresh values")
                .put("entry_level", "")
                .put("stop_loss_level", "")
                .put("take_profit_level", "")
                .put("chart_readability", "UNKNOWN")
                .put("chart_annotations", org.json.JSONArray())
                .put("analysis_fresh", false)
                .put("updated_at_epoch_ms", updatedAt)
        }
        // Keep the last validated annotation set visible while Gemini is waiting for
        // its chosen next observation. The market panel still marks it as stale.
        val expectedInterval = snapshot.optLong("next_capture_delay_ms", 120_000L).coerceIn(1_000L, 300_000L)
        return snapshot.put("analysis_fresh", age <= expectedInterval + ANALYSIS_GRACE_MS)
    }

    private const val ANALYSIS_GRACE_MS = 20_000L

    private fun sanitizeAnnotations(raw: org.json.JSONArray?): org.json.JSONArray {
        val safe = org.json.JSONArray()
        if (raw == null) return safe
        for (index in 0 until minOf(raw.length(), 16)) {
            val item = raw.optJSONObject(index) ?: continue
            val kind = item.optString("kind").uppercase()
            if (kind !in setOf("HORIZONTAL_LINE", "TREND_LINE", "MARKER", "LABEL")) continue
            val x1 = item.optDouble("x1", Double.NaN)
            val y1 = item.optDouble("y1", Double.NaN)
            val x2 = item.optDouble("x2", Double.NaN)
            val y2 = item.optDouble("y2", Double.NaN)
            if (!x1.isFinite() || !y1.isFinite() || x1 !in 0.0..1.0 || y1 !in 0.0..1.0) continue
            if (kind == "TREND_LINE" && (!x2.isFinite() || !y2.isFinite() || x2 !in 0.0..1.0 || y2 !in 0.0..1.0)) continue
            safe.put(JSONObject().put("kind", kind).put("x1", x1).put("y1", y1)
                .put("x2", if (x2.isFinite()) x2 else x1).put("y2", if (y2.isFinite()) y2 else y1)
                .put("label", item.optString("label").take(32))
                .put("direction", item.optString("direction").uppercase().take(8))
                .put("price_level", item.optString("price_level", "NONE").take(32))
                .put("candle_time_epoch_ms", item.optLong("candle_time_epoch_ms", 0L)))
        }
        return safe
    }
}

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
    private var marketScroll: android.widget.ScrollView? = null
    private var marketText: TextView? = null
    private var marketParams: WindowManager.LayoutParams? = null
    private var lastMarketText = ""
    private val marketHistory = java.util.ArrayDeque<String>()
    private var lastRecordedAnalysisAt = 0L
    private var lastHistoryStatus = ""
    private var displayParams: WindowManager.LayoutParams? = null
    private var dragParams: WindowManager.LayoutParams? = null
    private var stopParams: WindowManager.LayoutParams? = null
    private var resizeParams: WindowManager.LayoutParams? = null
    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var cachedFrame: Bitmap? = null
    private var cachedFrameAt = 0L

    private fun params(width: Int, height: Int, x: Int, y: Int, touchable: Boolean) =
        WindowManager.LayoutParams(
            width, height, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_SECURE or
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
        if (prefs.getInt(KEY_LAYOUT_VERSION, 0) < 2) {
            prefs.edit().putInt(KEY_WIDTH, metrics.widthPixels - dp(12))
                .putInt(KEY_HEIGHT, dp(300)).putInt(KEY_LAYOUT_VERSION, 2).apply()
        }
        val width = prefs.getInt(KEY_WIDTH, metrics.widthPixels - dp(12)).coerceIn(dp(260), max(dp(260), metrics.widthPixels - dp(12)))
        val height = prefs.getInt(KEY_HEIGHT, dp(300)).coerceIn(dp(145), max(dp(145), metrics.heightPixels - dp(90)))
        val x = prefs.getInt(KEY_X, dp(12)).coerceIn(0, max(0, metrics.widthPixels - width))
        val y = prefs.getInt(KEY_Y, dp(90)).coerceIn(dp(24), max(dp(24), metrics.heightPixels - height))
        try {
            displayParams = params(width, height, x, y, false)
            display = ObservingDisplay(context).also { wm.addView(it, displayParams) }
            val split = (width * 0.66f).toInt()
            marketScroll = android.widget.ScrollView(context).apply {
                isFillViewport = true
                isVerticalScrollBarEnabled = true
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                setBackgroundColor(0xEE101010.toInt())
                marketText = TextView(context).apply {
                    textSize = 9f
                    setTextColor(0xFFDAE1E8.toInt())
                    setPadding(dp(7), dp(7), dp(7), dp(7))
                    typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                }
                addView(marketText, android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.WRAP_CONTENT
                ))
            }.also {
                marketParams = params(width - split - dp(8), height - dp(64), x + split + dp(3), y + dp(40), true)
                wm.addView(it, marketParams)
            }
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
        cachedFrame?.recycle(); cachedFrame = null; cachedFrameAt = 0L
        running = false
        prefs.edit().putBoolean(KEY_ENABLED, false).apply()
        active = null
    }

    private fun removeWindows() {
        listOf(resizeGrip, stopButton, dragBar, marketScroll, display).forEach { view ->
            try { if (view?.isAttachedToWindow == true) wm.removeViewImmediate(view) } catch (_: Exception) { }
        }
        marketScroll = null
        marketText = null
        marketParams = null
        lastMarketText = ""
        marketHistory.clear()
        lastRecordedAnalysisAt = 0L
        lastHistoryStatus = ""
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
        marketParams?.let {
            val split = (p.width * 0.66f).toInt()
            it.x = p.x + split + dp(3)
            it.y = p.y + dp(40)
            it.width = (p.width - split - dp(8)).coerceAtLeast(dp(80))
            it.height = (p.height - dp(64)).coerceAtLeast(dp(60))
            try { marketScroll?.let { v -> wm.updateViewLayout(v, it) } } catch (_: Exception) { }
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
            updateMarketDataPanel()
            if (running) handler.postDelayed(this, 200L)
        }
    }

    /**
     * Keep a compact, time-stamped history. Append once per Gemini result so the
     * user can scroll freely without the periodic refresh replacing older updates.
     */
    private fun updateMarketDataPanel() {
        val target = marketText ?: return
        val scroll = marketScroll ?: return
        val a = ChartAnalysisSnapshot.latest()
        val fresh = a.optBoolean("analysis_fresh", false)
        val analysisAt = a.optLong("updated_at_epoch_ms", 0L)

        if (fresh && analysisAt > 0L && analysisAt != lastRecordedAnalysisAt) {
            val stamp = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
                .format(java.util.Date(analysisAt))
            val entry = buildString {
                append("● ").append(stamp).append("  GEMINI UPDATE\n")
                append("SIGNAL: ").append(a.optString("signal_status", "WAIT")).append('\n')
                append("INSTRUMENT: ").append(a.optString("symbol", "—")).append(" · ").append(a.optString("timeframe", "—")).append('\n')
                append("CURRENT PRICE: ").append(a.optString("current_price", "NOT READABLE")).append('\n')
                append("SPREAD: ").append(a.optString("spread_summary", "NOT READABLE")).append('\n')
                append("MARKET CONTEXT: ").append(a.optString("market_context", "Not confirmed")).append('\n')
                append("STRUCTURE: ").append(a.optString("trend_structure", "Unclear")).append('\n')
                append("STRUCTURE EVENTS: ").append(a.optString("structure_events", "Not confirmed")).append('\n')
                append("CANDLE FORMATION: ").append(a.optString("candle_patterns", "Not confirmed")).append('\n')
                append("MOMENTUM: ").append(a.optString("momentum_summary", "Not readable")).append('\n')
                append("LIQUIDITY SWEEP: ").append(a.optString("liquidity_sweeps", "Not confirmed")).append('\n')
                append("KEY PRICE LEVELS: ").append(a.optString("key_price_levels", "Not confirmed")).append('\n')
                append("SWING HIGH: ").append(a.optString("swing_highs", "Not confirmed")).append('\n')
                append("SWING LOW: ").append(a.optString("swing_lows", "Not confirmed")).append('\n')
                append("SUPPORT: ").append(a.optString("support_levels", "Not confirmed")).append('\n')
                append("RESISTANCE: ").append(a.optString("resistance_levels", "Not confirmed")).append('\n')
                append("EMA: ").append(a.optString("ema_summary", "Not readable")).append('\n')
                append("RSI: ").append(a.optString("rsi_summary", "Not readable")).append('\n')
                append("ENTRY: ").append(a.optString("entry_level").ifBlank { "Not confirmed" }).append('\n')
                append("STOP LOSS: ").append(a.optString("stop_loss_level").ifBlank { "Not confirmed" }).append('\n')
                append("TAKE PROFIT: ").append(a.optString("take_profit_level").ifBlank { "Not confirmed" })
            }
            marketHistory.addLast(entry)
            while (marketHistory.size > MAX_MARKET_HISTORY_ENTRIES) marketHistory.removeFirst()
            lastRecordedAnalysisAt = analysisAt
        }

        val status = when { analysisAt <= 0L -> "WAITING FOR FIRST MT5 SCREENSHOT ANALYSIS"; fresh -> "GEMINI ANALYSIS READY · NEXT SCREENSHOT SCHEDULED"; else -> "NEXT GEMINI ANALYSIS OVERDUE · RETRYING" }
        if (analysisAt > 0L && status != lastHistoryStatus && !fresh) {
            val stamp = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())
            marketHistory.addLast("● $stamp  SYSTEM\nThe next scheduled Gemini screenshot analysis has not arrived yet. The last confirmed analysis remains in the history above.")
            while (marketHistory.size > MAX_MARKET_HISTORY_ENTRIES) marketHistory.removeFirst()
            lastHistoryStatus = status
        } else if (fresh) {
            lastHistoryStatus = status
        }

        val wasAtBottom = !scroll.canScrollVertically(1)
        val content = buildString {
            append(status)
            append("\nCANDLE FEED: ").append(if (BodyScreenFrameCache.ageMs() <= 1_000L) "LIVE · independent of Gemini" else "WAITING FOR MT5")
            append("\n\nMARKET ANALYSIS HISTORY")
            append("\nNewest updates are at the bottom. Scroll up for older updates.\n")
            if (marketHistory.isEmpty()) append("\nWaiting for the first Gemini chart analysis…")
            else marketHistory.forEach { item -> append("\n\n────────────────\n").append(item) }
        }
        if (content != lastMarketText) {
            target.text = content
            lastMarketText = content
            if (wasAtBottom) scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private inner class ObservingDisplay(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private fun frame(): Bitmap? {
            val latest = BodyScreenFrameCache.latestFrame() ?: return null
            val bytes = latest.first
            try {
                if (System.currentTimeMillis() - latest.second > 1_000L) return null
                if (latest.second != cachedFrameAt) {
                    val crop = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
                    cachedFrame?.recycle()
                    cachedFrame = crop
                    cachedFrameAt = latest.second
                }
            } finally { bytes.fill(0) }
            return cachedFrame
        }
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
            val split = w * 0.66f
            paint.color = 0x88E0B65F.toInt()
            canvas.drawLine(split, dp(40).toFloat(), split, h - dp(8), paint)
            paint.style = Paint.Style.FILL
            paint.color = 0xFFFFE7B5.toInt()
            paint.typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            paint.textSize = dp(10).toFloat()
            canvas.drawText("LIVE MT5 CHART", dp(10).toFloat(), dp(17).toFloat(), paint)
            canvas.drawText("GEMINI ADVISOR", split + dp(7), dp(17).toFloat(), paint)
            val imageTop = dp(24).toFloat()
            val imageBottom = h - dp(24).toFloat()
            val imageLeft = dp(5).toFloat()
            val imageRight = split - dp(5).toFloat()
            val bmp = frame()
            var chartRect: RectF? = null
            if (bmp != null && !bmp.isRecycled) {
                paint.color = Color.WHITE
                paint.style = Paint.Style.FILL
                // Center-crop the recorded MT5 chart pixels to fill only the candle pane.
                // Keep the bitmap's aspect ratio; crop tiny outer edges rather than stretching it.
                val scale = max((imageRight - imageLeft) / bmp.width.toFloat(), (imageBottom - imageTop) / bmp.height.toFloat())
                val dw = bmp.width * scale
                val dh = bmp.height * scale
                val left = imageLeft + ((imageRight - imageLeft - dw) / 2f)
                val top = imageTop + ((imageBottom - imageTop - dh) / 2f)
                chartRect = RectF(left, top, left + dw, top + dh)
                canvas.save()
                canvas.clipRect(imageLeft, imageTop, imageRight, imageBottom)
                canvas.drawBitmap(bmp, null, chartRect, paint)
                canvas.restore()
            } else {
                paint.color = 0xFFDAE1E8.toInt()
                paint.textSize = dp(9).toFloat()
                canvas.drawText("Waiting for live", dp(9).toFloat(), dp(55).toFloat(), paint)
                canvas.drawText("MT5 chart frames…", dp(9).toFloat(), dp(69).toFloat(), paint)
            }
            val analysis = ChartAnalysisSnapshot.latest()
            if (chartRect != null && System.currentTimeMillis() - analysis.optLong("updated_at_epoch_ms", 0L) <= 300_000L) {
                val annotations = analysis.optJSONArray("chart_annotations") ?: org.json.JSONArray()
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp(2).toFloat()
                paint.strokeCap = Paint.Cap.ROUND
                for (index in 0 until annotations.length()) {
                    val item = annotations.optJSONObject(index) ?: continue
                    val rect = chartRect!!
                    val x1 = rect.left + rect.width() * item.optDouble("x1").toFloat()
                    val y1 = rect.top + rect.height() * item.optDouble("y1").toFloat()
                    val x2 = rect.left + rect.width() * item.optDouble("x2").toFloat()
                    val y2 = rect.top + rect.height() * item.optDouble("y2").toFloat()
                    val annotationColor = when (item.optString("direction")) {
                        "BUY", "BULLISH" -> 0xFF39D98A.toInt()
                        "SELL", "BEARISH" -> 0xFFFF6262.toInt()
                        else -> 0xFFFFD45C.toInt()
                    }
                    paint.color = annotationColor
                    when (item.optString("kind")) {
                        "HORIZONTAL_LINE" -> canvas.drawLine(rect.left, y1, rect.right, y1, paint)
                        "TREND_LINE" -> {
                            canvas.drawLine(x1, y1, x2, y2, paint)
                            paint.style = Paint.Style.FILL
                            canvas.drawCircle(x1, y1, dp(3).toFloat(), paint)
                            canvas.drawCircle(x2, y2, dp(3).toFloat(), paint)
                            paint.style = Paint.Style.STROKE
                        }
                        "MARKER" -> {
                            paint.style = Paint.Style.FILL
                            canvas.drawCircle(x1, y1, dp(4).toFloat(), paint)
                            paint.color = Color.WHITE
                            paint.style = Paint.Style.STROKE
                            paint.strokeWidth = dp(1).toFloat()
                            canvas.drawCircle(x1, y1, dp(5).toFloat(), paint)
                            paint.strokeWidth = dp(2).toFloat()
                            paint.color = annotationColor
                        }
                        "LABEL" -> Unit
                    }
                    val label = buildString {
                        append(item.optString("label"))
                        val priceLevel = item.optString("price_level", "NONE")
                        if (priceLevel.isNotBlank() && priceLevel != "NONE") append(" · ").append(priceLevel)
                        val candleTime = item.optLong("candle_time_epoch_ms", 0L)
                        if (candleTime > 0L) {
                            val stamp = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
                                .format(java.util.Date(candleTime))
                            append(" · ").append(stamp)
                        }
                    }
                    if (label.isNotBlank()) {
                        paint.style = Paint.Style.FILL
                        paint.textSize = dp(9).toFloat()
                        paint.typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
                        val padX = dp(4).toFloat()
                        val padY = dp(2).toFloat()
                        val textWidth = paint.measureText(label)
                        val labelLeft = (x1 + dp(5)).coerceIn(rect.left, (rect.right - textWidth - padX * 2).coerceAtLeast(rect.left))
                        val baseline = (y1 - dp(7)).coerceIn(rect.top + dp(12).toFloat(), rect.bottom - dp(3).toFloat())
                        val labelBox = RectF(labelLeft, baseline - dp(11), labelLeft + textWidth + padX * 2, baseline + padY)
                        paint.color = 0xE810151C.toInt()
                        canvas.drawRoundRect(labelBox, dp(3).toFloat(), dp(3).toFloat(), paint)
                        paint.color = annotationColor
                        paint.style = Paint.Style.STROKE
                        paint.strokeWidth = dp(1).toFloat()
                        canvas.drawRoundRect(labelBox, dp(3).toFloat(), dp(3).toFloat(), paint)
                        paint.style = Paint.Style.FILL
                        canvas.drawText(label, labelBox.left + padX, baseline, paint)
                        paint.style = Paint.Style.STROKE
                        paint.strokeWidth = dp(2).toFloat()
                    }
                }
            }
            paint.color = 0xFFDAE1E8.toInt()
            paint.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            paint.textSize = dp(8).toFloat()
            paint.color = 0xFFFFD77B.toInt()
            paint.textSize = dp(7).toFloat()
            val status = when { bmp == null || BodyScreenFrameCache.ageMs() > 1_000L -> "WAITING FOR LIVE MT5 FRAMES"; !analysis.optBoolean("analysis_fresh", false) -> "LIVE COPY · WAITING FOR FRESH ANALYSIS"; else -> "LIVE COPY · " + analysis.optString("decision", "ANALYSING") }
            canvas.drawText(status.take(48), dp(8).toFloat(), h - dp(12).toFloat(), paint)
            val timing = GeminiCaptureTiming.snapshot()
            val clockFormat = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
            val received = if (timing.first > 0L) clockFormat.format(java.util.Date(timing.first)) else "--:--:--"
            val next = if (timing.second > 0L) clockFormat.format(java.util.Date(timing.second)) else "WAITING"
            val timingText = "RX $received  ·  NEXT $next"
            paint.textSize = dp(7).toFloat()
            paint.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            val timingWidth = paint.measureText(timingText)
            val timingLeft = (imageRight - timingWidth - dp(12)).coerceAtLeast(imageLeft + dp(3))
            val timingBox = RectF(timingLeft, imageBottom - dp(17), imageRight - dp(3), imageBottom - dp(3))
            paint.color = 0xCC10151C.toInt()
            paint.style = Paint.Style.FILL
            canvas.drawRoundRect(timingBox, dp(3).toFloat(), dp(3).toFloat(), paint)
            paint.color = 0xFFFFD77B.toInt()
            canvas.drawText(timingText, timingBox.left + dp(4), timingBox.bottom - dp(4), paint)
            canvas.drawText("DRAG TOP BAR · RESIZE CORNER · STOP TOP-RIGHT", split + dp(7), h - dp(12).toFloat(), paint)
        }
    }

    companion object {
        private const val MAX_MARKET_HISTORY_ENTRIES = 80
        private const val TAG = "PkObservingOverlay"
        private const val KEY_ENABLED = "observing_process_overlay_enabled"
        private const val KEY_X = "observing_process_overlay_x"
        private const val KEY_Y = "observing_process_overlay_y"
        private const val KEY_WIDTH = "observing_process_overlay_width"
        private const val KEY_HEIGHT = "observing_process_overlay_height"
        private const val KEY_LAYOUT_VERSION = "observing_process_overlay_layout_version"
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
