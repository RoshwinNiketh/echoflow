package com.echoflow.accessibility

import com.echoflow.recording.*

enum class TeachingTransport { NONE, ACTION_CLICK, GESTURE, DIRECT_PHYSICAL_RETRY }
enum class TeachingTransportResult { ACCEPTED, REJECTED, VERIFIED, EFFECT_UNVERIFIED, RETRY }
enum class DirectRetryEnd { NOT_ENTERED, ACTIVE, VERIFIED, TIMEOUT, PACKAGE_CHANGE, SAFETY_CANCEL, STATE_CANCEL }
enum class TeachingReviewPath { NONE, SNAPSHOT_UNAVAILABLE, PACKAGE_CHANGE, SAFETY_CANCEL, EXPLICIT_REVIEW, RETRY_INELIGIBLE, DIRECT_TIMEOUT }
/** Latest interval survives subsequent taps and return to EchoFlow; reset only on new teaching session. */
data class DirectRetryDiagnostic(val entries: Int = 0, val end: DirectRetryEnd = DirectRetryEnd.NOT_ENTERED,
    val zeroWindowsConfirmed: Boolean = false, val elapsedMs: Long = 0,
    val reviewPath: TeachingReviewPath = TeachingReviewPath.NONE)
data class TeachingTransportDiagnostic(val lastTeachingTransport: TeachingTransport = TeachingTransport.NONE,
    val lastTeachingTransportResult: TeachingTransportResult? = null,
    val lastTeachingVerification: TeachingVerification = TeachingVerification.NONE,
    val effectObservedBeforeCallback: Boolean = false)

/** Ephemeral transport choice, never a selector or a replacement for demonstration review. */
internal object TeachingTransportPolicy {
    fun clickTarget(gesture: PhysicalGesture, snapshot: AccessibilitySnapshot): UiNodeDescriptor? {
        if (gesture.kind != GestureKind.TAP || snapshot.incomplete) return null
        val point = gesture.points.firstOrNull() ?: return null
        val candidates = snapshot.nodes.filter { n ->
            n.packageName == snapshot.targetPackage && n.clickable && n.visibleToUser && n.enabled && !n.password &&
                !SnapshotPrivacy.isSensitive(n.password,n.inputType) && 16 in n.supportedActions.orEmpty() &&
                point.x >= n.bounds.left && point.x <= n.bounds.right && point.y >= n.bounds.top && point.y <= n.bounds.bottom
        }
        if (candidates.size == 1) return candidates.single()
        // One leaf contained by every other actionable ancestor; unrelated peers remain ambiguous.
        return candidates.singleOrNull { leaf -> candidates.all { other -> other == leaf ||
            (other.childIndexPath.size < leaf.childIndexPath.size &&
                leaf.childIndexPath.take(other.childIndexPath.size) == other.childIndexPath) } }
    }
}

internal enum class TeachingClickTransport { UNAVAILABLE, ACCEPTED, REJECTED, BLOCKED }
/** Exactly one semantic try; acceptance must never cause a second transport. */
internal object TeachingTapTransport {
    fun forward(target: UiNodeDescriptor?, semanticClick: (UiNodeDescriptor) -> TeachingClickTransport,
        gesture: () -> Unit, completed: (Boolean) -> Unit) {
        when (if (target == null) TeachingClickTransport.UNAVAILABLE else semanticClick(target)) {
            TeachingClickTransport.ACCEPTED -> completed(true)
            TeachingClickTransport.BLOCKED -> completed(false)
            TeachingClickTransport.UNAVAILABLE, TeachingClickTransport.REJECTED -> gesture()
        }
    }
}
