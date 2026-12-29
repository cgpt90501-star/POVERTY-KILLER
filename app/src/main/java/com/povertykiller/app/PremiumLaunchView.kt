package com.povertykiller.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.cos
import kotlin.math.sin

/** Animated branded launch screen shown until the dashboard HTML has rendered. */
class PremiumLaunchView(context: Context) : View(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var phase = 0f
    private var failed = false
    private var retry: (() -> Unit)? = null
    private val motion = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 5200L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { phase = it.animatedValue as Float; invalidate() }
    }
    init { isClickable = true; motion.start() }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val w=width.toFloat(); val h=height.toFloat(); val shift=phase*w*1.5f
        p.shader=LinearGradient(-shift,0f,w-shift,h,
            intArrayOf(Color.rgb(5,6,8),Color.rgb(54,34,14),Color.rgb(9,11,13),Color.rgb(72,47,18),Color.rgb(5,6,8)),null,Shader.TileMode.MIRROR)
        c.drawRect(0f,0f,w,h,p); p.shader=null
        p.color=Color.argb(30,212,160,69)
        c.drawCircle(w*(.16f+.1f*sin(phase*6.28f)),h*.25f,w*.42f,p)
        p.color=Color.argb(25,234,195,120)
        c.drawCircle(w*(.88f-.1f*sin(phase*6.28f)),h*.76f,w*.34f,p)
        val x=w/2f; val y=h*.39f; val r=w*.18f
        p.color=Color.argb(190,218,177,103); p.style=Paint.Style.STROKE; p.strokeWidth=1.5f
        c.drawCircle(x,y,r*1.22f,p); c.drawCircle(x,y,r*1.43f,p); p.style=Paint.Style.FILL
        val d=Path().apply { moveTo(x,y-r); lineTo(x+r*.72f,y); lineTo(x,y+r); lineTo(x-r*.72f,y); close() }
        p.shader=LinearGradient(x-r,y-r,x+r,y+r,intArrayOf(Color.rgb(255,235,185),Color.rgb(159,104,35),Color.rgb(250,216,139)),null,Shader.TileMode.CLAMP)
        c.drawPath(d,p); p.shader=null
        p.color=Color.rgb(14,14,15); p.textAlign=Paint.Align.CENTER
        p.typeface=Typeface.create("sans-serif-black",Typeface.BOLD); p.textSize=r*.78f
        c.drawText("PK",x,y+r*.25f,p)
        for(i in 0 until 10) {
            val a=(i*36f+phase*360f)*Math.PI/180.0
            val orbit=r*(1.55f+(i%3)*.13f)
            val sx=x+cos(a).toFloat()*orbit; val sy=y+sin(a).toFloat()*orbit
            val z=if(i%3==0) 5f else 3f
            p.color=Color.argb((120+120*((sin(phase*12.56f+i)+1f)/2f)).toInt(),255,231,174)
            val star=Path().apply { moveTo(sx,sy-z*2); lineTo(sx+z*.45f,sy); lineTo(sx,sy+z*2); lineTo(sx-z*.45f,sy); close() }
            c.drawPath(star,p)
        }
        p.textAlign=Paint.Align.CENTER; p.color=Color.rgb(247,220,160)
        p.typeface=Typeface.create("sans-serif",Typeface.BOLD); p.textSize=25f
        c.drawText("POVERTY KILLER",x,h*.61f,p)
        p.color=Color.rgb(192,157,94); p.textSize=10f
        c.drawText("AI-POWERED MT5 TRADING ASSISTANT",x,h*.65f,p)
        val bw=w*.42f; val by=h*.70f
        p.color=Color.argb(80,221,185,119)
        c.drawRoundRect(x-bw/2,by,x+bw/2,by+3f,4f,4f,p)
        p.shader=LinearGradient(x-bw/2+phase*bw,by,x-bw/2+phase*bw+bw*.35f,by,
            intArrayOf(Color.TRANSPARENT,Color.rgb(255,224,151),Color.TRANSPARENT),null,Shader.TileMode.CLAMP)
        c.drawRoundRect(x-bw/2,by,x+bw/2,by+3f,4f,4f,p); p.shader=null
        if(failed) {
            p.color=Color.rgb(245,216,160); p.textSize=12f
            c.drawText("Dashboard did not load. Tap to retry.",x,h*.77f,p)
        }
    }
    fun dismiss() {
        animate().alpha(0f).setDuration(420).withEndAction { visibility=GONE; motion.cancel() }.start()
    }
    fun showLoadError(onRetry: () -> Unit) {
        failed=true; retry=onRetry; visibility=VISIBLE; alpha=1f
        if(!motion.isStarted) motion.start()
        invalidate()
    }
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if(e.action==MotionEvent.ACTION_UP && failed) retry?.invoke()
        return true
    }
    override fun onDetachedFromWindow() { motion.cancel(); super.onDetachedFromWindow() }
}
