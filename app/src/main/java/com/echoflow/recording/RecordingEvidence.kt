package com.echoflow.recording

import com.echoflow.accessibility.NodeBounds
import com.echoflow.accessibility.SnapshotTrigger
import com.echoflow.accessibility.UiNodeDescriptor

/** Copied structure only. Deliberately has no event/source text or description field. */
data class RecordingSource(
    val packageName: String,
    val resourceId: String?,
    val className: String?,
    val bounds: NodeBounds,
    val clickable: Boolean,
    val editable: Boolean,
    val sensitive: Boolean,
)

data class RecordingEvent(
    val sessionId: String,
    val packageName: String,
    val trigger: SnapshotTrigger,
    val receivedAtEpochMs: Long,
    val notificationTimeMs: Long,
    val source: RecordingSource?,
    val sensitive: Boolean = false,
    val sourceInspection: SourceInspection? = null,
)

/** Gate evaluated before asking Android for an event source. No foreign source is inspected. */
internal object TeachingSourcePolicy {
    fun shouldInspect(expectedPackage: String, observedPackage: String?, trigger: SnapshotTrigger, sensitive: Boolean): Boolean =
        observedPackage == expectedPackage && !sensitive && trigger in setOf(SnapshotTrigger.VIEW_CLICKED,
            SnapshotTrigger.VIEW_TEXT_CHANGED, SnapshotTrigger.VIEW_SCROLLED, SnapshotTrigger.VIEW_FOCUSED, SnapshotTrigger.VIEW_SELECTED)
}

sealed class TargetResolution {
    data class Resolved(val node: UiNodeDescriptor) : TargetResolution()
    data object Ambiguous : TargetResolution()
    data object Unresolved : TargetResolution()
}

/** A resolver for demonstration evidence, not a persistent selector generator. */
object RecordingTargetResolver {
    fun resolve(source: RecordingSource, nodes: List<UiNodeDescriptor>): TargetResolution {
        var candidates = nodes.filter { it.packageName == source.packageName && it.visibleToUser }
        if (!source.resourceId.isNullOrBlank()) {
            candidates = candidates.filter { it.viewIdResourceName == source.resourceId }
            if (source.className != null) candidates = candidates.filter { it.className == source.className }
            if (candidates.size > 1) candidates = candidates.filter { it.bounds == source.bounds }
        } else {
            // Class alone, or an empty rectangle, is insufficient evidence.
            if (source.className == null || source.bounds.right <= source.bounds.left || source.bounds.bottom <= source.bounds.top)
                return TargetResolution.Unresolved
            candidates = candidates.filter { it.className == source.className && it.bounds == source.bounds &&
                it.clickable == source.clickable && it.editable == source.editable }
        }
        return when (candidates.size) {
            0 -> TargetResolution.Unresolved
            1 -> TargetResolution.Resolved(candidates.single())
            else -> TargetResolution.Ambiguous
        }
    }
}

data class RecordingLimits(
    val maxActions: Int = 200,
    val textQuietMs: Long = 600,
    val scrollQuietMs: Long = 350,
    val maxTextBurstMs: Long = 2_000,
    val maxScrollBurstMs: Long = 1_000,
    val duplicateWindowMs: Long = 100,
) {
    init {
        require(maxActions in 1..1_000)
        require(textQuietMs in 1..5_000 && scrollQuietMs in 1..5_000)
        require(maxTextBurstMs in textQuietMs..10_000 && maxScrollBurstMs in scrollQuietMs..10_000)
        require(duplicateWindowMs in 0..500)
    }
}

enum class RecordingState { IDLE, WAITING_FOR_TARGET_SNAPSHOT, RECORDING, STOPPED }
enum class RecordingDiagnostic {
    NO_OBSERVATION_SESSION, OBSERVATION_CHANGED, WAITING_FOR_SNAPSHOT, CONTEXT_UNAVAILABLE,
    FOREIGN_EVENT_OMITTED, SOURCE_UNAVAILABLE, SENSITIVE_INPUT_OMITTED, TARGET_UNRESOLVED,
    TARGET_AMBIGUOUS, TEXT_TARGET_NOT_EDITABLE, DUPLICATE_OMITTED, ACTION_LIMIT_REACHED,
}

/** Diagnostics are codes, not exception messages or application text. */
data class RecordingView(
    val state: RecordingState,
    val observationSessionId: String?,
    val targetPackage: String?,
    val trace: RecordedTrace?,
    val pendingActionCount: Int,
    val lastDiagnostic: RecordingDiagnostic?,
    val eventDiagnostics: TeachingDiagnostics,
    val touchDiagnostics: TouchDiagnostics? = null,
    val probeDiagnostics: com.echoflow.accessibility.ProbeDiagnostics? = null,
)
