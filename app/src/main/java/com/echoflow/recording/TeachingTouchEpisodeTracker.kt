package com.echoflow.recording

import com.echoflow.accessibility.*
import java.util.Collections

enum class TouchState { IDLE, TOUCH_ACTIVE }
enum class TouchCounter {
    TOUCH_START_EVENTS, TOUCH_END_EVENTS, TOUCH_EPISODES_STARTED, TOUCH_EPISODES_COMPLETED, TOUCH_EPISODES_ABORTED,
    TOUCH_WITH_TARGET_BEFORE, TOUCH_WITH_TARGET_AFTER, TOUCH_WITH_SCREEN_CHANGE,
    TOUCH_WITH_CLICK_EVENT, TOUCH_WITH_FOCUS_EVENT, TOUCH_WITH_SELECTION_EVENT, TOUCH_WITH_SCROLL_EVENT, TOUCH_WITH_TEXT_EVENT,
    TOUCH_UNIQUE_FOCUSED_NODE, TOUCH_MULTIPLE_FOCUSED_NODES, TOUCH_UNIQUE_EDITABLE_FOCUSED_NODE, TOUCH_UNIQUE_SELECTED_NODE,
    TOUCH_NEW_EDITABLE_NODE, TOUCH_EDITABLE_DISAPPEARED, TOUCH_ACTIONABLE_SET_CHANGED, TOUCH_RESOURCE_ID_SET_CHANGED,
    TOUCH_STRUCTURAL_TREE_CHANGED, TOUCH_AMBIGUOUS_STRUCTURAL_CHANGE,
    SCROLL_INSIDE_TOUCH, SCROLL_OUTSIDE_TOUCH, TARGET_SCROLL_INSIDE_TOUCH, TARGET_SCROLL_OUTSIDE_TOUCH,
}

data class TouchEpisodeSummary(
    val startEventMs: Long, val endEventMs: Long, val startReceiptMs: Long, val endReceiptMs: Long,
    val targetCurrentAtStart: Boolean, val targetCurrentAtEnd: Boolean,
    val beforeSnapshotId: String?, val afterSnapshotId: String?,
    val semantics: Map<SnapshotTrigger, Long>, val diff: TouchDiff? = null,
)
data class TouchDiagnostics(val state: TouchState, val counters: Map<TouchCounter, Long>, val last: TouchEpisodeSummary?)

/** Explicit allowlist for developer display: no identities, bounds, names, IDs, times or labels. */
internal fun TouchDiagnostics.touchDisplay(): String = buildString {
    append(counters.entries.chunked(2).joinToString("\n") { row -> row.joinToString("  ") { "${it.key}=${it.value}" } })
    last?.let {
        append("\nLast: before=${it.beforeSnapshotId != null} after=${it.afterSnapshotId != null}")
        append(" currentStart=${it.targetCurrentAtStart} currentEnd=${it.targetCurrentAtEnd}")
        it.diff?.let { diff ->
            append("\nfocused=${diff.becameFocused} editableFocused=${diff.editableBecameFocused} selected=${diff.becameSelected}")
            append(" newEditable=${diff.newEditable} disappearedEditable=${diff.disappearedEditable}")
            append("\nscreenChanged=${diff.screenSignatureChanged} actionableChanged=${diff.actionableSetChanged}")
            append(" resourceIdsChanged=${diff.resourceIdSetChanged} treeChanged=${diff.structuralTreeChanged} ambiguous=${diff.ambiguous}")
        }
    }
}

/** One active OR awaiting-after episode, one compact completed summary, fixed saturating counters.
 * Never returns a RecordedAction. Receipt/event clocks are checked separately (different clock origins).
 */
