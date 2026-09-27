package com.echoflow.recording

import com.echoflow.accessibility.*
import com.echoflow.flow.ActionType
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs

data class CorrelationLimits(val clickWindowMs: Long = 400, val editingQuietMs: Long = 2_000,
                             val editingMaximumMs: Long = 10_000, val uncertaintyGraceMs: Long = 400) {
    init { require(uncertaintyGraceMs in 1..500); require(clickWindowMs in 1..500); require(editingQuietMs in 1..5_000); require(editingMaximumMs in editingQuietMs..15_000) }
}

internal fun UiNodeDescriptor.teachingStructure() = copy(text = null, contentDescription = null,
    siblingTexts = emptyList(), childIndexPath = frozen(childIndexPath), supportedActions = supportedActions?.let(::frozen))
internal fun ScreenSignature.teachingStructure() = copy(anchorViewIds = frozen(anchorViewIds), anchorLabels = emptyList())
internal fun UiNodeDescriptor.teachingSource() = RecordingSource(packageName, viewIdResourceName, className, bounds,
    clickable, editable, SnapshotPrivacy.isSensitive(password, inputType))

/** No snapshot/node handles or content. A saved before-frame contains only bounded structure. */
internal class TeachingBefore(val id: String, val signature: ScreenSignature, val nodes: List<UiNodeDescriptor>, val epochMs: Long) {
    companion object {
        fun from(snapshot: AccessibilitySnapshot, retainCandidates: Boolean = false) = TeachingBefore(snapshot.snapshotId,
            snapshot.screenSignature.teachingStructure(),
            if (retainCandidates) frozen(snapshot.nodes.map { it.teachingStructure() }) else emptyList(), snapshot.capturedAtEpochMs)
    }
}
internal class CorrelatedAction(val type: ActionType, val node: UiNodeDescriptor, val before: TeachingBefore,
    val epochMs: Long, val notificationMs: Long, val after: ScreenSignature? = null)

