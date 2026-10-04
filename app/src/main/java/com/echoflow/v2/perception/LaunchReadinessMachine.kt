package com.echoflow.v2.perception

import com.echoflow.v2.model.*

internal data class CaptureAssociation(val runToken: Long, val targetWindowGeneration: Long,
    val selectedWindowId: Int, val captureSequence: Long)
internal enum class BindingChange { FIRST_BOUND, REBOUND, UNCHANGED, REJECTED }

/** Main-thread pure launch policy. Package identity is stable; window permissions are ephemeral.
 * No Android handles/bitmaps, OCR, tree text or persistence. Durations come from the adapter.
 */
internal class LaunchReadinessMachine(val requestedPackage: String, val runToken: Long) {
    var permission: CapturePermission? = null; private set
    var failure: PerceptionFailure? = null; private set
    private var startup = LaunchDiagnostics()
    private var watcher = newWatcher()
    private var boundAtMs = 0L
    private var sequence = 0L
    private var consumedSequence = 0L
    private var latestFrame: CaptureAssociation? = null
    private var graceActive = false
    val effectiveDeadlineMs: Long get() = if (graceActive) startup.confirmationGraceDeadlineMs!! else MAX_LAUNCH_READY_MS
    val generation: Long get() = startup.targetWindowGeneration
    val hasEverBound: Boolean get() = startup.firstTargetWindowAtMs != null
    val watching: Boolean get() = startup.startupState in setOf(StartupState.LAUNCH_REQUESTED,
        StartupState.WAIT_TARGET_PACKAGE_WINDOW, StartupState.STARTUP_SETTLING,
        StartupState.WATCHING_STABILITY, StartupState.PROVISIONAL_STABLE, StartupState.FINAL_STABLE)
    fun diagnostics(): LaunchDiagnostics = startup
    fun stability(): StabilityDiagnostics = watcher.diagnostics()
    fun touch(elapsedMs: Long) { startup = startup.copy(launchWaitMs = maxOf(startup.launchWaitMs, elapsedMs)) }

