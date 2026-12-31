package com.povertykiller.runtime

import android.app.Activity
import androidx.activity.ComponentActivity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings

/**
 * Minimal transparent consent host. It requests Android's required screen-share
 * approval without opening the main dashboard over the MT5 chart.
 */
class ProjectionPermissionActivity : ComponentActivity() {
    private var launched = false
    private val launcher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            // This consent flow is launched by the floating overlay's START control.
            // Match the dashboard start path: enable Gemini automatic mode before
            // bringing up the screen observer and Robot services.
            GeminiAutoMode.setEnabled(this, true)
            val serviceIntent = Intent(this, Mt5VisionCaptureService::class.java).apply {
                putExtra(Mt5VisionCaptureService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(Mt5VisionCaptureService.EXTRA_RESULT_DATA, result.data)
            }
            try {
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(serviceIntent)
                else startService(serviceIntent)
                val robotIntent = Intent(this, RobotBackgroundService::class.java).setAction(RobotBackgroundService.ACTION_START)
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(robotIntent)
                else startService(robotIntent)
            } catch (error: Exception) {
                GeminiAutoMode.setEnabled(this, false)
                stopService(Intent(this, Mt5VisionCaptureService::class.java))
                stopService(Intent(this, RobotBackgroundService::class.java))
                GeminiRobotActivityLog.record(
                    "FAILED", "OVERLAY STARTUP",
                    "Could not start the capture/Robot services: ${error.javaClass.simpleName}."
                )
            }
        } else {
            GeminiAutoMode.setEnabled(this, false)
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            finish()
            return
        }
        if (launched) return
        launched = true
        if (!Mt5RobotAccessibilityService.isEnabled(this)) {
            GeminiAutoMode.setEnabled(this, false)
            try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                GeminiRobotActivityLog.record(
                    "BLOCKED", "OVERLAY START",
                    "Poverty Killer Accessibility must be enabled before starting the MT5 Robot."
                )
            } catch (error: Exception) {
                GeminiRobotActivityLog.record(
                    "FAILED", "ACCESSIBILITY SETTINGS",
                    "Could not open Android Accessibility settings: ${error.javaClass.simpleName}."
                )
            }
            finish()
            return
        }
        try {
            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            launcher.launch(manager.createScreenCaptureIntent())
        } catch (_: Exception) {
            finish()
        }
    }
}
