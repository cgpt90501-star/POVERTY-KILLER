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

/**
 * One user-approved capture session with two separate consumers:
 * 1) Robot: continuous, bounded rolling screen recording in BodyScreenRecordingBuffer.
 * 2) Gemini: one timestamped JPEG screenshot is selected from the same in-memory stream
 *    and sent as a still image only when its adaptive observation is due.
 *
 * Robot recording is independent of Gemini response timing; screenshot requests follow
 * the next-observation delay selected by Gemini. Recording is never written
 * to Gallery or uploaded. The rolling buffer is kept in phone memory only.
 */
class Mt5VisionCaptureService : Service() {
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var worker: HandlerThread? = null
    private var handler: Handler? = null
    private var width = 0
    private var height = 0
    private var density = 0
    @Volatile private var immediateCaptureRequested = false
    @Volatile private var paused = false
    @Volatile private var lastRobotFrameAtMs = 0L
    @Volatile private var lastRejectedForegroundPackage = ""

    private val sampleRunnable = object : Runnable {
        override fun run() {
            if (projection == null || paused) return
            immediateCaptureRequested = false
            // Hide optional floating panels while selecting the Gemini frame; Robot recording remains continuous.
            if (OverlayControlService.hidePanelsForCapture()) {
                handler?.postDelayed(this, PANEL_HIDE_SETTLE_MS)
                return
            }
            val latest = BodyScreenRecordingBuffer.latest()
            if (latest == null || System.currentTimeMillis() - latest.capturedAtEpochMs > MAX_GEMINI_FRAME_AGE_MS) {
                latest?.jpeg?.fill(0)
                handler?.postDelayed(this, GEMINI_FRAME_WAIT_RETRY_MS)
                return
            }
            val host = PovertyKillerRuntime.host
            if (host == null) {
                latest.jpeg.fill(0)
                PovertyKillerRuntimeStatus.clearVision("Robot recording is active; Gemini screenshot channel is not connected.")
                MainActivity.dispatchFromRuntime()
                return
            }
            try {
                // Gemini receives one still JPEG screenshot selected from the existing in-memory recording stream.
                GeminiRobotActivityLog.record("OUT", "SCREEN CAPTURE", "One fresh MT5 screenshot selected for Gemini image analysis; Robot rolling recording remains independent.")
                host.onVisionFrame(latest.jpeg, latest.capturedAtEpochMs)
            } catch (error: Exception) {
                latest.jpeg.fill(0)
                RuntimeRecoveryManager.recordFailure("GEMINI_SCREENSHOT")
                GeminiRobotActivityLog.record("IN", "GEMINI SCREENSHOT ERROR",
                    "${error.javaClass.simpleName}: ${(error.message ?: "no details").take(160)}")
                PovertyKillerRuntime.host?.onVisionUnavailable("Gemini screenshot analysis failed; Robot screen recording continues.")
                scheduleNextCapture(RuntimeRecoveryManager.nextRetryDelayMs("GEMINI_SCREENSHOT"))
            }
        }
    }

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            PovertyKillerRuntime.host?.onVisionUnavailable("Android screen-capture permission was stopped or revoked.")
            stopCapture()
        }
    }

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        createNotificationChannel()
        worker = HandlerThread("PK-Body-Screen-Recorder").also { it.start() }
        handler = Handler(worker!!.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE -> { pauseCapture(); return START_STICKY }
            ACTION_RESUME -> { resumeCapture(); return START_STICKY }
            ACTION_STOP -> {
                stopCapture()
                stopSelf()
                return START_NOT_STICKY
            }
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
            reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
            projection?.registerCallback(projectionCallback, handler)
            virtualDisplay = projection?.createVirtualDisplay(
                "POVERTY-KILLER-ROBOT-RECORDING",
                width, height, density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader?.surface, null, handler
            ) ?: throw IllegalStateException("Virtual display could not be created")
            paused = false
            attachFrameListener()
            BodyScreenRecordingBuffer.clear()
            BodyScreenFrameCache.clear()
            PovertyKillerRuntimeStatus.setCaptureActive(true, "MT5-only rolling screen recording is active; non-MT5 foreground frames are discarded.")
            MainActivity.dispatchFromRuntime()
            handler?.postDelayed(sampleRunnable, INITIAL_GEMINI_DELAY_MS)
        } catch (error: Exception) {
            PovertyKillerRuntime.host?.onVisionUnavailable("Screen recording could not start: ${error.javaClass.simpleName}")
            stopCapture()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun attachFrameListener() {
        reader?.setOnImageAvailableListener({ source ->
            val image = try { source.acquireLatestImage() } catch (_: Exception) { null }
            if (image != null) {
                if (paused) image.close() else consumeRobotFrame(image)
            }
        }, handler)
    }

    // Keep MediaProjection alive while paused so the overlay can resume inside MT5.
    private fun pauseCapture() {
        if (projection == null || paused) return
        paused = true
        handler?.removeCallbacks(sampleRunnable)
        // Keep draining and closing incoming images while paused to avoid ImageReader backpressure.
        BodyScreenRecordingBuffer.clear()
        BodyScreenFrameCache.clear()
        LatestMt5FrameCache.clear()
        lastRobotFrameAtMs = 0L
        PovertyKillerRuntimeStatus.setCaptureActive(false, "Screen observation paused; Android capture permission is retained for quick resume.")
        MainActivity.dispatchFromRuntime()
        PovertyKillerRuntime.host?.onVisionUnavailable("Screen observation paused by owner.")
    }

    private fun resumeCapture() {
        if (projection == null || !paused) return
        paused = false
        BodyScreenRecordingBuffer.clear()
        BodyScreenFrameCache.clear()
        LatestMt5FrameCache.clear()
        attachFrameListener()
        PovertyKillerRuntimeStatus.setCaptureActive(true, "Screen observation resumed using the existing Android capture permission.")
        MainActivity.dispatchFromRuntime()
        handler?.removeCallbacks(sampleRunnable)
        handler?.postDelayed(sampleRunnable, INITIAL_GEMINI_DELAY_MS)
    }

    /** Captures up to five timestamped frames per second for the Robot's rolling recording. */
    private fun consumeRobotFrame(capturedImage: Image) {
        var bitmap: Bitmap? = null
        var cropped: Bitmap? = null
        try {
            // Never record another app (for example ChatGPT or the PK overlay screen) as market evidence.
            // MediaProjection mirrors the whole display, so foreground identity is a hard capture boundary.
            val foregroundPackage = Mt5RobotAccessibilityService.visibleMt5Package()
            if (foregroundPackage != RobotInstructionRouter.MT5_PACKAGE) {
                // Do not append this display frame, but retain the last verified MT5 frames.
                // Clearing all caches here made a transient overlay/window focus change erase
                // the Robot recording and the floating chart even while MT5 remained visible.
                lastRobotFrameAtMs = 0L
                if (foregroundPackage != lastRejectedForegroundPackage) {
                    lastRejectedForegroundPackage = foregroundPackage
                    GeminiRobotActivityLog.record(
                        "BLOCKED", "NON-MT5 FRAME REJECTED",
                        "Screen recording is active, but frame delivery is paused because foreground package is not MetaTrader 5. No non-MT5 screen is stored or sent for chart analysis."
                    )
                    PovertyKillerRuntime.host?.onVisionUnavailable(
                        "MetaTrader 5 is not currently visible as an application window. Other app screens are not sent to Gemini."
                    )
                }
                return
            }
            lastRejectedForegroundPackage = ""
            val now = System.currentTimeMillis()
            if (now - lastRobotFrameAtMs < ROBOT_FRAME_INTERVAL_MS) return
            lastRobotFrameAtMs = now

            val plane = capturedImage.planes[0]
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * width
            val paddedWidth = width + rowPadding / pixelStride
            bitmap = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888)
            bitmap.copyPixelsFromBuffer(plane.buffer)
            cropped = if (paddedWidth == width) bitmap else Bitmap.createBitmap(bitmap, 0, 0, width, height)
            val output = ByteArrayOutputStream()
            if (!cropped.compress(Bitmap.CompressFormat.JPEG, ROBOT_JPEG_QUALITY, output)) {
                throw IllegalStateException("Robot frame encoding failed")
            }
            val bytes = output.toByteArray()
            if (bytes.isEmpty() || bytes.size > MAX_FRAME_BYTES) {
                bytes.fill(0)
                throw IllegalStateException("Robot frame is empty or exceeds the recording buffer limit")
            }
            val sequence = BodyScreenRecordingBuffer.append(bytes, now)
            if (sequence != null) {
                if (sequence % 5L == 0L) GeminiRobotActivityLog.record("IN", "ROBOT SCREEN RECORDING", "Robot rolling frame sequence $sequence captured at ${now}.")
                // Keep the Robot rolling recording full-frame for existing Robot/Gemini evidence.
                // The independent floating candle window receives only the cropped MT5 chart region.
                val chartFrame = Mt5ChartFrameProcessor.cropForDisplay(bytes)
                if (chartFrame != null) {
                    BodyScreenFrameCache.store(chartFrame, now)
                    chartFrame.fill(0)
                }
                RuntimeRecoveryManager.recordSuccess("ROBOT_RECORDING")
            }
            bytes.fill(0)
        } catch (error: Exception) {
            RuntimeRecoveryManager.recordFailure("ROBOT_RECORDING")
            val retryDelay = RuntimeRecoveryManager.nextRetryDelayMs("ROBOT_RECORDING")
            GeminiRobotActivityLog.record("IN", "ROBOT RECORDING ERROR",
                "${error.javaClass.simpleName}: ${(error.message ?: "no details").take(120)}; stream retry remains active (backoff reference ${retryDelay}ms).")
        } finally {
            if (cropped != null && cropped !== bitmap) cropped?.recycle()
            bitmap?.recycle()
            capturedImage.close()
        }
    }

    private fun startAsForeground() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else startForeground(NOTIFICATION_ID, notification)
    }

    private fun buildNotification(): Notification {
        val stopIntent = Intent(this, Mt5VisionCaptureService::class.java).setAction(ACTION_STOP)
        val stopPending = PendingIntent.getService(this, 101, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val openApp = PendingIntent.getActivity(this, 102, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val voicePending = PendingIntent.getActivity(this, 103,
            Intent(this, VoicePermissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL_ID)
            else @Suppress("DEPRECATION") Notification.Builder(this)
        return builder.setSmallIcon(R.drawable.ic_stat_pk)
            .setContentTitle("POVERTY KILLER • ROBOT SCREEN RECORDING")
            .setContentText("Robot rolling screen recording is active.")
            .setStyle(Notification.BigTextStyle().bigText(
                "Robot records a rolling sequence of screen frames in temporary phone memory. Gemini receives one still JPEG screenshot from the existing in-memory recording stream only when requested. Nothing is saved to Gallery."
            ))
            .setContentIntent(openApp)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(android.R.drawable.ic_btn_speak_now, "Voice Talk", voicePending)
            .addAction(android.R.drawable.ic_media_pause, "Stop Recording", stopPending)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Robot screen recording", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun stopCapture() {
        paused = false
        handler?.removeCallbacksAndMessages(null)
        reader?.setOnImageAvailableListener(null, null)
        virtualDisplay?.release()
        virtualDisplay = null
        reader?.close()
        reader = null
        val activeProjection = projection
        projection = null
        try { activeProjection?.unregisterCallback(projectionCallback) } catch (_: Exception) { }
        try { activeProjection?.stop() } catch (_: Exception) { }
        BodyScreenRecordingBuffer.clear()
        BodyScreenFrameCache.clear()
        lastRobotFrameAtMs = 0L
        PovertyKillerRuntimeStatus.setCaptureActive(false, "MT5-only Robot screen recording stopped.")
        MainActivity.dispatchFromRuntime()
        PovertyKillerRuntime.host?.onVisionUnavailable("Gemini screenshot analysis and Robot screen recording stopped.")
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else {
            @Suppress("DEPRECATION") stopForeground(true)
        }
    }

    override fun onDestroy() {
        if (activeInstance === this) activeInstance = null
        stopCapture()
        worker?.quitSafely()
        worker = null
        handler = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun scheduleNextCapture(delayMs: Long, immediate: Boolean = false) {
        val target = handler ?: return
        if (projection == null) return
        if (immediate) immediateCaptureRequested = true
        val effectiveDelay = if (immediateCaptureRequested) 1_000L else delayMs.coerceIn(1_000L, MAX_GEMINI_OBSERVATION_DELAY_MS)
        target.removeCallbacks(sampleRunnable)
        target.postDelayed(sampleRunnable, effectiveDelay)
    }

    companion object {
        @Volatile private var activeInstance: Mt5VisionCaptureService? = null
        fun requestNextCapture(delayMs: Long) {
            activeInstance?.scheduleNextCapture(delayMs)
        }
        fun requestImmediateCapture() {
            activeInstance?.scheduleNextCapture(1_000L, immediate = true)
        }
        fun hasProjectionSession(): Boolean = activeInstance?.projection != null
        const val ACTION_PAUSE = "com.povertykiller.runtime.PAUSE_MT5_VISION"
        const val ACTION_RESUME = "com.povertykiller.runtime.RESUME_MT5_VISION"
        const val ACTION_STOP = "com.povertykiller.runtime.STOP_MT5_VISION"
        const val EXTRA_RESULT_CODE = "projection_result_code"
        const val EXTRA_RESULT_DATA = "projection_result_data"
        private const val CHANNEL_ID = "pk_robot_recording"
        private const val NOTIFICATION_ID = 4101
        private const val PANEL_HIDE_SETTLE_MS = 220L
        private const val MAX_CAPTURE_WIDTH = 1280
        private const val MAX_CAPTURE_HEIGHT = 720
        private const val INITIAL_GEMINI_DELAY_MS = 1_000L
        private const val GEMINI_FRAME_WAIT_RETRY_MS = 250L
        private const val MAX_GEMINI_FRAME_AGE_MS = 2_000L
        private const val MAX_GEMINI_OBSERVATION_DELAY_MS = 300_000L
        private const val ROBOT_FRAME_INTERVAL_MS = 200L
        private const val MAX_FRAME_BYTES = 5 * 1024 * 1024
        private const val ROBOT_JPEG_QUALITY = 68
    }
}
