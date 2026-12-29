package com.povertykiller.runtime

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import com.povertykiller.app.R
import com.povertykiller.app.MainActivity
import android.graphics.Bitmap
import android.graphics.PixelFormat
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * User-started MT5 display sampler.
 *
 * The app must launch Android's createScreenCaptureIntent() consent UI first,
 * then start this service with RESULT_OK and the returned result Intent.
 * A fresh consent token is required for each new projection session.
 *
 * This service never writes screenshots to disk. It samples one frame every
 * 30 seconds and passes JPEG bytes directly to the app's AI host adapter.
 */
class Mt5VisionCaptureService : Service() {
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var worker: HandlerThread? = null
    private var handler: Handler? = null
    private val capturePending = AtomicBoolean(false)
    private var width = 0
    private var height = 0
    private var density = 0

    private val sampleRunnable = object : Runnable {
        override fun run() {
            if (projection == null) return
            if (!capturePending.compareAndSet(false, true)) {
                handler?.postDelayed(this, SAMPLE_INTERVAL_MS)
                return
            }
            handler?.postDelayed({
                if (capturePending.compareAndSet(true, false)) {
                    PovertyKillerRuntime.host?.onVisionUnavailable(
                        "No fresh display frame arrived; AI must WAIT."
                    )
                }
            }, FRAME_TIMEOUT_MS)
            handler?.postDelayed(this, SAMPLE_INTERVAL_MS)
        }
    }

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            PovertyKillerRuntime.host?.onVisionUnavailable(
                "Android screen-capture permission was stopped or revoked."
            )
            stopCapture()
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        worker = HandlerThread("PK-MT5-Vision").also { it.start() }
        handler = Handler(worker!!.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopCapture()
            stopSelf()
            return START_NOT_STICKY
        }
        if (projection != null) return START_NOT_STICKY

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        @Suppress("DEPRECATION")
        val resultData = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        if (resultCode != android.app.Activity.RESULT_OK || resultData == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        startAsForeground()
        val overlayRequested = getSharedPreferences("poverty_killer_settings", MODE_PRIVATE)
            .getBoolean("overlay_enabled", false)
        if (overlayRequested && (Build.VERSION.SDK_INT < 23 || android.provider.Settings.canDrawOverlays(this))) {
            try { startService(Intent(this, OverlayControlService::class.java)) } catch (_: Exception) { }
        }
        try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = manager.getMediaProjection(resultCode, resultData)
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
            val scale = minOf(
                1.0,
                MAX_CAPTURE_WIDTH.toDouble() / metrics.widthPixels.coerceAtLeast(1),
                MAX_CAPTURE_HEIGHT.toDouble() / metrics.heightPixels.coerceAtLeast(1)
            )
            width = (metrics.widthPixels * scale).toInt().coerceAtLeast(1)
            height = (metrics.heightPixels * scale).toInt().coerceAtLeast(1)
            density = metrics.densityDpi
            reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            reader?.setOnImageAvailableListener({ source -> consumeRequestedFrame(source) }, handler)
            projection?.registerCallback(projectionCallback, handler)
            virtualDisplay = projection?.createVirtualDisplay(
                "POVERTY-KILLER-MT5-Vision",
                width, height, density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader?.surface, null, handler
            ) ?: throw IllegalStateException("Virtual display could not be created")
            PovertyKillerRuntimeStatus.setCaptureActive(true, "Screen capture active; AI processor is not connected yet.")
            com.povertykiller.app.MainActivity.dispatchFromRuntime()
            PovertyKillerRuntime.host?.onVisionUnavailable(
                "Capture active. Waiting for a fresh visible MT5 EUR/USD M15 chart."
            )
            handler?.postDelayed(sampleRunnable, INITIAL_SAMPLE_DELAY_MS)
        } catch (error: Exception) {
            PovertyKillerRuntime.host?.onVisionUnavailable(
                "Screen capture could not start: ${error.javaClass.simpleName}"
            )
            stopCapture()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun consumeRequestedFrame(source: ImageReader) {
        if (!capturePending.compareAndSet(true, false)) return
        var image: Image? = null
        var bitmap: Bitmap? = null
        var cropped: Bitmap? = null
        try {
            image = source.acquireLatestImage() ?: run {
                PovertyKillerRuntime.host?.onVisionUnavailable("No display image available; AI must WAIT.")
                return
            }
            val plane = image.planes[0]
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * width
            val paddedWidth = width + rowPadding / pixelStride
            bitmap = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888)
            bitmap.copyPixelsFromBuffer(plane.buffer)
            cropped = if (paddedWidth == width) bitmap else Bitmap.createBitmap(bitmap, 0, 0, width, height)
            val output = ByteArrayOutputStream()
            if (!cropped.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output)) {
                throw IllegalStateException("JPEG encoding failed")
            }
            val bytes = output.toByteArray()
            if (bytes.isEmpty() || bytes.size > MAX_FRAME_BYTES) {
                throw IllegalStateException("Captured frame is empty or exceeds the size limit")
            }
            // No file is created. The host must crop/validate EURUSD chart,
            // upload to the protected AI backend, and clear its byte buffer.
            val host = PovertyKillerRuntime.host
            if (host == null) {
                bytes.fill(0)
                PovertyKillerRuntimeStatus.clearVision("AI host is not connected; AI must WAIT.")
                com.povertykiller.app.MainActivity.dispatchFromRuntime()
            } else {
                host.onVisionFrame(bytes, System.currentTimeMillis())
            }
        } catch (error: Exception) {
            PovertyKillerRuntime.host?.onVisionUnavailable(
                "Frame processing failed: ${error.javaClass.simpleName}; AI must WAIT."
            )
        } finally {
            if (cropped != null && cropped !== bitmap) cropped?.recycle()
            bitmap?.recycle()
            image?.close()
        }
    }

    private fun startAsForeground() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(): Notification {
        val stopIntent = Intent(this, Mt5VisionCaptureService::class.java).setAction(ACTION_STOP)
        val stopPending = PendingIntent.getService(
            this, 101, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val openApp = PendingIntent.getActivity(this, 102, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val voicePending = PendingIntent.getActivity(this, 103,
            Intent(this, VoiceConversationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return builder
            .setSmallIcon(R.drawable.ic_stat_pk)
            .setContentTitle("POVERTY KILLER  •  MT5 SESSION")
            .setContentText("Screen capture is active · AI status is shown in the app.")
            .setStyle(Notification.BigTextStyle().bigText(
                "Your MT5 screen-reading session is active in the background. The AI brain is not connected yet; autonomous trading is not active."
            ))
            .setContentIntent(openApp)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(android.R.drawable.ic_btn_speak_now, "Voice Talk", voicePending)
            .addAction(android.R.drawable.ic_media_pause, "Stop Session", stopPending)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(
                CHANNEL_ID, "AI MT5 screen reading", NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun stopCapture() {
        // The floating control is an independent user preference; stopping
        // screen capture must not remove the user's AssistiveTouch bubble.
        handler?.removeCallbacksAndMessages(null)
        capturePending.set(false)
        virtualDisplay?.release()
        virtualDisplay = null
        reader?.setOnImageAvailableListener(null, null)
        reader?.close()
        reader = null
        val activeProjection = projection
        projection = null
        try {
            activeProjection?.unregisterCallback(projectionCallback)
        } catch (_: Exception) { }
        try {
            activeProjection?.stop()
        } catch (_: Exception) { }
        PovertyKillerRuntimeStatus.setCaptureActive(false, "AI MT5 screen reading stopped.")
        com.povertykiller.app.MainActivity.dispatchFromRuntime()
        PovertyKillerRuntime.host?.onVisionUnavailable("AI MT5 screen reading stopped.")
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    override fun onDestroy() {
        stopCapture()
        worker?.quitSafely()
        worker = null
        handler = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_STOP = "com.povertykiller.runtime.STOP_MT5_VISION"
        const val EXTRA_RESULT_CODE = "projection_result_code"
        const val EXTRA_RESULT_DATA = "projection_result_data"
        private const val CHANNEL_ID = "pk_ai_vision"
        private const val NOTIFICATION_ID = 4101
        private const val SAMPLE_INTERVAL_MS = 30_000L
        private const val MAX_CAPTURE_WIDTH = 1280
        private const val MAX_CAPTURE_HEIGHT = 720
        private const val INITIAL_SAMPLE_DELAY_MS = 2_000L
        private const val FRAME_TIMEOUT_MS = 12_000L
        private const val MAX_FRAME_BYTES = 5 * 1024 * 1024
        private const val JPEG_QUALITY = 78
    }
}
