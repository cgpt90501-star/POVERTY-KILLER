package com.povertykiller.runtime

import android.graphics.BitmapFactory
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/** On-device OCR consumer for frames from the Robot's rolling screen recording. */
class BodyScreenTextRecognizer {
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    @Volatile private var closed = false

    fun recognize(jpeg: ByteArray, onResult: (String) -> Unit, onFailure: (String) -> Unit = {}) {
        if (closed || jpeg.isEmpty()) return
        val bitmap = try { BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) } catch (_: Exception) { null }
        if (bitmap == null) {
            onFailure("Robot could not decode a recorded screen frame.")
            return
        }
        try {
            recognizer.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { result -> if (!closed) onResult(result.text.take(6000)) }
                .addOnFailureListener { error ->
                    if (!closed) onFailure("On-device screen text reading failed: ${error.javaClass.simpleName}.")
                }
                .addOnCompleteListener { bitmap.recycle() }
        } catch (error: Exception) {
            bitmap.recycle()
            onFailure("Robot OCR could not start: ${error.javaClass.simpleName}.")
        }
    }

    fun close() {
        closed = true
        try { recognizer.close() } catch (_: Exception) { }
    }
}
