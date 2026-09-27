package com.echoflow.recording

import com.echoflow.accessibility.SnapshotTrigger
import java.util.Collections

/** Fixed vocabulary only: no event objects, package names, labels, or input values. */
enum class TeachingCounter {
    TARGET_EVENTS, OWN_EVENTS, FOREIGN_EVENTS, CONTEXT_LOSSES,
}

enum class PipelineCounter {
    TARGET_EVENTS, FOREIGN_EVENTS, SOURCE_PRESENT, SOURCE_MISSING,
    SOURCE_PACKAGE_MATCHED, SOURCE_PACKAGE_MISMATCH, SOURCE_SKIPPED, SOURCE_READ_FAILED,
    BEFORE_AVAILABLE, BEFORE_UNAVAILABLE, RESOLVED, AMBIGUOUS, UNRESOLVED,
    ACCEPTED, DUPLICATE_OR_COALESCED, OMITTED,
    OMIT_FOREIGN_EVENT, OMIT_BEFORE, OMIT_SOURCE, OMIT_SOURCE_PACKAGE, OMIT_SENSITIVE,
    OMIT_AMBIGUOUS, OMIT_UNRESOLVED, OMIT_NOT_EDITABLE, OMIT_LIMIT,
}

enum class CorrelationCounter {
    ACTIVE_TARGET_ROOT_ACCEPTED, CACHED_TARGET_WINDOW_RECOVERED, TRANSIENT_UNCERTAIN_SUSPENDED,
    UNCERTAIN_GRACE_EXPIRED, SCROLL_SUPPRESSED_DURING_EDITING, CLICK_FINALIZED_AT_ACTION_BOUNDARY,
    EDITABLE_TEXT_UNAVAILABLE,
    FOCUS_SOURCE_PRESENT, FOCUS_SOURCE_MISSING, FOCUS_RESOLVED, FOCUS_AMBIGUOUS, FOCUS_UNRESOLVED,
    SELECTION_SOURCE_PRESENT, SELECTION_SOURCE_MISSING, SELECTION_RESOLVED, SELECTION_AMBIGUOUS, SELECTION_UNRESOLVED,
    FOCUS_SOURCE_SKIPPED, FOCUS_SOURCE_READ_FAILED, SELECTION_SOURCE_SKIPPED, SELECTION_SOURCE_READ_FAILED,
    NULL_SOURCE_CLICKS, NULL_SOURCE_CLICK_PENDING, CLICK_CORRELATED_FROM_FOCUS, CLICK_CORRELATED_FROM_SELECTION,
    CLICK_CORRELATION_AMBIGUOUS, CLICK_CORRELATION_TIMEOUT, CLICK_CORRELATION_CANCELLED, CLICK_COMPETING_NOTIFICATION,
    CORRELATED_CLICK_ACCEPTED, CORRELATED_CLICK_DUPLICATE, EDITABLE_FOCUS_EPISODES, EDITABLE_FINGERPRINT_CHANGES,
    FALLBACK_TEXT_ACCEPTED, FALLBACK_TEXT_COALESCED, SENSITIVE_EDITABLE_OMITTED,
    DIRECT_TEXT_COVERED_BY_FALLBACK,
    BENIGN_FOREIGN_RETAINED, CONFIRMED_TARGET_DEPARTURE, CONTEXT_UNCERTAIN, TARGET_WINDOW_RECOVERED,
}

/** Null source is not necessarily a missing source: inspection may be deliberately skipped. */
data class SourceInspection(
    val present: Boolean? = null,
    val packageMatched: Boolean? = null,
    val skipped: Boolean = false,
    val readFailed: Boolean = false,
)

data class TeachingDiagnostics(
    val raw: Map<SnapshotTrigger, Long>,
    val context: Map<TeachingCounter, Long>,
    val pipelines: Map<SnapshotTrigger, Map<PipelineCounter, Long>>,
    val correlation: Map<CorrelationCounter, Long>,
)

internal class TeachingCounters {
    private val raw = LongArray(SnapshotTrigger.entries.size)
    private val context = LongArray(TeachingCounter.entries.size)
    private val pipelines = Array(3) { LongArray(PipelineCounter.entries.size) }
    private val correlation = LongArray(CorrelationCounter.entries.size)
    fun correlation(counter: CorrelationCounter) { correlation[counter.ordinal] = increment(correlation[counter.ordinal]) }
    fun raw(trigger: SnapshotTrigger) { raw[trigger.ordinal] = increment(raw[trigger.ordinal]) }
    fun context(counter: TeachingCounter) { context[counter.ordinal] = increment(context[counter.ordinal]) }
    fun pipeline(trigger: SnapshotTrigger, counter: PipelineCounter) {
        val row = pipelines[actionTriggers.indexOf(trigger).takeIf { it >= 0 } ?: return]
        row[counter.ordinal] = increment(row[counter.ordinal])
    }
    fun snapshot() = TeachingDiagnostics(
        immutable(SnapshotTrigger.entries.associateWith { raw[it.ordinal] }),
        immutable(TeachingCounter.entries.associateWith { context[it.ordinal] }),
        immutable(actionTriggers.associateWith { trigger ->
            immutable(PipelineCounter.entries.associateWith { pipelines[actionTriggers.indexOf(trigger)][it.ordinal] })
        }),
        immutable(CorrelationCounter.entries.associateWith { correlation[it.ordinal] }),
    )
    companion object {
        val actionTriggers = listOf(SnapshotTrigger.VIEW_CLICKED, SnapshotTrigger.VIEW_TEXT_CHANGED, SnapshotTrigger.VIEW_SCROLLED)
        internal fun increment(value: Long) = if (value == Long.MAX_VALUE) value else value + 1
        private fun <K, V> immutable(value: Map<K, V>): Map<K, V> = Collections.unmodifiableMap(value)
    }
}
