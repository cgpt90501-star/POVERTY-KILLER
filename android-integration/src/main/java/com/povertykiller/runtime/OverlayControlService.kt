package com.povertykiller.runtime

import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** Premium compact floating dock for use above MetaTrader 5. */
class OverlayControlService : Service() {
    private var wm: WindowManager? = null
    private var panel: View? = null
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun bg(fill: Int, stroke: Int = 0xFFE0B65F.toInt(), radius: Int = 13) =
        GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(fill, 0xFF090B0E.toInt())).apply {
            cornerRadius = dp(radius).toFloat()
            setStroke(dp(1), stroke)
        }

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) { stopSelf(); return }
        showDock()
    }

    private fun showDock() {
        if (panel != null) return
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(13), dp(12), dp(13), dp(12))
            background = bg(0xFF241A0D.toInt(), 0xFFE6BE6C.toInt(), 19)
            elevation = dp(12).toFloat()
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, dp(2), dp(8))
        }
        head.addView(TextView(this).apply {
            text = "◆"; textSize = 22f; setTextColor(0xFFF4D48D.toInt())
            setPadding(0, 0, dp(8), 0)
        })
        val brand = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        brand.addView(TextView(this).apply {
            text = "POVERTY KILLER"; textSize = 13f; setTextColor(0xFFFFE7B5.toInt())
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD); letterSpacing = .06f
        })
        brand.addView(TextView(this).apply {
            text = "MT5 CONTROL DOCK  •  DEMO"; textSize = 8f
            setTextColor(0xFFB99A62.toInt()); letterSpacing = .07f
        })
        head.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(TextView(this).apply { text = "⠿"; textSize = 21f; setTextColor(0xFFC7A66C.toInt()) })
        root.addView(head)
        root.addView(View(this).apply { setBackgroundColor(0x665F4828) }, LinearLayout.LayoutParams(-1, dp(1)))
        root.addView(TextView(this).apply {
            text = "●  READY  ·  AI BRAIN NOT CONNECTED"; textSize = 9f
            setTextColor(0xFFE0C58D.toInt()); letterSpacing = .025f
            setPadding(dp(3), dp(9), dp(3), dp(10))
        })
        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        controls.addView(button("START", 0xFF62491F.toInt(), 0xFFFFE3A7.toInt()) {
            startActivity(Intent(this@OverlayControlService, com.povertykiller.app.MainActivity::class.java).apply {
                action = com.povertykiller.app.MainActivity.ACTION_START_FROM_OVERLAY
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            })
        }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(5) })
        controls.addView(button("STOP", 0xFF381A1A.toInt(), 0xFFFFC0B8.toInt()) {
            stopService(Intent(this@OverlayControlService, Mt5VisionCaptureService::class.java))
            stopService(Intent(this@OverlayControlService, RobotBackgroundService::class.java))
            stopSelf()
        }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginStart = dp(5) })
        root.addView(controls)
        root.addView(button("◉   VOICE TALK", 0xFF272117.toInt(), 0xFFF4D694.toInt()) {
            startActivity(Intent(this@OverlayControlService, VoiceConversationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }, LinearLayout.LayoutParams(-1, dp(40)).apply { topMargin = dp(8) })
        head.setOnTouchListener(DragTouch())
        val overlayType = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(dp(252), -2, overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.END; x = dp(12); y = dp(150)
        }
        try { wm?.addView(root, params); panel = root } catch (_: Exception) { stopSelf() }
    }

    private fun button(label: String, fill: Int, ink: Int, action: () -> Unit,
                       params: LinearLayout.LayoutParams? = null): Button {
        val b = Button(this).apply {
            text = label; textSize = 10f; isAllCaps = false
            typeface = Typeface.create("sans-serif", Typeface.BOLD); setTextColor(ink)
            background = bg(fill, 0xFFB68A43.toInt(), 11)
            stateListAnimator = null; setPadding(dp(4), 0, dp(4), 0)
            setOnClickListener { action() }
        }
        if (params != null) b.layoutParams = params
        return b
    }

    private inner class DragTouch : View.OnTouchListener {
        private var sx = 0; private var sy = 0; private var tx = 0f; private var ty = 0f
        override fun onTouch(v: View, e: MotionEvent): Boolean {
            val p = panel?.layoutParams as? WindowManager.LayoutParams ?: return false
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx=p.x; sy=p.y; tx=e.rawX; ty=e.rawY; return true }
                MotionEvent.ACTION_MOVE -> {
                    p.x=sx-(e.rawX-tx).toInt(); p.y=sy+(e.rawY-ty).toInt()
                    wm?.updateViewLayout(panel,p); return true
                }
                MotionEvent.ACTION_UP -> return true
            }
            return false
        }
    }
    override fun onDestroy() {
        try { panel?.let { wm?.removeView(it) } } catch (_: Exception) {}
        panel=null; wm=null; super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_NOT_STICKY
}
