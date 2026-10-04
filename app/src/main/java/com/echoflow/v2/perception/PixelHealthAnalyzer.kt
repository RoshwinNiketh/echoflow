package com.echoflow.v2.perception

import com.echoflow.v2.model.*

/** Pure, bounded sampling. The callback's pixel is consumed immediately, never retained. */
object PixelHealthAnalyzer {
    const val GRID_EDGE = 32
    fun measure(width: Int, height: Int, config: String, hasAlpha: Boolean,
        pixelAt: (Int, Int) -> Int): BitmapPixelHealth {
        require(width > 0 && height > 0)
        val columns = minOf(width, GRID_EDGE)
        val rows = minOf(height, GRID_EDGE)
        var count = 0; var transparent = 0; var opaque = 0
        var redSum = 0.0; var greenSum = 0.0; var blueSum = 0.0
        var mean = 0.0; var m2 = 0.0; var low = 255.0; var high = 0.0
        val buckets = BooleanArray(512) // Eight buckets per RGB channel.
        fun coordinate(index: Int, samples: Int, extent: Int): Int =
            if (samples == 1) (extent - 1) / 2 else (index.toLong() * (extent - 1) / (samples - 1)).toInt()
        for (row in 0 until rows) for (column in 0 until columns) {
            val argb = pixelAt(coordinate(column, columns, width), coordinate(row, rows, height))
            val alpha = (argb ushr 24) and 255
            val red = (argb ushr 16) and 255; val green = (argb ushr 8) and 255; val blue = argb and 255
            count++; if (alpha == 0) transparent++; if (alpha == 255) opaque++
            redSum += red; greenSum += green; blueSum += blue
            buckets[((red shr 5) shl 6) or ((green shr 5) shl 3) or (blue shr 5)] = true
            val luminance = .2126 * red + .7152 * green + .0722 * blue
            low = minOf(low, luminance); high = maxOf(high, luminance)
            val delta = luminance - mean; mean += delta / count; m2 += delta * (luminance - mean)
        }
        val transparentFraction = transparent.toDouble() / count
        val variance = (m2 / count).coerceAtLeast(0.0)
        val health = when {
            transparentFraction >= .99 -> PixelHealth.ALL_TRANSPARENT
            mean <= 8 && high <= 24 -> PixelHealth.NEAR_BLACK
            mean >= 247 && low >= 231 -> PixelHealth.NEAR_WHITE
            variance < 16 -> PixelHealth.LOW_VARIANCE
            else -> PixelHealth.NORMAL_VARIANCE
        }
        return BitmapPixelHealth(width, height, config, hasAlpha, count, transparentFraction,
            opaque.toDouble() / count, redSum / count, greenSum / count, blueSum / count,
            mean, low, high, variance, buckets.count { it }, health)
    }
}

object OriginalOcrFallbackPolicy {
    fun shouldAttempt(rawLineCount: Int?, alreadyAttempted: Boolean, cancelled: Boolean = false): Boolean =
        rawLineCount == 0 && !alreadyAttempted && !cancelled
}
