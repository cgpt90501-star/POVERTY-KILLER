package com.povertykiller.runtime

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.util.Locale

/**
 * Voice conversation shell. Speech is routed only to the AI conversation port;
 * it cannot directly create or execute Robot instructions.
 */
class VoiceConversationActivity : Activity(), TextToSpeech.OnInitListener {
    private var recognizer: SpeechRecognizer? = null
    private var speaker: TextToSpeech? = null
    private lateinit var status: TextView
    private lateinit var transcript: TextView
    private var ttsReady = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        active = this
        speaker = TextToSpeech(this, this)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 24, 28, 24)
            setBackgroundColor(0xFF111722.toInt())
        }
        status = TextView(this).apply { text = "POVERTY KILLER VOICE"; setTextColor(0xFFF5B301.toInt()); textSize = 18f }
        transcript = TextView(this).apply { text = "Tap LISTEN and ask about the chart."; setTextColor(0xFFFFFFFF.toInt()); textSize = 15f; setPadding(0, 18, 0, 18) }
        layout.addView(status); layout.addView(transcript)
        layout.addView(Button(this).apply { text = "LISTEN"; setOnClickListener { listen() } })
        layout.addView(Button(this).apply { text = "CLOSE"; setOnClickListener { finish() } })
        setContentView(layout)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_AUDIO)
        }
    }

    private fun listen() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            status.text = "Microphone permission is required."
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            status.text = "Speech recognition is not available on this device."
            return
        }
        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).also { speech ->
            speech.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { status.text = "Listening…" }
                override fun onBeginningOfSpeech() { status.text = "Listening…" }
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() { status.text = "Thinking…" }
                override fun onError(error: Int) { status.text = "Voice input stopped. Tap LISTEN to try again." }
                override fun onResults(results: Bundle?) {
                    val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    if (spoken.isBlank()) { status.text = "I did not hear a clear question."; return }
                    transcript.text = "You: $spoken"
                    val reply = PovertyKillerRuntime.host?.onVoiceMessage(spoken)
                        ?: "I heard you, but the AI brain is not connected yet. I cannot analyse the chart until it is connected."
                    transcript.append("\n\nPOVERTY KILLER: $reply")
                    status.text = "Conversation response"
                    if (ttsReady) speaker?.speak(reply, TextToSpeech.QUEUE_FLUSH, null, "pk_voice_reply")
                }
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            }
            speech.startListening(request)
        }
    }

    override fun onInit(statusCode: Int) {
        ttsReady = statusCode == TextToSpeech.SUCCESS
        if (ttsReady) speaker?.language = Locale.getDefault()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_AUDIO && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) listen()
        else status.text = "Microphone permission was not granted."
    }

    override fun onDestroy() {
        if (active === this) active = null
        recognizer?.destroy()
        recognizer = null
        speaker?.stop()
        speaker?.shutdown()
        speaker = null
        super.onDestroy()
    }

    companion object {
        private const val REQUEST_AUDIO = 7204
        @Volatile private var active: VoiceConversationActivity? = null
        val isActive: Boolean get() = active != null
        fun stopActive() {
            val current = active ?: return
            current.runOnUiThread { current.finish() }
        }
    }
}
