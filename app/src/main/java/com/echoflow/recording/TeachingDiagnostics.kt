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
)

internal class TeachingCounters {
    private val raw = LongArray(SnapshotTrigger.entries.size)
    private val context = LongArray(TeachingCounter.entries.size)
    private val pipelines = Array(3) { LongArray(PipelineCounter.entries.size) }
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
    )
    companion object {
        val actionTriggers = listOf(SnapshotTrigger.VIEW_CLICKED, SnapshotTrigger.VIEW_TEXT_CHANGED, SnapshotTrigger.VIEW_SCROLLED)
        internal fun increment(value: Long) = if (value == Long.MAX_VALUE) value else value + 1
        private fun <K, V> immutable(value: Map<K, V>): Map<K, V> = Collections.unmodifiableMap(value)
    }
}
