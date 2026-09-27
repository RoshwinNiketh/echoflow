package com.echoflow.recording

import com.echoflow.accessibility.*
import com.echoflow.flow.ActionType
import java.util.UUID

/** Memory-only teaching evidence. All entry points serialized; no platform objects or dispatch. */
class RecordingSessionController(
    private val sessions: AccessibilitySessionController,
    private val ownPackage: String,
    private val limits: RecordingLimits = RecordingLimits(),
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 },
    private val epochMs: () -> Long = System::currentTimeMillis,
    private val correlationLimits: CorrelationLimits = CorrelationLimits(),
) : AutoCloseable {
    private var state = RecordingState.IDLE
    private var bound: AccessibilitySessionState.Active? = null
    private var traceId: String? = null
    private var startedAt = 0L
    private var endedAt: Long? = null
    private val actions = mutableListOf<RecordedAction>()
    private var diagnostic: RecordingDiagnostic? = null
    private var counters = TeachingCounters()
    private var contextLost = false
    private var uncertainUntil: Long? = null
    private var uncertaintyExpired = false
    private var correlator: TeachingInteractionCorrelator? = null
    private var touch: TeachingTouchEpisodeTracker? = null
    private var probeDiagnostics: ProbeDiagnostics? = null
    private val teachingListeners = mutableSetOf<TeachingListener>()
    private data class Key(val resourceId: String?, val className: String?, val bounds: NodeBounds, val path: List<Int>)
    private data class Pending(var action: RecordedAction, val key: Key, val startMs: Long, var lastMs: Long)
    private data class Awaiting(val actionId: String, val beforeSnapshotId: String, val revision: Long, val eventEpochMs: Long)
    private data class Duplicate(val key: Key, val notificationTimeMs: Long, val receivedMs: Long)
    private var pending: Pending? = null
    private var awaiting: Awaiting? = null
    private var lastClick: Duplicate? = null
    private val sessionChanged: () -> Unit = { synchronized(this) { invalidateSessionIfNeeded() } }

    init { sessions.addSessionListener(sessionChanged) }

    @Synchronized fun addTeachingListener(listener: TeachingListener) { teachingListeners.add(listener) }
    @Synchronized fun removeTeachingListener(listener: TeachingListener) { teachingListeners.remove(listener) }

    @Synchronized fun start(experimentalProbe: Boolean = false): Boolean {
        val active = sessions.state() as? AccessibilitySessionState.Active
        if (active == null || active.targetPackage == ownPackage) {
            diagnostic = RecordingDiagnostic.NO_OBSERVATION_SESSION
            return false
        }
        if (isTeaching()) stop()
        bound = active; traceId = UUID.randomUUID().toString(); startedAt = epochMs(); endedAt = null
        actions.clear(); pending = null; awaiting = null; lastClick = null; diagnostic = null
        counters = TeachingCounters(); contextLost = false; uncertainUntil = null; uncertaintyExpired = false
        touch?.stop()
        touch = TeachingTouchEpisodeTracker(active.sessionId, active.targetPackage)
        probeDiagnostics = null
        correlator?.close()
        correlator = TeachingInteractionCorrelator(active.sessionId, active.targetPackage, correlationLimits, counters::correlation)
        state = if (currentSnapshot() != null) RecordingState.RECORDING else RecordingState.WAITING_FOR_TARGET_SNAPSHOT
        teachingListeners.toList().forEach { it.changed(TeachingLifecycle.Started(traceId!!, active, experimentalProbe)) }
        return true
    }

    @Synchronized fun stop(reason: TeachingStopReason = TeachingStopReason.TEACHING_STOPPED) {
        touch?.stop()
        if (isTeaching()) {
            correlator?.close(); correlator = null; uncertainUntil = null; uncertaintyExpired = false
            flushPending(); awaiting = null; endedAt = epochMs(); state = RecordingState.STOPPED
            teachingListeners.toList().forEach { it.changed(TeachingLifecycle.Stopped(reason)) }
        }
    }

    @Synchronized fun acceptsEvents(sessionId: String): Boolean {
        invalidateSessionIfNeeded()
        return isTeaching() && bound?.sessionId == sessionId
    }

    @Synchronized fun view(): RecordingView {
        invalidateSessionIfNeeded(); flushExpired(nowMs())
        val trace = traceId?.let { RecordedTrace(id = it, targetPackage = bound!!.targetPackage,
            startedAtEpochMs = startedAt, endedAtEpochMs = endedAt,
            actions = frozen(actions + listOfNotNull(pending?.action))) }
        return RecordingView(state, bound?.sessionId, bound?.targetPackage, trace,
            if (pending == null) 0 else 1, diagnostic, counters.snapshot(), touch?.view(nowMs()), probeDiagnostics)
    }

    @Synchronized fun updateProbeDiagnostics(teachingId: String, value: ProbeDiagnostics) {
        if (traceId == teachingId) probeDiagnostics = value
    }
    @Synchronized fun discardProbeEvidence() { touch?.discardEvidence() }
    /** This is synchronous and receives no point, event, or platform object. */
    @Synchronized fun probeSnapshot(sessionId: String): AccessibilitySnapshot? {
        invalidateSessionIfNeeded()
        return if (isTeaching() && bound?.sessionId == sessionId) currentSnapshot() else null
    }

    /** System boundaries bypass package/source expectations and all action-producing recorder paths. */
    @Synchronized fun onTouchBoundary(sessionId: String, trigger: SnapshotTrigger, eventMs: Long,
        targetCurrent: Boolean, receiptEpochMs: Long): Long? {
        invalidateSessionIfNeeded()
        if (!isTeaching() || bound?.sessionId != sessionId) return null
        val tracker = touch ?: return null
        if (trigger != SnapshotTrigger.TOUCH_INTERACTION_START && trigger != SnapshotTrigger.TOUCH_INTERACTION_END) return null
        counters.raw(trigger)
        if (trigger == SnapshotTrigger.TOUCH_INTERACTION_START) {
            tracker.start(eventMs, nowMs(), targetCurrent, currentSnapshot()?.takeIf { it.capturedAtEpochMs <= receiptEpochMs })
        } else if (tracker.end(eventMs, nowMs(), targetCurrent, receiptEpochMs)) return tracker.settleMs
        return null
    }

    /** Called BEFORE the service asks its existing coalescer to capture the resulting screen. */
    @Synchronized fun onEvent(event: RecordingEvent) {
        invalidateSessionIfNeeded()
        if (!isTeaching()) return
        val active = bound ?: return
        if (event.sessionId != active.sessionId) return
        // Controller boundaries enter only through onTouchBoundary, never AccessibilityEvent delivery.
        if (event.trigger == SnapshotTrigger.TOUCH_INTERACTION_START || event.trigger == SnapshotTrigger.TOUCH_INTERACTION_END) return
        touch?.semantic(event.trigger, event.packageName == active.targetPackage, event.notificationTimeMs, nowMs())
        counters.raw(event.trigger)
        counters.context(when (event.packageName) {
            active.targetPackage -> TeachingCounter.TARGET_EVENTS
            ownPackage -> TeachingCounter.OWN_EVENTS
            else -> TeachingCounter.FOREIGN_EVENTS
        })
        fun count(counter: PipelineCounter) = counters.pipeline(event.trigger, counter)
        fun reject(counter: PipelineCounter, reason: RecordingDiagnostic, contextUnavailable: Boolean = false) {
            count(PipelineCounter.OMITTED); count(counter)
            if (reason == RecordingDiagnostic.SENSITIVE_INPUT_OMITTED) correlator?.invalidate()
            if (contextUnavailable) unavailable(reason) else omit(reason)
        }
        if (event.packageName != active.targetPackage || event.packageName == ownPackage) {
            if (event.trigger in TeachingCounters.actionTriggers) {
                count(PipelineCounter.FOREIGN_EVENTS); count(PipelineCounter.SOURCE_SKIPPED)
                count(PipelineCounter.OMITTED); count(PipelineCounter.OMIT_FOREIGN_EVENT)
                diagnostic = RecordingDiagnostic.FOREIGN_EVENT_OMITTED
                // Service window metadata, not the package of this notification, governs context loss.
            }
            return
        }
        // A sensitive signal invalidates editing evidence even while acceptance is suspended.
        if (event.sensitive) correlator?.invalidate()
        pollCorrelation()
        if (!isTeaching()) return
        if (event.trigger == SnapshotTrigger.VIEW_FOCUSED || event.trigger == SnapshotTrigger.VIEW_SELECTED) {
            if (uncertainUntil != null) return
            val before = currentSnapshot()?.takeIf { it.capturedAtEpochMs <= event.receivedAtEpochMs }
            correlator?.focus(event, before, sessions.revision(active) ?: return, nowMs())
            return
        }
        val actionType = when (event.trigger) {
            SnapshotTrigger.VIEW_CLICKED -> ActionType.CLICK
            SnapshotTrigger.VIEW_TEXT_CHANGED -> ActionType.SET_TEXT
            // The event alone does not reliably identify direction across widget types/API versions.
            SnapshotTrigger.VIEW_SCROLLED -> ActionType.SCROLL_UNKNOWN
            else -> return
        }
        count(PipelineCounter.TARGET_EVENTS)
        val inspection = event.sourceInspection ?: SourceInspection(
            present = if (event.sensitive) null else event.source != null,
            packageMatched = event.source?.let { it.packageName == active.targetPackage },
            skipped = event.sensitive)
        when (inspection.present) {
            true -> count(PipelineCounter.SOURCE_PRESENT)
            false -> count(PipelineCounter.SOURCE_MISSING)
            null -> Unit
        }
        when (inspection.packageMatched) {
            true -> count(PipelineCounter.SOURCE_PACKAGE_MATCHED)
            false -> count(PipelineCounter.SOURCE_PACKAGE_MISMATCH)
            null -> Unit
        }
        if (inspection.skipped) count(PipelineCounter.SOURCE_SKIPPED)
        if (inspection.readFailed) count(PipelineCounter.SOURCE_READ_FAILED)
        if (actionType == ActionType.CLICK && inspection.present == false && !inspection.readFailed && !inspection.skipped)
            counters.correlation(CorrelationCounter.NULL_SOURCE_CLICKS)
        val now = nowMs()
        flushExpired(now)
        val before = currentSnapshot()
        if (state != RecordingState.RECORDING || before == null || before.capturedAtEpochMs > event.receivedAtEpochMs) {
            count(PipelineCounter.BEFORE_UNAVAILABLE)
            reject(PipelineCounter.OMIT_BEFORE, RecordingDiagnostic.WAITING_FOR_SNAPSHOT, true); return
        }
        count(PipelineCounter.BEFORE_AVAILABLE)
        state = RecordingState.RECORDING
        if (event.sensitive) { reject(PipelineCounter.OMIT_SENSITIVE, RecordingDiagnostic.SENSITIVE_INPUT_OMITTED); return }
        if (actionType == ActionType.SCROLL_UNKNOWN && event.source?.sensitive != true && correlator?.isEditing(before, sessions.revision(active) ?: return, now) == true) {
            counters.correlation(CorrelationCounter.SCROLL_SUPPRESSED_DURING_EDITING)
            count(PipelineCounter.OMITTED)
            return
        }
        val source = event.source
        if (source == null) {
            reject(if (inspection.packageMatched == false) PipelineCounter.OMIT_SOURCE_PACKAGE else PipelineCounter.OMIT_SOURCE,
                RecordingDiagnostic.SOURCE_UNAVAILABLE)
            if (actionType == ActionType.CLICK && inspection.present == false && !inspection.readFailed && !inspection.skipped) {
                correlator?.nullClick(event, before, sessions.revision(active) ?: return, now)
            }
            return
        }
        if (source.packageName != active.targetPackage) { reject(PipelineCounter.OMIT_SOURCE_PACKAGE, RecordingDiagnostic.FOREIGN_EVENT_OMITTED); return }
        if (source.sensitive) { reject(PipelineCounter.OMIT_SENSITIVE, RecordingDiagnostic.SENSITIVE_INPUT_OMITTED); return }
        val resolution = RecordingTargetResolver.resolve(source, before.nodes)
        count(when (resolution) {
            is TargetResolution.Resolved -> PipelineCounter.RESOLVED
            TargetResolution.Ambiguous -> PipelineCounter.AMBIGUOUS
            TargetResolution.Unresolved -> PipelineCounter.UNRESOLVED
        })
        val node = when (resolution) {
            is TargetResolution.Resolved -> resolution.node
            TargetResolution.Ambiguous -> { reject(PipelineCounter.OMIT_AMBIGUOUS, RecordingDiagnostic.TARGET_AMBIGUOUS); return }
            TargetResolution.Unresolved -> { reject(PipelineCounter.OMIT_UNRESOLVED, RecordingDiagnostic.TARGET_UNRESOLVED); return }
        }
        if (SnapshotPrivacy.isSensitive(node.password, node.inputType)) { reject(PipelineCounter.OMIT_SENSITIVE, RecordingDiagnostic.SENSITIVE_INPUT_OMITTED); return }
        if (actionType == ActionType.SET_TEXT && !node.editable) { reject(PipelineCounter.OMIT_NOT_EDITABLE, RecordingDiagnostic.TEXT_TARGET_NOT_EDITABLE); return }
        if (actionType == ActionType.SET_TEXT && correlator?.textAlreadyCovered(node, before, now) == true) {
            count(PipelineCounter.DUPLICATE_OR_COALESCED); return
        }
        correlator?.actionBoundary(before, sessions.revision(active) ?: return, now, event.notificationTimeMs)?.let(::appendCorrelated)
        if (!isTeaching()) return
        correlator?.direct(actionType, node)
        appendEvidence(actionType, node, TeachingBefore.from(before), event.receivedAtEpochMs,
            event.notificationTimeMs, now, count = ::count)
    }

    /** Direct and correlated evidence share limits, duplicate suppression and burst coalescing. */
    private fun appendEvidence(actionType: ActionType, node: UiNodeDescriptor, before: TeachingBefore,
        eventEpochMs: Long, notificationMs: Long, now: Long, after: ScreenSignature? = null,
        count: (PipelineCounter) -> Unit) {
        val active = bound ?: return
        val key = Key(node.viewIdResourceName, node.className, node.bounds, frozen(node.childIndexPath))
        val duplicate = lastClick
        // Only the identical platform timestamp and structural target qualify as an obvious duplicate.
        if (actionType == ActionType.CLICK && duplicate != null && duplicate.key == key &&
            notificationMs == duplicate.notificationTimeMs && now - duplicate.receivedMs in 0..limits.duplicateWindowMs) {
            count(PipelineCounter.DUPLICATE_OR_COALESCED)
            diagnostic = RecordingDiagnostic.DUPLICATE_OMITTED; return
        }
        val previous = pending
        if (previous != null && previous.key == key && previous.action.action == actionType) {
            count(PipelineCounter.DUPLICATE_OR_COALESCED)
            previous.lastMs = now
            previous.action = previous.action.copy(screenAfter = after)
            awaiting = if (after == null) Awaiting(previous.action.id, before.id, sessions.revision(active) ?: return, eventEpochMs) else null
            diagnostic = null
            return
        }
        flushPending()
        // No reliable intermediate after-screen exists when another distinct action precedes capture.
        awaiting = null
        if (actions.size >= limits.maxActions) {
            count(PipelineCounter.OMITTED); count(PipelineCounter.OMIT_LIMIT)
            diagnostic = RecordingDiagnostic.ACTION_LIMIT_REACHED; stop(); return
        }
        count(PipelineCounter.ACCEPTED)
        val recorded = RecordedAction(UUID.randomUUID().toString(), eventEpochMs, actionType,
            structuralNode(node), structuralSignature(before.signature), screenAfter = after, redactedInput =
                if (actionType == ActionType.SET_TEXT) "[REDACTED]" else null)
        if (actionType == ActionType.SET_TEXT || actionType == ActionType.SCROLL_UNKNOWN) pending = Pending(recorded, key, now, now)
        else actions.add(recorded)
        lastClick = if (actionType == ActionType.CLICK) Duplicate(key, notificationMs, now) else null
        awaiting = if (after == null) Awaiting(recorded.id, before.id, sessions.revision(active) ?: return, eventEpochMs) else null
        diagnostic = null
    }

    /** The service forwards publication results; historical/rejected captures cannot fill after. */
    @Synchronized fun onCapture(result: CaptureResult, diagnosticOnly: Boolean = false) {
        invalidateSessionIfNeeded()
        if (!isTeaching() || sessions.repository.read().latestResult !== result) return
        val snapshot = currentSnapshot()
        if (snapshot == null) touch?.contextUnavailable()
        else touch?.snapshot(snapshot, true, nowMs())
        // A capture requested only by touch diagnostics cannot synthesize/finalize recorded actions.
        if (diagnosticOnly && snapshot != null) return
        if (snapshot == null) {
            if (!contextLost) counters.context(TeachingCounter.CONTEXT_LOSSES)
            contextLost = true
            if (result.status == CaptureStatus.WINDOW_UNAVAILABLE) suspendUncertain()
            else { uncertainUntil = null; uncertaintyExpired = false; unavailable(RecordingDiagnostic.CONTEXT_UNAVAILABLE) }
            return
        }
        expireUncertainty()
        uncertainUntil = null; uncertaintyExpired = false
        contextLost = false
        state = RecordingState.RECORDING
        val wait = awaiting
        if (wait != null && snapshot.snapshotId != wait.beforeSnapshotId && snapshot.capturedAtEpochMs >= wait.eventEpochMs &&
            sessions.isCurrent(bound!!, wait.revision)) {
            val after = structuralSignature(snapshot.screenSignature)
            val waitingPending = pending
            if (waitingPending?.action?.id == wait.actionId) waitingPending.action = waitingPending.action.copy(screenAfter = after)
            else {
                val index = actions.indexOfLast { it.id == wait.actionId }
                if (index >= 0) actions[index] = actions[index].copy(screenAfter = after)
            }
            awaiting = null
        }
        pollCorrelation()
        if (isTeaching()) correlator?.snapshot(snapshot, sessions.revision(bound!!) ?: return, nowMs())?.let { text ->
            correlator?.actionBoundary(snapshot, sessions.revision(bound!!) ?: return, nowMs())?.let(::appendCorrelated)
            if (isTeaching()) appendCorrelated(text)
        }
        flushExpired(nowMs())
    }

    @Synchronized fun contextDiagnostic(counter: CorrelationCounter) {
        invalidateSessionIfNeeded()
        if (isTeaching()) counters.correlation(counter)
    }
    @Synchronized fun tick() { invalidateSessionIfNeeded(); touch?.tick(nowMs()); pollCorrelation(); flushExpired(nowMs()) }
    @Synchronized fun pendingCorrelationDelay(): Long? {
        invalidateSessionIfNeeded()
        expireUncertainty()
        if (!isTeaching()) return null
        val correlation = uncertainUntil?.let { (it - nowMs()).coerceAtLeast(1) } ?: correlator?.pendingDelay(nowMs())
        return listOfNotNull(correlation, touch?.pendingDelay(nowMs())).minOrNull()
    }
    @Synchronized fun needsContextRecovery(): Boolean = isTeaching() &&
        sessions.repository.read().latestResult?.status == CaptureStatus.WINDOW_UNAVAILABLE
    private fun suspendUncertain() {
        if (uncertainUntil == null && !uncertaintyExpired) {
            uncertainUntil = nowMs() + correlationLimits.uncertaintyGraceMs
            counters.correlation(CorrelationCounter.TRANSIENT_UNCERTAIN_SUSPENDED)
        }
        expireUncertainty()
        awaiting = null; diagnostic = RecordingDiagnostic.CONTEXT_UNAVAILABLE
        state = RecordingState.WAITING_FOR_TARGET_SNAPSHOT
    }
    private fun expireUncertainty() {
        val deadline = uncertainUntil ?: return
        if (nowMs() >= deadline) {
            counters.correlation(CorrelationCounter.UNCERTAIN_GRACE_EXPIRED)
            uncertainUntil = null; uncertaintyExpired = true; correlator?.invalidate()
            flushPending(); awaiting = null; lastClick = null
        }
    }
    private fun pollCorrelation() {
        expireUncertainty()
        if (!isTeaching() || uncertainUntil != null) return
        val active = bound ?: return
        correlator?.poll(currentSnapshot(), sessions.revision(active) ?: return, nowMs())?.let(::appendCorrelated)
    }
    private fun appendCorrelated(evidence: CorrelatedAction) {
        if (!isTeaching() || currentSnapshot() == null) return
        flushExpired(nowMs())
        appendEvidence(evidence.type, evidence.node, evidence.before, evidence.epochMs, evidence.notificationMs,
            nowMs(), evidence.after) { outcome ->
            if (outcome == PipelineCounter.ACCEPTED) counters.correlation(
                if (evidence.type == ActionType.CLICK) CorrelationCounter.CORRELATED_CLICK_ACCEPTED else CorrelationCounter.FALLBACK_TEXT_ACCEPTED)
            if (outcome == PipelineCounter.DUPLICATE_OR_COALESCED) counters.correlation(
                if (evidence.type == ActionType.CLICK) CorrelationCounter.CORRELATED_CLICK_DUPLICATE else CorrelationCounter.FALLBACK_TEXT_COALESCED)
        }
    }

    private fun isTeaching() = state == RecordingState.RECORDING || state == RecordingState.WAITING_FOR_TARGET_SNAPSHOT
    private fun currentSnapshot(): AccessibilitySnapshot? {
        val active = bound ?: return null
        if (!sessions.isCurrent(active)) return null
        val result = sessions.repository.read().latestResult ?: return null
        val snapshot = result.snapshot ?: return null
        return snapshot.takeIf { result.status == CaptureStatus.SUCCESS && !it.incomplete &&
            it.sessionId == active.sessionId && it.targetPackage == active.targetPackage && it.foregroundPackage == active.targetPackage }
    }
    private fun flushExpired(now: Long) {
        val value = pending ?: return
        val text = value.action.action == ActionType.SET_TEXT
        if (now - value.lastMs >= (if (text) limits.textQuietMs else limits.scrollQuietMs) ||
            now - value.startMs >= (if (text) limits.maxTextBurstMs else limits.maxScrollBurstMs)) flushPending()
    }
    private fun flushPending() { pending?.let { actions.add(it.action) }; pending = null }
    private fun omit(reason: RecordingDiagnostic) { flushPending(); awaiting = null; lastClick = null; diagnostic = reason }
    private fun unavailable(reason: RecordingDiagnostic) {
        if (uncertainUntil != null) { awaiting = null; diagnostic = reason }
        else { correlator?.invalidate(); omit(reason) }
        state = RecordingState.WAITING_FOR_TARGET_SNAPSHOT
    }
    private fun invalidateSessionIfNeeded() {
        val active = bound ?: return
        if (isTeaching() && !sessions.isCurrent(active)) { stop(TeachingStopReason.OBSERVATION_CHANGED); diagnostic = RecordingDiagnostic.OBSERVATION_CHANGED }
    }
    private fun structuralNode(node: UiNodeDescriptor) = node.copy(text = null, contentDescription = null,
        siblingTexts = emptyList(), childIndexPath = frozen(node.childIndexPath),
        supportedActions = node.supportedActions?.let(::frozen))
    // Real observed structural anchors only; omit labels so echoed typed values cannot enter a trace.
    private fun structuralSignature(signature: ScreenSignature) = signature.copy(
        anchorViewIds = frozen(signature.anchorViewIds), anchorLabels = emptyList())

    override fun close() { stop(); sessions.removeSessionListener(sessionChanged) }
}

/** Shared between service and diagnostics, never automatically restores a trace after process death. */
object TeachingRecording {
    private var instance: RecordingSessionController? = null
    @Synchronized fun get(ownPackage: String): RecordingSessionController = instance ?: RecordingSessionController(
        AccessibilityObservation.sessions, ownPackage).also { instance = it }
}