    fun bind(ownerPackage: String, next: CapturePermission, elapsedMs: Long): BindingChange {
        if (!watching) return BindingChange.REJECTED
        touch(elapsedMs)
        if (ownerPackage != requestedPackage) { fail(PerceptionFailure.TARGET_FOREGROUND_LOST, elapsedMs); return BindingChange.REJECTED }
        if (permission == next) return BindingChange.UNCHANGED
        val first = !hasEverBound
        val oldId = permission?.windowId ?: startup.currentWindowId ?: startup.previousWindowId
        resetEvidence()
        permission = next; boundAtMs = elapsedMs
        startup = startup.copy(firstTargetWindowAtMs = startup.firstTargetWindowAtMs ?: elapsedMs,
            targetWindowGeneration = generation + 1,
            targetWindowRebindCount = startup.targetWindowRebindCount + if (first) 0 else 1,
            previousWindowId = oldId, currentWindowId = next.windowId,
            windowBindingReason = if (first) "FIRST_TARGET_WINDOW" else "SAME_PACKAGE_REBIND",
            startupState = StartupState.STARTUP_SETTLING, provisionalStableAtMs = null,
            confirmationCompletedDuringGrace = false,
            finalFrameGeneration = null, finalFrameWindowId = null)
        return if (first) BindingChange.FIRST_BOUND else BindingChange.REBOUND
    }
    fun waitForTarget(elapsedMs: Long) {
        if (!watching) return
        touch(elapsedMs)
        if (permission != null) {
            val oldId = permission!!.windowId
            resetEvidence(); permission = null
            startup = startup.copy(previousWindowId = oldId, currentWindowId = null,
                provisionalStableAtMs = null, confirmationCompletedDuringGrace = false,
                finalFrameGeneration = null, finalFrameWindowId = null)
        }
        startup = startup.copy(startupState = StartupState.WAIT_TARGET_PACKAGE_WINDOW)
    }
    fun requestCapture(elapsedMs: Long): CaptureAssociation? {
        if (!watching || elapsedMs >= effectiveDeadlineMs) return null
        val current = permission ?: return null
        touch(elapsedMs)
        return CaptureAssociation(runToken, generation, current.windowId, ++sequence)
    }
    /** Also usable for late secure errors while OCR is active. */
    fun currentRequest(association: CaptureAssociation): Boolean = failure == null &&
        startup.startupState !in setOf(StartupState.CANCELLED, StartupState.COMPLETED, StartupState.FAILED) &&
        association.runToken == runToken && association.targetWindowGeneration == generation &&
        association.selectedWindowId == permission?.windowId && association.captureSequence == sequence &&
        association.captureSequence > consumedSequence
    fun supersededByRebind(association: CaptureAssociation, previous: CapturePermission): Boolean =
        watching && failure == null && association.runToken == runToken &&
        association.targetWindowGeneration < generation && permission != null && permission != previous
    fun discardCallback() { startup = startup.copy(staleCaptureCallbackCount = startup.staleCaptureCallbackCount + 1) }
    fun observe(association: CaptureAssociation, signature: FrameSignature, elapsedMs: Long): StabilityDecision? {
        if (!watching || !currentRequest(association)) { discardCallback(); return null }
        touch(elapsedMs); latestFrame = association; consumedSequence = association.captureSequence
        val decision = watcher.observe(signature, (elapsedMs - boundAtMs).coerceAtLeast(0))
        startup = startup.copy(provisionalStableCount = startup.provisionalStableCount +
            if (watcher.provisionalCount > 0 && watcher.provisionalAtMs != null &&
                startup.startupState != StartupState.PROVISIONAL_STABLE && decision == StabilityDecision.PROVISIONAL) 1 else 0,
            provisionalStableAtMs = watcher.provisionalAtMs?.plus(boundAtMs),
            startupState = when (decision) {
                StabilityDecision.PROVISIONAL -> StartupState.PROVISIONAL_STABLE
                StabilityDecision.USE_STABLE -> StartupState.FINAL_STABLE
                else -> StartupState.WATCHING_STABILITY
            })
        val provisionalAt = startup.provisionalStableAtMs
        if (graceActive && provisionalAt == null) graceActive = false // meaningful change revokes the earned grace
        if (!startup.confirmationGraceApplied && decision == StabilityDecision.PROVISIONAL &&
            provisionalAt != null && provisionalAt < MAX_LAUNCH_READY_MS && elapsedMs < MAX_LAUNCH_READY_MS &&
            provisionalAt + STABLE_CONFIRMATION_MS + CONFIRMATION_SCHEDULER_MARGIN_MS > MAX_LAUNCH_READY_MS) {
            graceActive = true
            startup = startup.copy(confirmationGraceApplied = true,
                confirmationGraceDeadlineMs = provisionalAt + STABLE_CONFIRMATION_MS + CONFIRMATION_SCHEDULER_MARGIN_MS)
        }
        if (elapsedMs >= effectiveDeadlineMs) return deadline(association, elapsedMs)
        if (decision == StabilityDecision.USE_STABLE) {
            startup = startup.copy(confirmationCompletedDuringGrace = graceActive && elapsedMs >= MAX_LAUNCH_READY_MS)
            selectFinal(association)
        }
        return decision
    }
    /** Align a confirmation sample without requesting screenshots closer than 350 ms. */
    fun nextSampleDelayMs(elapsedMs: Long): Long {
        val spacing = VisualStabilityWatcher.SAMPLE_INTERVAL_MS
        val remaining = startup.provisionalStableAtMs?.let { it + STABLE_CONFIRMATION_MS - elapsedMs }
        return if (remaining != null && remaining > spacing && remaining <= spacing * 2) remaining else spacing
    }
    fun currentFrame(association: CaptureAssociation?): Boolean = association != null && association == latestFrame &&
        association.runToken == runToken && association.targetWindowGeneration == generation &&
        association.selectedWindowId == permission?.windowId
    fun deadline(candidate: CaptureAssociation?, elapsedMs: Long): StabilityDecision? {
        if (!watching) return null
        touch(elapsedMs)
        if (elapsedMs < effectiveDeadlineMs) return StabilityDecision.WAIT
        startup = startup.copy(launchTimeout = true)
        if (!currentFrame(candidate)) { fail(PerceptionFailure.TARGET_WINDOW_TIMEOUT, elapsedMs); return null }
        watcher.useLatestOnTimeout((elapsedMs - boundAtMs).coerceAtLeast(0), FinalFrameReason.LATEST_ON_LAUNCH_TIMEOUT)
        startup = startup.copy(startupState = StartupState.FINAL_STABLE)
        selectFinal(candidate!!)
        return StabilityDecision.USE_LATEST_ON_TIMEOUT
    }
    fun beginOcr(candidate: CaptureAssociation, elapsedMs: Long): Boolean {
        if (startup.startupState != StartupState.FINAL_STABLE || !currentFrame(candidate) || failure != null) return false
        touch(elapsedMs); startup = startup.copy(startupState = StartupState.FINALIZING)
        return true
    }
    fun invalidWindow(association: CaptureAssociation, elapsedMs: Long): Boolean {
        if (!watching || !currentRequest(association)) { discardCallback(); return false }
        startup = startup.copy(invalidWindowRecoveryCount = startup.invalidWindowRecoveryCount + 1)
        waitForTarget(elapsedMs)
        return true
    }
    fun fail(reason: PerceptionFailure, elapsedMs: Long) {
        if (watching) touch(elapsedMs)
        failure = reason; watcher.cancel(); latestFrame = null; graceActive = false
        startup = startup.copy(startupState = if (reason == PerceptionFailure.CANCELLED) StartupState.CANCELLED else StartupState.FAILED)
    }
    fun complete(success: Boolean) {
        watcher.clearSignature(); latestFrame = null
        startup = startup.copy(startupState = if (success) StartupState.COMPLETED else StartupState.FAILED)
    }
    fun clear() { watcher.clearSignature(); latestFrame = null }
    private fun selectFinal(frame: CaptureAssociation) {
        startup = startup.copy(finalFrameGeneration = frame.targetWindowGeneration, finalFrameWindowId = frame.selectedWindowId)
    }
    private fun resetEvidence() { watcher.cancel(); watcher = newWatcher(); latestFrame = null; graceActive = false }
    // The absolute launch policy above owns the deadline, including its single earned grace.
    private fun newWatcher() = VisualStabilityWatcher(STABLE_CONFIRMATION_MS, MAX_POSSIBLE_LAUNCH_READY_MS)
    companion object {
        const val MAX_LAUNCH_READY_MS = 8_000L
        const val WINDOW_POLL_INTERVAL_MS = 200L
        const val STABLE_CONFIRMATION_MS = 750L
        const val CONFIRMATION_SCHEDULER_MARGIN_MS = 200L
        const val MAX_POSSIBLE_LAUNCH_READY_MS = MAX_LAUNCH_READY_MS + STABLE_CONFIRMATION_MS + CONFIRMATION_SCHEDULER_MARGIN_MS
    }
}
