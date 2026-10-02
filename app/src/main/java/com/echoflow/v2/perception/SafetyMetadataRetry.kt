package com.echoflow.v2.perception

import com.echoflow.v2.model.*

internal enum class SafetyMetadataRetryDecision { READY, WAIT, BLOCK }

/** One cumulative wait budget per operation, with an absolute deadline per unavailable episode.
 * Shared across stages and window generations. Metadata only.
 * Ownership is checked by the service before every call; no previous safe snapshot is stored.
 */
internal class SafetyMetadataRetry {
    private var unavailableSinceMs: Long? = null
    private var spentWaitMs = 0L
    private var lastCheckMs: Long? = null
    private var retries = 0
    private var waitedMs = 0L
    private var recovered = false

    fun evaluate(safety: CaptureSafetyDiagnostics, nowMs: Long): SafetyMetadataRetryDecision {
        val start = unavailableSinceMs
        if (start != null) {
            if (lastCheckMs != nowMs) retries++
            waitedMs = spentWaitMs + (nowMs - start).coerceAtLeast(0)
        }
        lastCheckMs = nowMs
        if (safety.decision == CaptureSafetyDecision.ALLOW_LOCAL_PERCEPTION) {
            // A check that completes after the absolute deadline cannot recover the run.
            if (start != null && spentWaitMs + nowMs - start > MAX_WAIT_MS) return SafetyMetadataRetryDecision.BLOCK
            if (start != null) {
                recovered = true
                spentWaitMs = waitedMs
                unavailableSinceMs = null
            }
            return SafetyMetadataRetryDecision.READY
        }
        recovered = false
        if (safety.reason != CaptureRejection.PRIVACY_STATE_UNAVAILABLE ||
            safety.passwordNodeCount > 0 || safety.otpBoundaryDetected || safety.authenticationBoundaryDetected ||
            safety.paymentBoundaryDetected || safety.secureWindowDetected) return SafetyMetadataRetryDecision.BLOCK
        val deadlineStart = start ?: nowMs.also { unavailableSinceMs = it }
        return if (spentWaitMs + nowMs - deadlineStart >= MAX_WAIT_MS) SafetyMetadataRetryDecision.BLOCK else SafetyMetadataRetryDecision.WAIT
    }

    fun remainingMs(nowMs: Long): Long = (MAX_WAIT_MS - spentWaitMs -
        (unavailableSinceMs?.let { (nowMs - it).coerceAtLeast(0) } ?: 0)).coerceAtLeast(0)
    fun annotate(safety: CaptureSafetyDiagnostics): CaptureSafetyDiagnostics = safety.copy(
        safetyMetadataRetryCount = retries, safetyMetadataWaitMs = waitedMs,
        safetyMetadataRecovered = recovered, safetyMetadataFinalComplete = safety.metadataComplete)

    companion object {
        const val RETRY_INTERVAL_MS = 125L
        const val MAX_WAIT_MS = 1_000L
    }
}
