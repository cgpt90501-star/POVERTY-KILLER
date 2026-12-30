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

/**
 * Independent, user-started Robot runtime.
 *
 * It never receives MT5 screenshots and never invokes the AI host method.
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


    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        createNotificationChannel()
        thread = HandlerThread("PK-Robot-Background").also { it.start() }
        handler = Handler(thread!!.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSafely()
            return START_NOT_STICKY
        }
        if (stopping) return START_NOT_STICKY
        if (!PovertyKillerRuntimeStatus.snapshot().canStartAutomatic) {
            PovertyKillerRuntime.host?.onRobotRuntimeState(false, "Automatic analysis blocked: AI chart and Robot runner are not both ready.")
            stopSelf()
            return START_NOT_STICKY
        }
        startAsForeground()
        running = true
        acquireBoundedWakeLock()
        PovertyKillerRuntime.host?.onRobotRuntimeState(true, "Robot background service started by user.")
        // Robot actions are dispatched immediately from validated Gemini responses.
        // This service only keeps the user-started runtime alive; it does not poll for commands.
        // Never auto-restart trading after process death or device reboot.
        return START_NOT_STICKY
    }

    private fun acquireBoundedWakeLock() {
        try {
            val power = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PovertyKiller:RobotRuntime")
            wakeLock?.setReferenceCounted(false)
            wakeLock?.acquire(WAKELOCK_REFRESH_MS)
            handler?.postDelayed(object : Runnable {
                override fun run() {
                    if (stopping) return
                    try {
                        if (wakeLock?.isHeld == true) wakeLock?.release()
                        wakeLock?.acquire(WAKELOCK_REFRESH_MS)
                    } catch (_: Exception) {
                        PovertyKillerRuntime.host?.onRobotRuntimeState(
                            true, "Wake lock refresh failed; Android may pause background work."
                        )
                    }
                    handler?.postDelayed(this, WAKELOCK_REFRESH_MS / 2)
                }
            }, WAKELOCK_REFRESH_MS / 2)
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
            .setContentText("Independent background Robot service. Waiting for fresh MT5 screen evidence.")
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
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) { }
        wakeLock = null
        PovertyKillerRuntime.host?.onRobotRuntimeState(false, "Robot background service stopped.")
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
        const val ACTION_STOP = "com.povertykiller.runtime.STOP_ROBOT_BACKGROUND"
        private const val CHANNEL_ID = "pk_robot_runtime"
        private const val NOTIFICATION_ID = 4102
        private const val WAKELOCK_REFRESH_MS = 10 * 60 * 1000L
    }
}