internal class TeachingTouchEpisodeTracker(
    private val session: String, private val target: String,
    private val maximumMs: Long = 5_000, private val afterWaitMs: Long = 1_000,
    val settleMs: Long = 150,
) {
    init { require(maximumMs in 1..5_000 && afterWaitMs in 1..5_000 && settleMs in 1..500 && settleMs < afterWaitMs) }
    private data class Episode(
        val startEvent: Long, val startReceipt: Long, val current: Boolean,
        val before: TouchStructure?, val semantics: LongArray = LongArray(semanticTypes.size),
        var endEvent: Long? = null, var endReceipt: Long? = null, var endCurrent: Boolean = false,
        var contextLost: Boolean = false, var afterEpoch: Long = 0,
    )
    private var episode: Episode? = null
    private var last: TouchEpisodeSummary? = null
    private var stopped = false
    private val counters = LongArray(TouchCounter.entries.size)
    private fun count(key: TouchCounter) { counters[key.ordinal] = TeachingCounters.increment(counters[key.ordinal]) }
    private fun state() = if (episode != null && episode?.endEvent == null) TouchState.TOUCH_ACTIVE else TouchState.IDLE
    fun view(now: Long): TouchDiagnostics {
        tick(now)
        return TouchDiagnostics(state(), immutable(TouchCounter.entries.associateWith { counters[it.ordinal] }), last)
    }
    fun start(eventMs: Long, now: Long, current: Boolean, snapshot: AccessibilitySnapshot?) {
        if (stopped) return
        tick(now); count(TouchCounter.TOUCH_START_EVENTS)
        if (episode?.endEvent == null && episode != null) abort()
        episode = null // A new touch cannot inherit a former completed episode's pending after state.
        if (eventMs < 0 || now < 0) return
        val before = TouchStructure.from(snapshot, session, target, current)
        episode = Episode(eventMs, now, current, before)
        count(TouchCounter.TOUCH_EPISODES_STARTED)
    }
    /** True requests one delayed, coalesced target capture. Missing/foreign context never requests one. */
    fun end(eventMs: Long, now: Long, current: Boolean, epochMs: Long): Boolean {
        if (stopped) return false
        tick(now); count(TouchCounter.TOUCH_END_EVENTS)
        val value = episode ?: return false
        if (value.endEvent != null) { episode = null; return false }
        if (eventMs < value.startEvent || eventMs - value.startEvent >= maximumMs || now < value.startReceipt) {
            abort(); return false
        }
        value.endEvent = eventMs; value.endReceipt = now; value.endCurrent = current; value.afterEpoch = epochMs
        count(TouchCounter.TOUCH_EPISODES_COMPLETED)
        if (value.before != null) count(TouchCounter.TOUCH_WITH_TARGET_BEFORE)
        semanticCategories.forEachIndexed { index, key -> if (value.semantics[index] > 0) count(key) }
        last = summary(value)
        if (!current || value.contextLost) { episode = null; return false }
        return true
    }
    fun semantic(trigger: SnapshotTrigger, targetEvent: Boolean, eventMs: Long, now: Long) {
        if (stopped) return
        tick(now)
        val value = episode?.takeIf { it.endEvent == null && eventMs >= it.startEvent && eventMs - it.startEvent < maximumMs }
        if (trigger == SnapshotTrigger.VIEW_SCROLLED) {
            count(if (value == null) TouchCounter.SCROLL_OUTSIDE_TOUCH else TouchCounter.SCROLL_INSIDE_TOUCH)
            if (targetEvent) count(if (value == null) TouchCounter.TARGET_SCROLL_OUTSIDE_TOUCH else TouchCounter.TARGET_SCROLL_INSIDE_TOUCH)
        }
        val index = semanticTypes.indexOf(trigger)
        if (value != null && index >= 0) value.semantics[index] = TeachingCounters.increment(value.semantics[index])
    }
    fun contextUnavailable() {
        if (stopped) return
        episode?.contextLost = true
        if (episode?.endEvent != null) episode = null
    }
    fun snapshot(snapshot: AccessibilitySnapshot?, current: Boolean, now: Long) {
        if (stopped) return
        tick(now)
        val value = episode ?: return
        val end = value.endReceipt ?: return
        if (!current) { contextUnavailable(); return }
        if (now < end + settleMs || snapshot == null || snapshot.capturedAtEpochMs < value.afterEpoch ||
            snapshot.snapshotId == value.before?.id) return
        val after = TouchStructure.from(snapshot, session, target, current) ?: return
        val diff = value.before?.let { TouchStructuralDiff.compare(it, after) }
        last = summary(value).copy(afterSnapshotId = after.id, diff = diff)
        count(TouchCounter.TOUCH_WITH_TARGET_AFTER)
        if (diff != null) {
            fun whenTrue(test: Boolean, key: TouchCounter) { if (test) count(key) }
            whenTrue(diff.screenSignatureChanged, TouchCounter.TOUCH_WITH_SCREEN_CHANGE)
            whenTrue(diff.uniqueFocused != null, TouchCounter.TOUCH_UNIQUE_FOCUSED_NODE)
            whenTrue(diff.becameFocused > 1, TouchCounter.TOUCH_MULTIPLE_FOCUSED_NODES)
            whenTrue(diff.uniqueEditableFocused != null, TouchCounter.TOUCH_UNIQUE_EDITABLE_FOCUSED_NODE)
            whenTrue(diff.uniqueSelected != null, TouchCounter.TOUCH_UNIQUE_SELECTED_NODE)
            whenTrue(diff.newEditable > 0, TouchCounter.TOUCH_NEW_EDITABLE_NODE)
            whenTrue(diff.disappearedEditable > 0, TouchCounter.TOUCH_EDITABLE_DISAPPEARED)
            whenTrue(diff.actionableSetChanged, TouchCounter.TOUCH_ACTIONABLE_SET_CHANGED)
            whenTrue(diff.resourceIdSetChanged, TouchCounter.TOUCH_RESOURCE_ID_SET_CHANGED)
            whenTrue(diff.structuralTreeChanged, TouchCounter.TOUCH_STRUCTURAL_TREE_CHANGED)
            whenTrue(diff.ambiguous, TouchCounter.TOUCH_AMBIGUOUS_STRUCTURAL_CHANGE)
        }
        episode = null
    }
    fun tick(now: Long) {
        if (stopped) return
        val value = episode ?: return
        if (now < value.startReceipt || now >= value.startReceipt + maximumMs) {
            if (value.endEvent == null) abort() else episode = null
        } else if (value.endReceipt?.let { now >= it + afterWaitMs } == true) episode = null
    }
    fun pendingDelay(now: Long): Long? {
        tick(now)
        val value = episode ?: return null
        return (minOf(value.startReceipt + maximumMs, value.endReceipt?.plus(afterWaitMs) ?: Long.MAX_VALUE) - now).coerceAtLeast(1)
    }
    fun stop() { if (!stopped) { if (episode != null && episode?.endEvent == null) abort(); episode = null; stopped = true } }
    /** Disarm/failure clears structural evidence but leaves fixed counters available for inspection. */
    fun discardEvidence() { if (episode != null && episode?.endEvent == null) abort(); episode = null; last = null }
    private fun abort() { count(TouchCounter.TOUCH_EPISODES_ABORTED); episode = null }
    private fun summary(value: Episode) = TouchEpisodeSummary(value.startEvent, value.endEvent!!,
        value.startReceipt, value.endReceipt!!, value.current, value.endCurrent, value.before?.id, null,
        immutable(semanticTypes.mapIndexed { index, trigger -> trigger to value.semantics[index] }.toMap()))
    companion object {
        private val semanticTypes = listOf(SnapshotTrigger.VIEW_CLICKED, SnapshotTrigger.VIEW_FOCUSED,
            SnapshotTrigger.VIEW_SELECTED, SnapshotTrigger.VIEW_SCROLLED, SnapshotTrigger.VIEW_TEXT_CHANGED)
        private val semanticCategories = listOf(TouchCounter.TOUCH_WITH_CLICK_EVENT, TouchCounter.TOUCH_WITH_FOCUS_EVENT,
            TouchCounter.TOUCH_WITH_SELECTION_EVENT, TouchCounter.TOUCH_WITH_SCROLL_EVENT, TouchCounter.TOUCH_WITH_TEXT_EVENT)
        private fun <K, V> immutable(map: Map<K, V>): Map<K, V> = Collections.unmodifiableMap(map)
    }
}
