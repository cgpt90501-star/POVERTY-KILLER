package com.povertykiller.runtime

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Independent, user-started Robot body runtime.
 *
 * It never receives Gemini still screenshots and never invokes the AI host method.
 * It does not poll for owner commands; it consumes the bounded Robot recording stream
 * and runs local OCR while the independent voice command service remains available.
 * The Application adapter must obtain a fresh, validated RobotSnapshot and
 * pass it to Gemini's visible-screen Robot runner. Missing/stale screen
 * evidence or unavailable Android accessibility must produce WAIT.
 */
class RobotBackgroundService : Service() {
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var wakeLock: PowerManager.WakeLock? = null
    @Volatile private var stopping = false
    @Volatile private var running = false
    private var screenTextRecognizer: BodyScreenTextRecognizer? = null
    @Volatile private var lastTrainingStartAttemptAtMs = 0L
    @Volatile private var lastOcrSequence = 0L
    @Volatile private var lastOcrAtMs = 0L
    private val ocrBusy = AtomicBoolean(false)

    /** Refreshes the bounded wake lock only while the Robot is actively running. */
    private val wakeLockRefresh = object : Runnable {
        override fun run() {
            if (stopping || !running) return
            try {
                wakeLock?.acquire(WAKELOCK_REFRESH_MS)
            } catch (_: Exception) {
                PovertyKillerRuntime.host?.onRobotRuntimeState(
                    true, "Wake lock refresh failed; Android may pause background work."
                )
            }
            if (!stopping && running) {
                handler?.postDelayed(this, WAKELOCK_REFRESH_MS / 2)
            }
        }
    }

