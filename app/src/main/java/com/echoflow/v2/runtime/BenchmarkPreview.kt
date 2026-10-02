package com.echoflow.v2.runtime

import android.graphics.Bitmap
import kotlin.math.roundToInt

/** Only the explicit benchmark retains this small bitmap. No file/network codec exists. */
class BenchmarkPreview private constructor(private val bitmap: Bitmap, val runId: Long) : AutoCloseable {
    fun displayCopy(): Bitmap? = bitmap.copy(Bitmap.Config.ARGB_8888, false)
    override fun close() { if (!bitmap.isRecycled) bitmap.recycle() }

    companion object {
        const val MAX_PREVIEW_LONG_EDGE = 600
        @android.annotation.SuppressLint("UseKtx")
        fun from(source: Bitmap, runId: Long = 0): BenchmarkPreview {
            val scale = minOf(1.0, MAX_PREVIEW_LONG_EDGE.toDouble() / maxOf(source.width, source.height))
            val width = maxOf(1, (source.width * scale).roundToInt())
            val height = maxOf(1, (source.height * scale).roundToInt())
            val scaled = Bitmap.createScaledBitmap(source, width, height, true)
            // createScaledBitmap may return source. A preview must never alias the OCR bitmap.
            if (scaled !== source) return BenchmarkPreview(scaled, runId)
            return BenchmarkPreview(source.copy(Bitmap.Config.ARGB_8888, false)
                ?: throw IllegalStateException("Preview allocation failed"), runId)
        }
    }
}
