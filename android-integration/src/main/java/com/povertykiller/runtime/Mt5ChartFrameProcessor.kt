package com.povertykiller.runtime

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream

/**
 * Produces the system-owned live candle-window frame from the existing MediaProjection
 * recording frame. The original full frame remains in BodyScreenRecordingBuffer for the
 * existing Robot/Gemini evidence path; only this display copy is cropped.
 *
 * Ratios exclude the MT5 top controls and the lower indicator/RSI area. No candles are
 * synthesized, interpolated, redrawn or duplicated: the cropped pixels are the real MT5 frame.
 */
internal object Mt5ChartFrameProcessor {
    private const val CHART_TOP_RATIO = 0.145f
    private const val CHART_BOTTOM_RATIO = 0.675f
    private const val JPEG_QUALITY = 92

    fun cropForDisplay(fullFrameJpeg: ByteArray): ByteArray? {
        if (fullFrameJpeg.isEmpty()) return null
        var source: Bitmap? = null
        var crop: Bitmap? = null
        return try {
            source = BitmapFactory.decodeByteArray(fullFrameJpeg, 0, fullFrameJpeg.size) ?: return null
            if (source.width < 2 || source.height < 4) return null
            val top = (source.height * CHART_TOP_RATIO).toInt().coerceIn(0, source.height - 2)
            val bottom = (source.height * CHART_BOTTOM_RATIO).toInt().coerceIn(top + 1, source.height)
            val displayBitmap = Bitmap.createBitmap(source, 0, top, source.width, bottom - top)
            crop = displayBitmap
            ByteArrayOutputStream().use { output ->
                if (!displayBitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output)) null
                else output.toByteArray()
            }
        } catch (_: Exception) {
            null
        } finally {
            crop?.recycle()
            source?.recycle()
        }
    }
}
