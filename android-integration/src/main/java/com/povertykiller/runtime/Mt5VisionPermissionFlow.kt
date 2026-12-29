package com.povertykiller.runtime

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

/**
 * Register this helper in Activity.onCreate(), then call request() from the
 * single Start button. Android presents its system screen-capture consent UI
 * before the foreground capture service can start.
 */
class Mt5VisionPermissionFlow(
    private val activity: ComponentActivity,
    private val onStatus: (granted: Boolean, message: String) -> Unit
) {
    private var waitingForCaptureConsent = false

    private val captureLauncher = activity.registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        waitingForCaptureConsent = false
        val data = result.data
        if (result.resultCode != Activity.RESULT_OK || data == null) {
            onStatus(false, "Screen-reading permission was declined. AI remains stopped.")
            return@registerForActivityResult
        }
        val serviceIntent = Intent(activity, Mt5VisionCaptureService::class.java).apply {
            putExtra(Mt5VisionCaptureService.EXTRA_RESULT_CODE, result.resultCode)
            putExtra(Mt5VisionCaptureService.EXTRA_RESULT_DATA, data)
        }
        try {
            if (Build.VERSION.SDK_INT >= 26) activity.startForegroundService(serviceIntent)
            else activity.startService(serviceIntent)
            onStatus(true, "Screen-reading permission granted; starting AI chart capture.")
        } catch (error: Exception) {
            onStatus(false, "Could not start AI screen reading: ${error.javaClass.simpleName}")
        }
    }

    /** Call only after the user taps the single Start control. */
    fun request() {
        if (waitingForCaptureConsent) return
        if (!PovertyKillerRuntimeStatus.snapshot().visionProcessorConfigured) {
            val message = "AI vision service is not connected. Screen capture was not started."
            PovertyKillerRuntimeStatus.clearVision(message)
            onStatus(false, message)
            com.povertykiller.app.MainActivity.dispatchFromRuntime()
            return
        }
        launchCaptureConsent()
    }

    private fun launchCaptureConsent() {
        if (waitingForCaptureConsent) return
        val manager = activity.getSystemService(Activity.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        waitingForCaptureConsent = true
        captureLauncher.launch(manager.createScreenCaptureIntent())
    }

    fun stop() {
        activity.stopService(Intent(activity, Mt5VisionCaptureService::class.java).apply {
            action = Mt5VisionCaptureService.ACTION_STOP
        })
        onStatus(false, "AI MT5 screen reading stop requested.")
    }
}