    private val bodyObserver = object : Runnable {
        override fun run() {
            if (stopping || !running) return
            maybeStartGeminiBodyTraining()
            val frame = BodyScreenRecordingBuffer.latest()
            val recognizer = screenTextRecognizer
            if (frame != null) {
                if (frame.sequence > lastOcrSequence && recognizer != null &&
                    System.currentTimeMillis() - lastOcrAtMs >= LOCAL_OCR_INTERVAL_MS &&
                    ocrBusy.compareAndSet(false, true)) {
                    lastOcrSequence = frame.sequence
                    lastOcrAtMs = System.currentTimeMillis()
                    val packageName = Mt5RobotAccessibilityService.activePackage().ifBlank { "SCREEN_CAPTURE" }
                    try {
                        recognizer.recognize(frame.jpeg, onResult = { visibleText ->
                            try {
                                if (visibleText.isNotBlank()) {
                                    BodyRuntimeCoordinator.onScreenObservation(applicationContext, packageName, visibleText)
                                }
                            } finally {
                                ocrBusy.set(false)
                            }
                        }, onFailure = { detail ->
                            GeminiRobotActivityLog.record("IN", "ROBOT LOCAL EYES", detail)
                            ocrBusy.set(false)
                        })
                    } catch (error: Exception) {
                        ocrBusy.set(false)
                        GeminiRobotActivityLog.record("IN", "ROBOT LOCAL EYES", "OCR dispatch failed: " + error.javaClass.simpleName)
                    } finally {
                        frame.jpeg.fill(0)
                    }
                } else {
                    frame.jpeg.fill(0)
                }
            }
            val hands = if (Mt5RobotAccessibilityService.isConnected()) "connected" else "not connected"
            val recording = BodyScreenRecordingBuffer.status()
            PovertyKillerRuntimeStatus.setRobotRunning(true, "Robot body active. Rolling screen recording: $recording. Android hands: $hands. Local screen text reading is active.")
            com.povertykiller.app.MainActivity.dispatchFromRuntime()
            handler?.postDelayed(this, BODY_OBSERVER_INTERVAL_MS)
        }
    }


    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        createNotificationChannel()
        thread = HandlerThread("PK-Robot-Background").also { it.start() }
        handler = Handler(thread!!.looper)
        BodyRuntimeCoordinator.initialize(applicationContext)
        screenTextRecognizer = BodyScreenTextRecognizer()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSafely()
                return START_NOT_STICKY
            }
            ACTION_PAUSE -> {
                pauseSafely()
                return START_STICKY
            }
            ACTION_RESUME, ACTION_START, null -> {
                resumeSafely()
                return START_STICKY
            }
            else -> return START_NOT_STICKY
        }
    }

    /** Pause local observation without destroying the service or its runtime wiring. */
    private fun pauseSafely() {
        if (!running) return
        running = false
        handler?.removeCallbacks(bodyObserver)
        handler?.removeCallbacks(wakeLockRefresh)
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Exception) { }
        wakeLock = null
        PovertyKillerRuntimeStatus.setRobotRunning(false, "Robot paused from the floating control. Service remains available for resume.")
        com.povertykiller.app.MainActivity.dispatchFromRuntime()
    }

    /** Resume from the floating control without opening the app or requesting permissions again. */
    private fun resumeSafely() {
        if (stopping) stopping = false
        if (!running) {
            startAsForeground()
            running = true
            acquireBoundedWakeLock()
            PovertyKillerRuntimeStatus.setRobotRunning(true, "System B body is running independently. Robot resumed from the floating control using the existing screen session.")
            com.povertykiller.app.MainActivity.dispatchFromRuntime()
            handler?.removeCallbacks(bodyObserver)
            handler?.post(bodyObserver)
        }
    }

    /** Start the existing 50-question lesson automatically once the Robot, MT5 capture and hands are ready. */
    private fun maybeStartGeminiBodyTraining() {
        val now = System.currentTimeMillis()
        if (now - lastTrainingStartAttemptAtMs < TRAINING_START_RETRY_MS) return
        val state = GeminiBodyTrainingEngine.status(applicationContext)
        val status = state.optString("status", "NOT_STARTED")
        if (status !in setOf("NOT_STARTED", "PAUSED") || state.optInt("completed", 0) >= 50) return
        val keyStore = GeminiApiKeyStore(applicationContext)
        if (!keyStore.hasKey() || !PovertyKillerRuntimeStatus.snapshot().captureActive ||
            !Mt5RobotAccessibilityService.isConnected()
        ) return
        lastTrainingStartAttemptAtMs = now
        val result = GeminiBodyTrainingEngine.start(applicationContext, keyStore)
        if (!result.optBoolean("ok", false)) {
            GeminiRobotActivityLog.record("IN", "ROBOT TRAINING WAIT", result.optString("message").take(180))
        } else {
            GeminiRobotActivityLog.record("IN", "ROBOT TRAINING", "Automatically started/resumed the existing 50-question body training.")
        }
    }

    private fun acquireBoundedWakeLock() {
        try {
            val power = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PovertyKiller:RobotRuntime")
            wakeLock?.setReferenceCounted(false)
            wakeLock?.acquire(WAKELOCK_REFRESH_MS)
            handler?.removeCallbacks(wakeLockRefresh)
            handler?.postDelayed(wakeLockRefresh, WAKELOCK_REFRESH_MS / 2)
        } catch (_: Exception) {
            PovertyKillerRuntime.host?.onRobotRuntimeState(
                true, "Wake lock unavailable; background continuity may be reduced."
            )
        }
    }

    private fun startAsForeground() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(): Notification {
        val startIntent = Intent(this, RobotBackgroundService::class.java).setAction(ACTION_START)
        val startPending = PendingIntent.getService(
            this, 101, startIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, RobotBackgroundService::class.java).setAction(ACTION_STOP)
        val stopPending = PendingIntent.getService(
            this, 102, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("POVERTY KILLER — Robot running")
            .setContentText("Independent Robot body. Screen recording and local eyes are available without Gemini.")
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_play, "Start Robot", startPending)
            .addAction(android.R.drawable.ic_media_pause, "Stop Robot", stopPending)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(
                CHANNEL_ID, "Robot background operation", NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun stopSafely() {
        stopping = true
        running = false
        handler?.removeCallbacksAndMessages(null)
        screenTextRecognizer?.close()
        screenTextRecognizer = null
        lastOcrSequence = 0L
        lastOcrAtMs = 0L
        ocrBusy.set(false)
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) { }
        wakeLock = null
        PovertyKillerRuntimeStatus.setRobotRunning(false, "Robot body stopped.")
        com.povertykiller.app.MainActivity.dispatchFromRuntime()
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    override fun onDestroy() {
        stopSafely()
        if (activeInstance === this) activeInstance = null
        thread?.quitSafely()
        thread = null
        handler = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        @Volatile private var activeInstance: RobotBackgroundService? = null

        fun isRunning(): Boolean = activeInstance?.running == true

        const val ACTION_START = "com.povertykiller.runtime.START_ROBOT_BACKGROUND"
        const val ACTION_PAUSE = "com.povertykiller.runtime.PAUSE_ROBOT_BACKGROUND"
        const val ACTION_RESUME = "com.povertykiller.runtime.RESUME_ROBOT_BACKGROUND"
        const val ACTION_STOP = "com.povertykiller.runtime.STOP_ROBOT_BACKGROUND"
        private const val CHANNEL_ID = "pk_robot_runtime"
        private const val NOTIFICATION_ID = 4102
        private const val WAKELOCK_REFRESH_MS = 10 * 60 * 1000L
        private const val BODY_OBSERVER_INTERVAL_MS = 200L
        private const val LOCAL_OCR_INTERVAL_MS = 1_000L
        private const val TRAINING_START_RETRY_MS = 5_000L
    }
}
