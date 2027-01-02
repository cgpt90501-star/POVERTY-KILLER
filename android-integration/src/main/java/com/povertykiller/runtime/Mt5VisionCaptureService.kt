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
 * 1) Gemini: the latest direct full-display JPEG is kept briefly in a one-frame memory cache
 *    and sent as one still image when its adaptive observation is due.
 * 2) Robot: its existing bounded rolling evidence buffer remains restricted to MT5 frames.
 *
 * Gemini screenshot delivery does not depend on Android's MT5 accessibility/focus detection.
 * The original display composition, including visible floating windows, is preserved; no
 * chart crop or overlay-hiding step is applied to Gemini's screenshot. Each observation uses
 * one timestamped JPEG screenshot, not a video stream. Robot recording is independent of Gemini response timing.
 * Nothing is written
 * to Gallery or persisted to disk.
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
    @Volatile private var lastGeminiFrameAtMs = 0L
    @Volatile private var lastRejectedForegroundPackage = ""
    private val geminiFrameLock = Any()
    private var latestGeminiJpeg: ByteArray? = null
    private var latestGeminiCapturedAtMs: Long = 0L

    private fun clearLatestGeminiFrame() {
        synchronized(geminiFrameLock) {
            latestGeminiJpeg?.fill(0)
            latestGeminiJpeg = null
            latestGeminiCapturedAtMs = 0L
        }
    }

    private fun latestGeminiScreenshotCopy(): Pair<ByteArray, Long>? =
        synchronized(geminiFrameLock) {
            val jpeg = latestGeminiJpeg?.copyOf() ?: return@synchronized null
            val capturedAt = latestGeminiCapturedAtMs
            if (capturedAt <= 0L) {
                jpeg.fill(0)
                null
            } else jpeg to capturedAt
        }

    private val sampleRunnable = object : Runnable {
        override fun run() {
            if (projection == null || paused) return
            immediateCaptureRequested = false
            // Send the latest direct full-display screenshot, including floating windows and overlays.
            // This cache is deliberately independent of the Robot's MT5-only rolling recording filter.
            val latest = synchronized(geminiFrameLock) {
                val capturedAt = latestGeminiCapturedAtMs
                val copy = latestGeminiJpeg?.copyOf()
                if (copy == null || capturedAt <= 0L ||
                    System.currentTimeMillis() - capturedAt > MAX_GEMINI_FRAME_AGE_MS) {
                    copy?.fill(0)
                    null
                } else copy to capturedAt
            }
            if (latest == null) {
                handler?.postDelayed(this, GEMINI_FRAME_WAIT_RETRY_MS)
                return
            }
            val host = PovertyKillerRuntime.host
            if (host == null) {
                latest.first.fill(0)
                PovertyKillerRuntimeStatus.clearVision("Screen capture is active; Gemini analysis worker is reconnecting.")
                MainActivity.dispatchFromRuntime()
                handler?.postDelayed(this, GEMINI_FRAME_WAIT_RETRY_MS)
                return
            }
            try {
                GeminiCaptureTiming.markScreenshotReceived(System.currentTimeMillis())
                GeminiRobotActivityLog.record("OUT", "SCREEN CAPTURE", "One fresh, unmodified full-display screenshot sent to Gemini for independent visual interpretation.")
                host.onVisionFrame(latest.first, latest.second)
            } catch (error: Exception) {
                latest.first.fill(0)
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
            clearLatestGeminiFrame()
            GeminiCaptureTiming.clear()
            lastRobotFrameAtMs = 0L
            lastGeminiFrameAtMs = 0L
            PovertyKillerRuntimeStatus.setCaptureActive(true, "Screen capture is active; Gemini receives the direct full-display screenshot while Robot rolling evidence remains MT5-only.")
            MainActivity.dispatchFromRuntime()
            GeminiCaptureTiming.markNextScreenshotRequested(INITIAL_GEMINI_DELAY_MS)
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
        clearLatestGeminiFrame()
        GeminiCaptureTiming.clear()
        lastRobotFrameAtMs = 0L
        lastGeminiFrameAtMs = 0L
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
        clearLatestGeminiFrame()
        lastRobotFrameAtMs = 0L
        lastGeminiFrameAtMs = 0L
        attachFrameListener()
        PovertyKillerRuntimeStatus.setCaptureActive(true, "Screen observation resumed using the existing Android capture permission.")
        MainActivity.dispatchFromRuntime()
        handler?.removeCallbacks(sampleRunnable)
        GeminiCaptureTiming.markNextScreenshotRequested(INITIAL_GEMINI_DELAY_MS)
        handler?.postDelayed(sampleRunnable, INITIAL_GEMINI_DELAY_MS)
    }

    /** Captures up to five timestamped frames per second for the Robot's rolling recording. */
    private fun consumeRobotFrame(capturedImage: Image) {
        var bitmap: Bitmap? = null
        var cropped: Bitmap? = null
        try {
            // Gemini gets the direct full-display pixels regardless of Android window focus.
            // The Robot's persistent rolling evidence remains MT5-only below.
            val now = System.currentTimeMillis()
            if (now - lastGeminiFrameAtMs < ROBOT_FRAME_INTERVAL_MS) return
            lastGeminiFrameAtMs = now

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
                throw IllegalStateException("Gemini screenshot encoding failed")
            }
            var bytes = output.toByteArray()
            // Preserve high detail by default; reduce JPEG quality only if a complex
            // full-screen image would exceed the bounded in-memory/API payload size.
            if (bytes.size > MAX_FRAME_BYTES) {
                bytes.fill(0)
                output.reset()
                if (!cropped.compress(Bitmap.CompressFormat.JPEG, FALLBACK_JPEG_QUALITY, output)) {
                    throw IllegalStateException("Gemini screenshot fallback encoding failed")
                }
                bytes = output.toByteArray()
            }
            if (bytes.isEmpty() || bytes.size > MAX_FRAME_BYTES) {
                bytes.fill(0)
                throw IllegalStateException("Full-screen screenshot exceeds the supported image size after compression")
            }
            synchronized(geminiFrameLock) {
                latestGeminiJpeg?.fill(0)
                latestGeminiJpeg = bytes.copyOf()
                latestGeminiCapturedAtMs = now
            }

            val foregroundPackage = Mt5RobotAccessibilityService.visibleMt5Package()
            if (foregroundPackage != RobotInstructionRouter.MT5_PACKAGE) {
                lastRobotFrameAtMs = 0L
                if (foregroundPackage != lastRejectedForegroundPackage) {
                    lastRejectedForegroundPackage = foregroundPackage
                    GeminiRobotActivityLog.record(
                        "INFO", "ROBOT FRAME FILTERED",
                        "The full-display screenshot remains available to Gemini. Non-MT5 frames are excluded only from the Robot's rolling MT5 evidence."
                    )
                }
                bytes.fill(0)
                return
            }
            lastRejectedForegroundPackage = ""
            if (now - lastRobotFrameAtMs < ROBOT_FRAME_INTERVAL_MS) {
                bytes.fill(0)
                return
            }
            lastRobotFrameAtMs = now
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
                "Gemini receives one still JPEG of the current full display when its next observation is due. The screenshot is held briefly in phone memory only. The Robot's separate rolling evidence remains MT5-only. Nothing is saved to Gallery."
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
        clearLatestGeminiFrame()
        GeminiCaptureTiming.clear()
        lastRobotFrameAtMs = 0L
        lastGeminiFrameAtMs = 0L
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
        GeminiCaptureTiming.markNextScreenshotRequested(effectiveDelay)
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
        fun latestGeminiScreenshot(): Pair<ByteArray, Long>? =
            activeInstance?.takeIf { it.projection != null && !it.paused }?.latestGeminiScreenshotCopy()
        const val ACTION_PAUSE = "com.povertykiller.runtime.PAUSE_MT5_VISION"
        const val ACTION_RESUME = "com.povertykiller.runtime.RESUME_MT5_VISION"
        const val ACTION_STOP = "com.povertykiller.runtime.STOP_MT5_VISION"
        const val EXTRA_RESULT_CODE = "projection_result_code"
        const val EXTRA_RESULT_DATA = "projection_result_data"
        private const val CHANNEL_ID = "pk_robot_recording"
        private const val NOTIFICATION_ID = 4101
        private const val PANEL_HIDE_SETTLE_MS = 220L
        private const val MAX_CAPTURE_WIDTH = 1440
        private const val MAX_CAPTURE_HEIGHT = 2560
        private const val INITIAL_GEMINI_DELAY_MS = 1_000L
        private const val GEMINI_FRAME_WAIT_RETRY_MS = 250L
        private const val MAX_GEMINI_FRAME_AGE_MS = 2_000L
        private const val MAX_GEMINI_OBSERVATION_DELAY_MS = 300_000L
        private const val ROBOT_FRAME_INTERVAL_MS = 200L
        private const val MAX_FRAME_BYTES = 8 * 1024 * 1024
        private const val ROBOT_JPEG_QUALITY = 92
        private const val FALLBACK_JPEG_QUALITY = 72
    }
}
