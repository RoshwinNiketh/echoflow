package com.echoflow.v2.model

import java.util.Locale

enum class PixelHealth { ALL_TRANSPARENT, NEAR_BLACK, NEAR_WHITE, LOW_VARIANCE, NORMAL_VARIANCE }

/** Aggregate grid statistics only: never retains sampled pixels or image bytes. */
data class BitmapPixelHealth(val bitmapWidth: Int, val bitmapHeight: Int, val bitmapConfig: String,
    val hasAlpha: Boolean, val sampledPixelCount: Int, val transparentPixelFraction: Double,
    val opaquePixelFraction: Double, val meanRed: Double, val meanGreen: Double, val meanBlue: Double,
    val meanLuminance: Double, val luminanceMin: Double, val luminanceMax: Double,
    val luminanceVariance: Double, val approximateUniqueColorCount: Int, val pixelHealth: PixelHealth,
    val colorSpace: String? = null, val premultiplied: Boolean? = null) {
    fun describe(): String = "${bitmapWidth}×${bitmapHeight} config=$bitmapConfig hasAlpha=$hasAlpha" +
        "\ncolorSpace=$colorSpace premultiplied=$premultiplied pixelHealth=$pixelHealth" +
        "\nsampledPixelCount=$sampledPixelCount transparentPixelFraction=${f(transparentPixelFraction)}" +
        " opaquePixelFraction=${f(opaquePixelFraction)}" +
        "\nmeanRed=${f(meanRed)} meanGreen=${f(meanGreen)} meanBlue=${f(meanBlue)}" +
        "\nmeanLuminance=${f(meanLuminance)} luminanceMin=${f(luminanceMin)} luminanceMax=${f(luminanceMax)}" +
        "\nluminanceVariance=${f(luminanceVariance)} approximateUniqueColorCount=$approximateUniqueColorCount"
    private fun f(value: Double) = String.format(Locale.ROOT, "%.3f", value)
}

data class RawOcrCounts(val rawTextLength: Int, val rawBlockCount: Int,
    val rawLineCount: Int, val rawElementCount: Int) {
    fun describe() = "rawTextLength=$rawTextLength rawBlockCount=$rawBlockCount" +
        " rawLineCount=$rawLineCount rawElementCount=$rawElementCount"
}

/** Accepted means emitted. Other includes off-screen mapped boxes and the 200-element limit. */
data class OcrRejectionCounts(val inputLineCount: Int, val acceptedLineCount: Int,
    val rejectedBlankCount: Int, val rejectedNoBoundsCount: Int,
    val rejectedInvalidBoundsCount: Int, val rejectedOtherCount: Int) {
    val accountedLineCount: Int get() = acceptedLineCount + rejectedBlankCount + rejectedNoBoundsCount +
        rejectedInvalidBoundsCount + rejectedOtherCount
    fun describe() = "acceptedLineCount=$acceptedLineCount rejectedBlankCount=$rejectedBlankCount" +
        "\nrejectedNoBoundsCount=$rejectedNoBoundsCount rejectedInvalidBoundsCount=$rejectedInvalidBoundsCount" +
        " rejectedOtherCount=$rejectedOtherCount\ninputLineCount=$inputLineCount accountedLineCount=$accountedLineCount"
}

enum class OcrDiagnosticReason {
    PRIMARY_OCR_HAS_LINES, PREPROCESSING_LOST_TEXT, OCR_ZERO_ON_PROCESSED_AND_ORIGINAL,
    GRAPH_FILTERING_DISCARDED_ALL_LINES, PRIMARY_OCR_FAILED, ORIGINAL_OCR_FAILED,
}

/** Benchmark-only counters, excluded from compact graph JSON. Never contains OCR text. */
data class OcrDiagnostics(
    val capturePixelHealth: BitmapPixelHealth? = null,
    val processedPixelHealth: BitmapPixelHealth? = null,
    val processedWidth: Int? = null, val processedHeight: Int? = null,
    val scaleX: Double? = null, val scaleY: Double? = null,
    val rotationDegrees: Int = 0,
    val primaryOcrImage: String = "PROCESSED",
    val primaryRaw: RawOcrCounts? = null,
    val originalFallbackAttempted: Boolean = false,
    val originalFallbackOcrMs: Long? = null,
    val originalRaw: RawOcrCounts? = null,
    val graphOcrImage: String? = null,
    val rejectionCounts: OcrRejectionCounts? = null,
    val diagnosticReason: OcrDiagnosticReason? = null,
    val originalComparison: OcrDiagnosticReason? = null,
    val previewAvailable: Boolean = false,
    val hardwareBufferWidth: Int? = null, val hardwareBufferHeight: Int? = null,
    val captureSamplingMs: Long? = null, val processedSamplingMs: Long? = null, val previewMs: Long? = null,
    val captureSamplingFailed: Boolean = false, val processedSamplingFailed: Boolean = false,
) {
    fun describe(): String = "Screenshot/OCR diagnostics:\nhardwareBuffer=${hardwareBufferWidth ?: "?"}×${hardwareBufferHeight ?: "?"}" +
        "\npreviewAvailable=$previewAvailable\nrotationDegrees=$rotationDegrees" +
        "\ncaptureSamplingMs=$captureSamplingMs processedSamplingMs=$processedSamplingMs previewMs=$previewMs" +
        "\ncaptureSamplingFailed=$captureSamplingFailed processedSamplingFailed=$processedSamplingFailed" +
        "\n\ncapturePixelHealth:\n${capturePixelHealth?.describe() ?: "NOT_MEASURED"}" +
        "\n\nprocessedImage=${processedWidth ?: "?"}×${processedHeight ?: "?"} scaleX=$scaleX scaleY=$scaleY" +
        "\nprocessedPixelHealth:\n${processedPixelHealth?.describe() ?: "NOT_MEASURED"}" +
        "\n\nML Kit primary: primaryOcrImage=$primaryOcrImage\n${primaryRaw?.describe() ?: "NOT_COMPLETED"}" +
        "\n\nOriginal fallback: originalFallbackAttempted=$originalFallbackAttempted" +
        " originalFallbackOcrMs=${originalFallbackOcrMs ?: "NOT_MEASURED"}" +
        "\noriginalRawBlockCount=${originalRaw?.rawBlockCount ?: "NOT_COMPLETED"}" +
        " originalRawLineCount=${originalRaw?.rawLineCount ?: "NOT_COMPLETED"}" +
        " originalRawElementCount=${originalRaw?.rawElementCount ?: "NOT_COMPLETED"}" +
        "\n\nGraph: graphOcrImage=$graphOcrImage\n${rejectionCounts?.describe() ?: "NOT_BUILT"}" +
        "\ndiagnosticReason=${diagnosticReason ?: "NOT_DETERMINED"} originalComparison=$originalComparison"
}
