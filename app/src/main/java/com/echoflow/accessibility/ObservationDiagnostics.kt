package com.echoflow.accessibility

import com.echoflow.recording.TeachingState
import com.echoflow.safety.SafetyDecision

/** One latest value per subsystem, memory-only. No snapshot, platform handle or persistence codec. */
data class CaptureDiagnostic(
    val status: CaptureStatus? = null,
    val incompleteReasons: List<IncompleteReason> = emptyList(),
    val normalizedCount: Int = 0,
    val prunedCount: Int = 0,
    val rootAvailable: Boolean = false,
    val targetPackage: String? = null,
    val foregroundPackage: String? = null,
    val capturedAtEpochMs: Long? = null,
    val automationUsable: Boolean = false,
) {
    companion object {
        fun from(result: CaptureResult, target: String?, timestamp: Long, rootAvailable: Boolean): CaptureDiagnostic {
            val snapshot = result.snapshot
            val metrics = snapshot?.metrics
            fun pkg(value: String?) = value?.takeIf { it.length <= 255 && Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)*").matches(it) }
            return CaptureDiagnostic(result.status, frozen(metrics?.incompleteReasons?.distinct().orEmpty()),
                metrics?.normalizedCount ?: 0, metrics?.prunedCount ?: 0, metrics?.rootAvailable ?: rootAvailable,
                pkg(snapshot?.targetPackage ?: result.packageTransition?.expectedTargetPackage ?: target),
                pkg(snapshot?.foregroundPackage ?: result.packageTransition?.observedPackage),
                snapshot?.capturedAtEpochMs ?: result.packageTransition?.timestampEpochMs ?: timestamp,
                snapshot != null && !snapshot.incomplete)
        }
    }
}

enum class OverlayArmReason {
    NEVER_ATTEMPTED, NOT_ACTIVE, WRONG_TEACHING_STATE, IME_VISIBLE, MAGNIFICATION_ACTIVE,
    NO_CURRENT_SESSION, NO_CURRENT_SNAPSHOT, SAFETY_BLOCK, SAFETY_HANDOFF, ALREADY_ARMED, ADD_VIEW_FAILED, ARMED,
    PROCESSING_GUARD, INJECTION_GAP,
    DIRECT_RETRY_ZERO_WINDOWS,
}

data class OverlayDiagnostic(
    val teachingState: TeachingState = TeachingState.IDLE,
    val armReason: OverlayArmReason = OverlayArmReason.NEVER_ATTEMPTED,
    val imeVisible: Boolean = false,
    val magnificationScale: Float? = null,
    val overlayPresent: Boolean = false,
    val exceptionClass: String? = null,
)

/** Describes existing gates; never grants permission or dispatches an action. */
object OverlayArmDiagnostics {
    fun earlyReason(active: Boolean, state: TeachingState, ime: Boolean, scale: Float): OverlayArmReason? = when {
        !active -> OverlayArmReason.NOT_ACTIVE
        state != TeachingState.ARMING -> OverlayArmReason.WRONG_TEACHING_STATE
        ime -> OverlayArmReason.IME_VISIBLE
        scale != 1f -> OverlayArmReason.MAGNIFICATION_ACTIVE
        else -> null
    }
    fun safetyReason(snapshotPresent: Boolean, decision: SafetyDecision): OverlayArmReason? = when {
        !snapshotPresent -> OverlayArmReason.NO_CURRENT_SNAPSHOT
        decision == SafetyDecision.HANDOFF -> OverlayArmReason.SAFETY_HANDOFF
        decision == SafetyDecision.BLOCK -> OverlayArmReason.SAFETY_BLOCK
        else -> null
    }
}

enum class TargetRootOutcome {
    ACTIVE_TARGET, RECOVERED_TARGET, NO_ROOT, ACTIVE_WINDOW_MISMATCH, PACKAGE_MISMATCH, VERIFIED_WINDOW_MISSING,
}
data class TargetWindowDiagnostic(
    val activeType: Int? = null,
    val activeWindowId: Int? = null,
    val rootPresent: Boolean = false,
    val packageMatches: Boolean? = null,
    val verifiedWindowPresent: Boolean = false,
    val recoveredVerifiedWindow: Boolean = false,
    val outcome: TargetRootOutcome? = null,
)

class ObservationDiagnostics {
    @Volatile var directRetry = DirectRetryDiagnostic(); internal set
    @Volatile var teachingCandidates = TeachingCandidateDiagnostic(); internal set
    @Volatile var teachingTransport = TeachingTransportDiagnostic(); internal set
    @Volatile var capture = CaptureDiagnostic(); internal set
    @Volatile var overlay = OverlayDiagnostic(); internal set
    @Volatile var targetWindow = TargetWindowDiagnostic(); internal set
    fun describe(teachingState: TeachingState): String {
        val c = capture; val o = overlay; val w = targetWindow; val t = teachingTransport
        val type = when (w.activeType) { 1 -> "APPLICATION"; 2 -> "INPUT_METHOD"; 3 -> "SYSTEM"; 4 -> "ACCESSIBILITY_OVERLAY"; 5 -> "SPLIT_SCREEN_DIVIDER"; null -> "unknown"; else -> w.activeType.toString() }
        return "Capture:\nstatus=${c.status ?: "NEVER_ATTEMPTED"} incomplete=${c.incompleteReasons}\n" +
            "nodes=${c.normalizedCount} pruned=${c.prunedCount} rootAvailable=${c.rootAvailable} automationUsable=${c.automationUsable}\n" +
            "target=${c.targetPackage} foreground=${c.foregroundPackage} timestamp=${c.capturedAtEpochMs}\n\n" +
            "Teaching overlay:\nstate=$teachingState stateAtArm=${o.teachingState} armReason=${o.armReason}\n" +
            "overlayPresent=${o.overlayPresent} imeVisible=${o.imeVisible} magnification=${o.magnificationScale}\n" +
            "exceptionClass=${o.exceptionClass}\nlastTeachingTransport=${t.lastTeachingTransport} lastTeachingTransportResult=${t.lastTeachingTransportResult}\n" +
            "lastTeachingVerification=${t.lastTeachingVerification} effectObservedBeforeCallback=${t.effectObservedBeforeCallback}\n" +
            "directRetry=$directRetry\n" +
            "teachingCapabilities=$teachingCandidates\n\nTarget window:\nactiveType=$type activeId=${w.activeWindowId}\n" +
            "rootPresent=${w.rootPresent} packageMatches=${w.packageMatches} verifiedWindowPresent=${w.verifiedWindowPresent}\n" +
            "recovered=${w.recoveredVerifiedWindow} outcome=${w.outcome ?: "NEVER_ATTEMPTED"}"
    }
}
