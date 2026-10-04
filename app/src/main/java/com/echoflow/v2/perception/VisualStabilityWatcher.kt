package com.echoflow.v2.perception

import com.echoflow.v2.model.FinalFrameReason
import com.echoflow.v2.model.StabilityDiagnostics
import kotlin.math.abs
import kotlin.math.roundToInt

/** Ephemeral, non-serializable luminance grid. No access to its bytes outside comparison. */
class FrameSignature private constructor(val width: Int, val height: Int, private val luminance: ByteArray) {
    fun difference(other: FrameSignature): Double? {
        if (width != other.width || height != other.height) return null
        var sum = 0L
        for (i in luminance.indices) sum += abs((luminance[i].toInt() and 255) - (other.luminance[i].toInt() and 255))
        return sum.toDouble() / luminance.size / 255.0
    }
    companion object {
        const val STABILITY_SAMPLE_WIDTH = 64
        const val MAX_SAMPLE_EDGE = 256 // Bounds unusually tall/narrow windows too.
        /** Deterministic center samples; no full-size pixel array or extra Android bitmap. */
        fun fromPixels(width: Int, height: Int, pixelAt: (Int, Int) -> Int): FrameSignature {
            require(width > 0 && height > 0)
            val scale = minOf(1.0, STABILITY_SAMPLE_WIDTH.toDouble() / width, MAX_SAMPLE_EDGE.toDouble() / height)
            val columns = maxOf(1, (width * scale).roundToInt())
            val rows = maxOf(1, (height * scale).roundToInt())
            val bytes = ByteArray(columns * rows)
            for (y in 0 until rows) for (x in 0 until columns) {
                val px = (((x + .5) * width / columns).toInt()).coerceAtMost(width - 1)
                val py = (((y + .5) * height / rows).toInt()).coerceAtMost(height - 1)
                val argb = pixelAt(px, py)
                val r = (argb ushr 16) and 255; val g = (argb ushr 8) and 255; val b = argb and 255
                bytes[y * columns + x] = (.2126 * r + .7152 * g + .0722 * b).roundToInt().coerceIn(0, 255).toByte()
            }
            return FrameSignature(columns, rows, bytes)
        }
    }
}

enum class StabilityDecision { WAIT, PROVISIONAL, USE_STABLE, USE_LATEST_ON_TIMEOUT, CANCELLED }

/** OCR-independent bounded policy. The service supplies monotonic elapsed milliseconds. */
class VisualStabilityWatcher(private val confirmationMs: Long = 0,
    private val maxWaitMs: Long = MAX_STABILITY_WAIT_MS) {
    init { require(confirmationMs >= 0 && maxWaitMs > 0) }
    private var previous: FrameSignature? = null
    private var decision = StabilityDecision.WAIT
    private var state = StabilityDiagnostics()
    var provisionalAtMs: Long? = null; private set
    var provisionalCount: Int = 0; private set
    fun diagnostics(): StabilityDiagnostics = state
    fun observe(signature: FrameSignature, waitMs: Long): StabilityDecision {
        if (decision != StabilityDecision.WAIT) return decision
        require(waitMs >= state.stabilityWaitMs)
        val diff = previous?.difference(signature)
        val stable = if (diff != null && diff < STABLE_DIFF_THRESHOLD) state.stableTransitionCount + 1 else 0
        if (stable == 0) provisionalAtMs = null
        previous = signature // one retained signature; the caller drops the latest temporary
        state = state.copy(stabilitySampleCount = state.stabilitySampleCount + 1, stabilityWaitMs = waitMs,
            stableTransitionCount = stable, lastFrameDiff = diff,
            minFrameDiff = diff?.let { minOf(state.minFrameDiff ?: it, it) } ?: state.minFrameDiff,
            maxFrameDiff = diff?.let { maxOf(state.maxFrameDiff ?: it, it) } ?: state.maxFrameDiff)
        if (waitMs >= maxWaitMs) return deadline(waitMs)
        if (stable < REQUIRED_STABLE_TRANSITIONS) return decision
        if (provisionalAtMs == null) { provisionalAtMs = waitMs; provisionalCount++ }
        return if (waitMs - provisionalAtMs!! >= confirmationMs)
            finish(StabilityDecision.USE_STABLE, FinalFrameReason.STABLE) else StabilityDecision.PROVISIONAL
    }
    fun deadline(waitMs: Long): StabilityDecision {
        if (decision != StabilityDecision.WAIT) return decision
        require(waitMs >= state.stabilityWaitMs)
        state = state.copy(stabilityWaitMs = waitMs)
        if (waitMs < maxWaitMs || state.stabilitySampleCount == 0) return decision
        return useLatestOnTimeout(waitMs, FinalFrameReason.LATEST_ON_TIMEOUT)
    }
    internal fun useLatestOnTimeout(waitMs: Long, reason: FinalFrameReason): StabilityDecision {
        if (decision == StabilityDecision.CANCELLED || state.stabilitySampleCount == 0) return decision
        state = state.copy(stabilityWaitMs = maxOf(waitMs, state.stabilityWaitMs))
        return finish(StabilityDecision.USE_LATEST_ON_TIMEOUT, reason)
    }
    fun cancel() {
        previous = null; decision = StabilityDecision.CANCELLED
        state = state.copy(stabilityReached = false, finalFrameReason = FinalFrameReason.CANCELLED)
    }
    internal fun clearSignature() { previous = null }
    private fun finish(next: StabilityDecision, reason: FinalFrameReason): StabilityDecision {
        decision = next; previous = null
        state = state.copy(stabilityReached = next == StabilityDecision.USE_STABLE,
            stabilityTimeout = next == StabilityDecision.USE_LATEST_ON_TIMEOUT, finalFrameReason = reason)
        return next
    }
    companion object {
        const val SAMPLE_INTERVAL_MS = 350L // AOSP rejects screenshot request spacing <=333 ms.
        const val MAX_STABILITY_WAIT_MS = 5_000L
        const val REQUIRED_STABLE_TRANSITIONS = 2
        const val STABLE_DIFF_THRESHOLD = .03 // Strictly below; small local animation is tolerated.
    }
}
