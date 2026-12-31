package com.povertykiller.runtime

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.content.ContextCompat
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Background, user-started voice conversation. It never opens an Activity over MT5.
 * Spoken conversation is sent to Gemini and its reply is read aloud; explicit
 * Robot tasks returned by Gemini continue through the shared visual task pipeline.
 */
class VoiceConversationService : Service(), TextToSpeech.OnInitListener {
    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var speaker: TextToSpeech? = null
    private var ttsReady = false
    private var listening = false
    private var speaking = false
    private var stopped = false
    private val commandExecutor = Executors.newSingleThreadExecutor { task -> Thread(task, "PK-Gemini-Voice").apply { isDaemon = true } }
    private val geminiChat by lazy { GeminiGuidanceChatClient(GeminiApiKeyStore(applicationContext), GeminiGuidanceMemory(applicationContext)) }

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startAsForeground()
        active = true
        speaker = TextToSpeech(this, this).also { tts ->
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) { speaking = true }
                override fun onDone(utteranceId: String?) {
                    speaking = false
                    if (!stopped) handler.post { beginListening() }
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    speaking = false
                    if (!stopped) handler.post { beginListening() }
                }
            })
        }
        handler.post { beginListening() }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "POVERTY KILLER voice", NotificationManager.IMPORTANCE_LOW)
                    .apply { description = "Shows when the background voice conversation is listening." }
            )
        }
    }

    private fun startAsForeground() {
        val stopIntent = PendingIntent.getService(
            this, 741, Intent(this, VoiceConversationService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val notification = builder
            .setSmallIcon(com.povertykiller.app.R.drawable.ic_stat_pk)
            .setContentTitle("POVERTY KILLER voice is active")
            .setContentText("You can keep MT5 in front and speak to the voice control.")
            .addAction(Notification.Action.Builder(null, "STOP VOICE", stopIntent).build())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else startForeground(NOTIFICATION_ID, notification)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) stopSelf()
        return START_NOT_STICKY
    }

    private fun beginListening() {
        if (stopped || listening || speaking) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            updateNotification("Microphone permission is needed. Open POVERTY KILLER once to grant it.")
            stopSelf()
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            updateNotification("Speech recognition is unavailable on this device.")
            stopSelf()
            return
        }
        try {
            recognizer?.destroy()
            recognizer = SpeechRecognizer.createSpeechRecognizer(applicationContext).also { speech ->
                speech.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: android.os.Bundle?) { listening = true; updateNotification("Listening — speak naturally.") }
                    override fun onBeginningOfSpeech() { listening = true }
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() { listening = false; updateNotification("Preparing a reply…") }
                    override fun onError(error: Int) {
                        listening = false
                        if (!stopped) handler.postDelayed({ beginListening() }, 900)
                    }
                    override fun onResults(results: android.os.Bundle?) {
                        listening = false
                        val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                        if (spoken.isBlank()) { handler.postDelayed({ beginListening() }, 500); return }
                        updateNotification("Body is handling your command…")
                        commandExecutor.execute {
                            val reply = try { geminiChat.send(spoken) }
                            catch (error: Exception) {
                                "The body could not complete that command: " + (error.message ?: error.javaClass.simpleName).take(160)
                            }
                            handler.post {
                                if (!stopped) {
                                    updateNotification("Body handled: " + spoken.take(55))
                                    if (ttsReady) {
                                        speaker?.speak(reply, TextToSpeech.QUEUE_FLUSH, null, UTTERANCE_ID)
                                    } else handler.postDelayed({ beginListening() }, 500)
                                }
                            }
                        }
                    }
                    override fun onPartialResults(partialResults: android.os.Bundle?) {}
                    override fun onEvent(eventType: Int, params: android.os.Bundle?) {}
                })
                val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                }
                speech.startListening(request)
            }
        } catch (_: Exception) {
            listening = false
            handler.postDelayed({ if (!stopped) beginListening() }, 1500)
        }
    }

    private fun updateNotification(message: String) {
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL_ID)
            else @Suppress("DEPRECATION") Notification.Builder(this)
        val stopIntent = PendingIntent.getService(
            this, 741, Intent(this, VoiceConversationService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = builder.setSmallIcon(com.povertykiller.app.R.drawable.ic_stat_pk)
            .setContentTitle("POVERTY KILLER voice is active")
            .setContentText(message.take(110))
            .addAction(Notification.Action.Builder(null, "STOP VOICE", stopIntent).build())
            .setOngoing(true).setOnlyAlertOnce(true).build()
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
    }

    override fun onInit(status: Int) {
        ttsReady = status == TextToSpeech.SUCCESS
        if (ttsReady) {
            speaker?.language = Locale.getDefault()
            if (!listening && !stopped) handler.post { beginListening() }
        }
    }

    override fun onDestroy() {
        stopped = true
        active = false
        handler.removeCallbacksAndMessages(null)
        try { recognizer?.cancel(); recognizer?.destroy() } catch (_: Exception) {}
        recognizer = null
        try { speaker?.stop(); speaker?.shutdown() } catch (_: Exception) {}
        speaker = null
        commandExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_STOP = "com.povertykiller.runtime.action.STOP_VOICE"
        private const val CHANNEL_ID = "pk_voice_session"
        private const val NOTIFICATION_ID = 4104
        private const val UTTERANCE_ID = "pk_voice_reply"
        @Volatile var active: Boolean = false
            private set
        fun isRunning() = active
    }
}
