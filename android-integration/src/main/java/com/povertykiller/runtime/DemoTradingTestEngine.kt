package com.povertykiller.runtime

import android.content.Context
import android.widget.Toast

/**
 * Safe placeholder until the complete staged DEMO test can be validated end to end.
 * It deliberately sends no orders and never claims that a trading test ran.
 */
object DemoTradingTestEngine {
    fun start(context: Context) {
        val message = "DEMO test is not ready. No orders were sent."
        GeminiRobotActivityLog.record("BLOCKED", "DEMO TRADING TEST NOT READY", message)
        Toast.makeText(context.applicationContext, message, Toast.LENGTH_LONG).show()
    }
}