/** One pending click, at most two competing signals, and one editable episode. No literal content retained. */
internal class TeachingInteractionCorrelator(
    private val sessionId: String,
    private val targetPackage: String,
    private val limits: CorrelationLimits,
    private val count: (CorrelationCounter) -> Unit,
) {
    private class Signal(val source: RecordingSource?, val trigger: SnapshotTrigger, val notificationMs: Long, val receivedMs: Long)
    private class Click(val before: TeachingBefore, val revision: Long, val epochMs: Long,
        val notificationMs: Long, val deadline: Long, var candidate: UiNodeDescriptor? = null,
        var via: SnapshotTrigger? = null, var ambiguous: Boolean = false)
    private class Editing(val source: RecordingSource, var before: TeachingBefore, var digest: ByteArray?,
        val revision: Long, val started: Long, var last: Long, var direct: Boolean = false, var fallbackProduced: Boolean = false)
    private val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
    private val signals = ArrayList<Signal>(2)
    private var blockedUntil = Long.MIN_VALUE
    private var click: Click? = null
    private var editing: Editing? = null
    private var closed = false

    private fun valid(snapshot: AccessibilitySnapshot?) = !closed && snapshot != null && !snapshot.incomplete &&
        snapshot.sessionId == sessionId && snapshot.targetPackage == targetPackage && snapshot.foregroundPackage == targetPackage
    private fun plausible(node: UiNodeDescriptor) = node.visibleToUser && node.enabled &&
        !SnapshotPrivacy.isSensitive(node.password, node.inputType) && (node.clickable || node.editable)
    private fun resolve(source: RecordingSource?, nodes: List<UiNodeDescriptor>): TargetResolution =
        if (source == null || source.packageName != targetPackage || source.sensitive) TargetResolution.Unresolved
        else RecordingTargetResolver.resolve(source, nodes)

    fun focus(event: RecordingEvent, snapshot: AccessibilitySnapshot?, revision: Long, now: Long) {
        if (closed || event.sessionId != sessionId || event.packageName != targetPackage) return
        val focused = event.trigger == SnapshotTrigger.VIEW_FOCUSED
        if (!focused && event.trigger != SnapshotTrigger.VIEW_SELECTED) return
        val inspection = event.sourceInspection ?: SourceInspection(
            present = if (event.sensitive) null else event.source != null, skipped = event.sensitive)
        inspection.present?.let { present ->
            count(if (focused) { if (present) CorrelationCounter.FOCUS_SOURCE_PRESENT else CorrelationCounter.FOCUS_SOURCE_MISSING }
                  else { if (present) CorrelationCounter.SELECTION_SOURCE_PRESENT else CorrelationCounter.SELECTION_SOURCE_MISSING })
        }
        if (inspection.skipped) count(if (focused) CorrelationCounter.FOCUS_SOURCE_SKIPPED else CorrelationCounter.SELECTION_SOURCE_SKIPPED)
        if (inspection.readFailed) count(if (focused) CorrelationCounter.FOCUS_SOURCE_READ_FAILED else CorrelationCounter.SELECTION_SOURCE_READ_FAILED)
        val resolution = if (valid(snapshot) && snapshot!!.capturedAtEpochMs <= event.receivedAtEpochMs && !event.sensitive)
            resolve(event.source, snapshot.nodes) else TargetResolution.Unresolved
        count(if (focused) when (resolution) {
            is TargetResolution.Resolved -> CorrelationCounter.FOCUS_RESOLVED
            TargetResolution.Ambiguous -> CorrelationCounter.FOCUS_AMBIGUOUS
            TargetResolution.Unresolved -> CorrelationCounter.FOCUS_UNRESOLVED
        } else when (resolution) {
            is TargetResolution.Resolved -> CorrelationCounter.SELECTION_RESOLVED
            TargetResolution.Ambiguous -> CorrelationCounter.SELECTION_AMBIGUOUS
            TargetResolution.Unresolved -> CorrelationCounter.SELECTION_UNRESOLVED
        })
        val node = (resolution as? TargetResolution.Resolved)?.node
        val sensitive = event.sensitive || event.source?.sensitive == true ||
            node?.let { SnapshotPrivacy.isSensitive(it.password, it.inputType) } == true
        if (sensitive) count(CorrelationCounter.SENSITIVE_EDITABLE_OMITTED)
        val signal = Signal(if (node != null && plausible(node) && !sensitive) event.source else null,
            event.trigger, event.notificationTimeMs, now)
        signals.removeAll { now - it.receivedMs > limits.clickWindowMs }
        // Retain two distinct candidates; overflow poisons the whole overlap window, never evicts a competitor.
        val same = signals.indexOfFirst { it.source == signal.source }
        if (same >= 0) signals[same] = signal
        else if (signals.size < 2) signals.add(signal)
        else { blockedUntil = now + limits.clickWindowMs; click?.ambiguous = true }
        click?.let { consider(it, signal) }
        if (node == null || !node.editable || !plausible(node) || sensitive) {
            // Selection churn in a suggestion list does not prove that editable focus moved.
            if (focused || sensitive) editing = null
            return
        }
        val source = node.teachingSource()
        val old = editing
        if (old != null && old.source == source && old.revision == revision && now - old.started <= limits.editingMaximumMs) {
            old.last = now
        } else {
            count(CorrelationCounter.EDITABLE_FOCUS_EPISODES)
            editing = Editing(source, TeachingBefore.from(snapshot!!), fingerprint(node), revision, now, now)
        }
    }

    fun nullClick(event: RecordingEvent, snapshot: AccessibilitySnapshot, revision: Long, now: Long) {
        if (event.sessionId != sessionId || event.packageName != targetPackage || !valid(snapshot) || event.sensitive ||
            snapshot.capturedAtEpochMs > event.receivedAtEpochMs) return
        val old = click
        if (old != null) {
            if (old.notificationMs == event.notificationTimeMs) return // same pending notification, no deadline extension
            old.ambiguous = true
            count(CorrelationCounter.CLICK_COMPETING_NOTIFICATION)
            return
        }
        val pending = Click(TeachingBefore.from(snapshot, retainCandidates = true), revision, event.receivedAtEpochMs,
            event.notificationTimeMs, now + limits.clickWindowMs, ambiguous = now <= blockedUntil)
        click = pending
        count(CorrelationCounter.NULL_SOURCE_CLICK_PENDING)
        signals.filter { now - it.receivedMs <= limits.clickWindowMs }.forEach { consider(pending, it) }
    }

    private fun consider(pending: Click, signal: Signal) {
        // Both timestamps are Android notification/event times; receipt time only bounds state lifetime.
        if (abs(signal.notificationMs - pending.notificationMs) > limits.clickWindowMs) return
        val resolution = resolve(signal.source, pending.before.nodes)
        val node = (resolution as? TargetResolution.Resolved)?.node
        if (node == null || !plausible(node)) { pending.ambiguous = true; return }
        if (pending.candidate != null && pending.candidate!!.teachingSource() != node.teachingSource()) pending.ambiguous = true
        else { pending.candidate = node.teachingStructure(); pending.via = signal.trigger }
    }

    fun poll(snapshot: AccessibilitySnapshot?, revision: Long, now: Long): CorrelatedAction? = finishClick(snapshot, revision, now, false)
    fun actionBoundary(snapshot: AccessibilitySnapshot, revision: Long, now: Long, notificationMs: Long? = null): CorrelatedAction? {
        val pending = click ?: return null
        if (notificationMs != null && notificationMs <= pending.notificationMs) return null
        if (notificationMs == null && snapshot.capturedAtEpochMs < pending.epochMs) { cancelClick(); return null }
        return finishClick(snapshot, revision, now, true)
    }
    private fun finishClick(snapshot: AccessibilitySnapshot?, revision: Long, now: Long, boundary: Boolean): CorrelatedAction? {
        val pending = click ?: return null
        if (!valid(snapshot) || revision != pending.revision || snapshot!!.capturedAtEpochMs < pending.before.epochMs) { cancelClick(); return null }
        if (!boundary && now < pending.deadline) return null
        click = null
        if (now - pending.deadline > limits.clickWindowMs) { count(CorrelationCounter.CLICK_CORRELATION_TIMEOUT); return null }
        if (pending.ambiguous) { count(CorrelationCounter.CLICK_CORRELATION_AMBIGUOUS); return null }
        val node = pending.candidate
        if (node == null) {
            count(if (boundary) CorrelationCounter.CLICK_CORRELATION_CANCELLED else CorrelationCounter.CLICK_CORRELATION_TIMEOUT); return null
        }
        if (boundary) count(CorrelationCounter.CLICK_FINALIZED_AT_ACTION_BOUNDARY)
        count(if (pending.via == SnapshotTrigger.VIEW_FOCUSED) CorrelationCounter.CLICK_CORRELATED_FROM_FOCUS
              else CorrelationCounter.CLICK_CORRELATED_FROM_SELECTION)
        val after = snapshot.takeIf { it.snapshotId != pending.before.id && it.capturedAtEpochMs >= pending.epochMs }
            ?.screenSignature?.teachingStructure()
        return CorrelatedAction(ActionType.CLICK, node, pending.before, pending.epochMs, pending.notificationMs, after)
    }

    fun snapshot(snapshot: AccessibilitySnapshot, revision: Long, now: Long): CorrelatedAction? {
        val episode = editing ?: return null
        if (!valid(snapshot) || revision != episode.revision || now - episode.last > limits.editingQuietMs ||
            now - episode.started > limits.editingMaximumMs || snapshot.capturedAtEpochMs < episode.before.epochMs) { editing = null; return null }
        val node = (resolve(episode.source, snapshot.nodes) as? TargetResolution.Resolved)?.node
        if (node == null || !node.editable || !plausible(node)) {
            if (node != null && SnapshotPrivacy.isSensitive(node.password, node.inputType)) count(CorrelationCounter.SENSITIVE_EDITABLE_OMITTED)
            editing = null; return null
        }
        if (snapshot.snapshotId == episode.before.id) return null
        val digest = fingerprint(node)
        val old = episode.digest
        val before = episode.before
        episode.before = TeachingBefore.from(snapshot)
        episode.digest = digest
        if (old == null || digest == null || MessageDigest.isEqual(old, digest)) return null
        count(CorrelationCounter.EDITABLE_FINGERPRINT_CHANGES)
        episode.last = now
        if (episode.direct) {
            episode.direct = false; count(CorrelationCounter.FALLBACK_TEXT_COALESCED); return null
        }
        episode.fallbackProduced = true
        return CorrelatedAction(ActionType.SET_TEXT, node.teachingStructure(), before,
            snapshot.capturedAtEpochMs, 0, snapshot.screenSignature.teachingStructure())
    }

    fun isEditing(snapshot: AccessibilitySnapshot?, revision: Long, now: Long): Boolean {
        val episode = editing ?: return false
        if (!valid(snapshot) || revision != episode.revision || now - episode.last > limits.editingQuietMs ||
            now - episode.started > limits.editingMaximumMs) { editing = null; return false }
        val node = (resolve(episode.source, snapshot!!.nodes) as? TargetResolution.Resolved)?.node
        if (node == null || !node.editable || !plausible(node)) { editing = null; return false }
        return true
    }

    fun direct(type: ActionType, node: UiNodeDescriptor) {
        cancelClick()
        if (type == ActionType.SET_TEXT && editing?.source == node.teachingSource()) editing?.direct = true
        else if (type != ActionType.CLICK || editing?.source != node.teachingSource()) editing = null
    }
    /** A late direct notification for an already observed editable state cannot create a second action.
     * If it signals NEW input, a subsequent changed snapshot will supply that evidence instead. */
    fun textAlreadyCovered(node: UiNodeDescriptor, snapshot: AccessibilitySnapshot, now: Long): Boolean {
        val episode = editing ?: return false
        if (!episode.fallbackProduced || episode.source != node.teachingSource() || episode.before.id != snapshot.snapshotId ||
            !valid(snapshot) || now - episode.last > limits.editingQuietMs || now - episode.started > limits.editingMaximumMs) return false
        count(CorrelationCounter.DIRECT_TEXT_COVERED_BY_FALLBACK)
        return true
    }
    private fun fingerprint(node: UiNodeDescriptor): ByteArray? {
        if (SnapshotPrivacy.isSensitive(node.password, node.inputType) || !node.editable) return null
        // Null is unknown evidence, never interpreted as an empty field. Never hash descriptions/labels.
        val text = node.text ?: run { count(CorrelationCounter.EDITABLE_TEXT_UNAVAILABLE); return null }
        val bytes = text.toByteArray(Charsets.UTF_8)
        return try { Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(bytes) } }
        finally { bytes.fill(0) }
    }
    private fun cancelClick() { if (click != null) count(CorrelationCounter.CLICK_CORRELATION_CANCELLED); click = null }
    fun pendingDelay(now: Long): Long? = click?.let { (it.deadline - now).coerceAtLeast(1) }
    fun invalidate() { cancelClick(); signals.clear(); editing = null; blockedUntil = Long.MIN_VALUE }
    fun close() { invalidate(); key.fill(0); closed = true }
}
