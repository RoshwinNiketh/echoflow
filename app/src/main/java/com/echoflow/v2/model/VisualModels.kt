package com.echoflow.v2.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

@Serializable
data class VisualRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = (right.toLong() - left).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
    val height: Int get() = (bottom.toLong() - top).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
    val centerX: Float get() = (left.toDouble() + right).toFloat() / 2f
    val centerY: Float get() = (top.toDouble() + bottom).toFloat() / 2f
    val isEmpty: Boolean get() = right <= left || bottom <= top
    fun contains(x: Float, y: Float): Boolean = !isEmpty && x >= left && x < right && y >= top && y < bottom
    fun clamp(screenWidth: Int, screenHeight: Int): VisualRect {
        require(screenWidth > 0 && screenHeight > 0)
        return VisualRect(left.coerceIn(0, screenWidth), top.coerceIn(0, screenHeight),
            right.coerceIn(0, screenWidth), bottom.coerceIn(0, screenHeight))
    }
    fun normalized(screenWidth: Int, screenHeight: Int): NormalizedRect {
        val r = clamp(screenWidth, screenHeight)
        require(!r.isEmpty)
        return NormalizedRect(r.left.toFloat() / screenWidth, r.top.toFloat() / screenHeight,
            r.right.toFloat() / screenWidth, r.bottom.toFloat() / screenHeight)
    }
}

@Serializable
data class NormalizedRect(val left: Float, val top: Float, val right: Float, val bottom: Float)

/** Actual dimensions, including rounding; scale is processed pixels / original pixels. */
@Serializable
data class ImageGeometry(val originalWidth: Int, val originalHeight: Int,
    val processedWidth: Int, val processedHeight: Int,
    val screenWidth: Int = originalWidth, val screenHeight: Int = originalHeight,
    val originX: Int = 0, val originY: Int = 0) {
    init { require(originalWidth > 0 && originalHeight > 0 && processedWidth > 0 && processedHeight > 0 &&
        screenWidth > 0 && screenHeight > 0) }
    val scaleX: Double get() = processedWidth.toDouble() / originalWidth
    val scaleY: Double get() = processedHeight.toDouble() / originalHeight
    val captureBounds: VisualRect get() = VisualRect(originX, originY, originX + originalWidth, originY + originalHeight)
    fun toOriginal(r: VisualRect): VisualRect = VisualRect(
        (floor(r.left / scaleX).coerceIn(0.0, originalWidth.toDouble()) + originX).coerceIn(0.0, screenWidth.toDouble()).toInt(),
        (floor(r.top / scaleY).coerceIn(0.0, originalHeight.toDouble()) + originY).coerceIn(0.0, screenHeight.toDouble()).toInt(),
        (ceil(r.right / scaleX).coerceIn(0.0, originalWidth.toDouble()) + originX).coerceIn(0.0, screenWidth.toDouble()).toInt(),
        (ceil(r.bottom / scaleY).coerceIn(0.0, originalHeight.toDouble()) + originY).coerceIn(0.0, screenHeight.toDouble()).toInt())

    companion object {
        const val MAX_OCR_LONG_EDGE = 1800
        fun forScreen(width: Int, height: Int): ImageGeometry {
            require(width > 0 && height > 0)
            val scale = minOf(1.0, MAX_OCR_LONG_EDGE.toDouble() / maxOf(width, height))
            return ImageGeometry(width, height, maxOf(1, (width * scale).roundToInt()),
                maxOf(1, (height * scale).roundToInt()))
        }
    }
}

@Serializable enum class VisualElementKind { TEXT }

/** IDs are local to this graph; geometry grants no authority to perform an action. */
@Serializable
data class VisualElement(val id: Int, val kind: VisualElementKind, val text: String,
    val bounds: VisualRect, val normalizedBounds: NormalizedRect)

@Serializable
data class PerceptionTimings(val captureMs: Long = 0, val preprocessMs: Long = 0,
    val ocrMs: Long = 0, val graphMs: Long = 0, val totalMs: Long = 0, val spatialGraphMs: Long = 0)

/** Separate V2 diagnostic schema, never a codec for V1 canonical snapshots. Memory only. */
@Serializable
data class VisualUiGraph(val schemaVersion: Int = 1, val capturedAtEpochMs: Long,
    val targetPackage: String?, val screenWidth: Int, val screenHeight: Int,
    val processedWidth: Int, val processedHeight: Int, val scaleX: Double, val scaleY: Double,
    val elements: List<VisualElement>, val timings: PerceptionTimings,
    val truncatedElements: Int = 0,
    val capturedImageWidth: Int = screenWidth, val capturedImageHeight: Int = screenHeight,
    val captureBounds: VisualRect = VisualRect(0, 0, screenWidth, screenHeight)) {
    fun compactJson(): String = JSON.encodeToString(this)
    companion object { private val JSON = Json { encodeDefaults = true } }
}

enum class PerceptionFailure {
    PROTECTED_APP, SENSITIVE_STATE, PROJECTION_PRIVACY_BLOCKED, FRESH_PERCEPTION_REQUIRED,
    CAPTURE_MASKED_CLICKABLE, CAPTURE_MASK_EVIDENCE_INVALID,
    DISPLAY_CAPTURE_GEOMETRY_UNAVAILABLE, DISPLAY_CAPTURE_GEOMETRY_CHANGED,
    TARGET_CROP_OUT_OF_DISPLAY, CAPTURE_WINDOW_EVENT, CAPTURE_OVERLAY_INTERSECTION,
    CAPTURE_OCCLUDED, CAPTURE_SECURE_PROBE_FAILED, CAPTURE_TRANSACTION_EXPIRED,
    SERVICE_NOT_CONNECTED, UNSUPPORTED_API, BUSY, INVALID_TARGET, LAUNCH_FAILED,
    TARGET_NOT_READY, TARGET_CHANGED, SAFETY_REJECTED, V1_SESSION_ACTIVE,
    TARGET_FOREGROUND_LOST, TARGET_WINDOW_TIMEOUT,
    SCREENSHOT_INTERNAL_ERROR, SCREENSHOT_NO_ACCESS, SCREENSHOT_INTERVAL_TOO_SHORT,
    SCREENSHOT_INVALID_DISPLAY, SCREENSHOT_SECURE_WINDOW, SCREENSHOT_INVALID_WINDOW,
    SCREENSHOT_UNKNOWN_ERROR, BITMAP_CONVERSION_FAILED, BITMAP_GEOMETRY_MISMATCH, PREPROCESS_FAILED, OCR_FAILED,
    EMPTY_RESULT, FLAT_GRAPH_FAILED, TIMEOUT, CANCELLED,
}

sealed class VisualPerceptionResult {
    abstract val run: PerceptionRunDiagnostics
    data class Success(val graph: VisualUiGraph, val diagnostics: CaptureDiagnostics? = null,
        val spatialGraph: SpatialUiGraph? = null, val spatialGraphFailure: SpatialGraphFailure? = null,
        override val run: PerceptionRunDiagnostics = PerceptionRunDiagnostics()) : VisualPerceptionResult() {
        fun withTimings(timings: PerceptionTimings): Success {
            val updated = graph.copy(timings = timings)
            return copy(graph = updated, spatialGraph = spatialGraph?.copy(visualGraph = updated))
        }
    }
    data class Failure(val reason: PerceptionFailure, val message: String,
        val timings: PerceptionTimings? = null, val diagnostics: CaptureDiagnostics? = null,
        override val run: PerceptionRunDiagnostics = PerceptionRunDiagnostics()) : VisualPerceptionResult()
}
