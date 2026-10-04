package com.echoflow.v2.model

import java.util.Locale

enum class FinalFrameReason { STABLE, LATEST_ON_TIMEOUT, LATEST_ON_LAUNCH_TIMEOUT, CANCELLED }

/** Scalar benchmark metadata only. No signatures, bitmap bytes or persistence codec. */
data class StabilityDiagnostics(
    val stabilitySampleCount: Int = 0, val stabilityWaitMs: Long = 0,
    val stabilityReached: Boolean = false, val stabilityTimeout: Boolean = false,
    val stableTransitionCount: Int = 0, val requiredStableTransitions: Int = 2,
    val stableDiffThreshold: Double = .03, val lastFrameDiff: Double? = null,
    val minFrameDiff: Double? = null, val maxFrameDiff: Double? = null,
    val sampleIntervalMs: Long = 350, val finalFrameReason: FinalFrameReason? = null,
    val sampleCaptureTotalMs: Long = 0, val signatureTotalMs: Long = 0,
) {
    fun describe(): String = "Stability:\nstabilitySampleCount=$stabilitySampleCount stabilityWaitMs=$stabilityWaitMs" +
        "\nstabilityReached=$stabilityReached stabilityTimeout=$stabilityTimeout" +
        "\nstableTransitionCount=$stableTransitionCount/$requiredStableTransitions" +
        " requiredStableTransitions=$requiredStableTransitions stableDiffThreshold=${f(stableDiffThreshold)}" +
        "\nlastFrameDiff=${f(lastFrameDiff)} minFrameDiff=${f(minFrameDiff)} maxFrameDiff=${f(maxFrameDiff)}" +
        "\nsampleIntervalMs=$sampleIntervalMs finalFrameReason=${finalFrameReason ?: "NOT_SELECTED"}" +
        "\nsampleCaptureTotalMs=$sampleCaptureTotalMs signatureTotalMs=$signatureTotalMs"
    private fun f(value: Double?) = value?.let { String.format(Locale.ROOT, "%.3f", it) } ?: "NOT_COMPARED"
}
