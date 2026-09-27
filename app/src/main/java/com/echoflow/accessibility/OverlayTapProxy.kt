package com.echoflow.accessibility

import java.util.Collections

enum class ProxyStatus { IDLE, WAITING_FOR_TARGET, WAITING_FOR_TARGET_STABILITY, ARMED, WAITING_FOR_DISPATCH_SETTLE, DISPATCHING, WAITING_AFTER, COMPLETED,
    TARGET_UNSTABLE, CONTEXT_LOST_DURING_TAP, CONTEXT_LOST_BEFORE_DISPATCH, UNSUPPORTED, NO_OBSERVATION, TEACHING_ACTIVE, CONTEXT_LOST, NOT_A_TAP, UNSAFE_REGION,
    ADD_FAILED, REMOVE_FAILED, DISPATCH_REJECTED, CANCELLED, TIMEOUT, STOPPED, ERROR }
enum class ProxyCounter { OVERLAY_ARM_ATTEMPTS, OVERLAY_ARMED, OVERLAY_ADD_FAILED,
    TOUCH_DOWN, TOUCH_UP, TOUCH_CANCEL, MOVEMENT_ABORT, MULTITOUCH_ABORT, TIMEOUT,
    POINT_UNIQUE, POINT_AMBIGUOUS, POINT_UNRESOLVED, POINT_SENSITIVE_REJECTED,
    OVERLAY_REMOVED_BEFORE_DISPATCH, GESTURE_DISPATCH_ATTEMPTED, GESTURE_DISPATCH_ACCEPTED,
    GESTURE_DISPATCH_REJECTED, GESTURE_COMPLETED, GESTURE_CANCELLED, AFTER_CAPTURE_REQUESTED,
    AFTER_CAPTURE_AVAILABLE, SCREEN_CHANGED, CLEANUP_FAILURE, TARGET_STABILITY_STARTED,
    TARGET_STABILITY_CANCELLED, TARGET_STABILITY_CONFIRMED, OVERLAY_REARM_WAIT,
    OVERLAY_REMOVED_FOR_TRANSIENT_CONTEXT, OVERLAY_INSTALL_COUNT, TARGET_UNSTABLE, CONTEXT_LOST_DURING_TAP,
    DISPATCH_SETTLE_STARTED, DISPATCH_SETTLE_COMPLETED, CONTEXT_LOST_BEFORE_DISPATCH,
    GESTURE_COMPLETED_NO_OBSERVED_CHANGE, GESTURE_COMPLETED_WITH_OBSERVED_CHANGE,
    CONTEXT_CURRENT_ACTIVE_TARGET, CONTEXT_CURRENT_RECOVERED,
    CONTEXT_UNCERTAIN_NO_ROOT, CONTEXT_UNCERTAIN_OVERLAY_RECOVERY_FAILED,
    CONTEXT_DEPARTED_APPLICATION }
enum class ProxyContextPhase { WAITING_FOR_TARGET, WAITING_FOR_TARGET_STABILITY, ARMED,
    WAITING_FOR_DISPATCH_SETTLE, DISPATCHING, WAITING_AFTER }
internal data class ProxyContextObservation(val phase: ProxyContextPhase, val context: TargetContext,
    val reason: TargetContextReason, val activeOwner: WindowPackage,
    val activeWindowKind: WindowKind?, val trigger: SnapshotTrigger)

internal data class ProxyDiagnostics(val armed: Boolean, val busy: Boolean, val status: ProxyStatus,
    val counters: Map<ProxyCounter, Long>, val candidate: ProxyCandidate?, val beforeId: String?,
    val afterId: String?, val comparison: ProxyComparison?, val ambiguity: ProxyAmbiguityDiagnostics? = null,
    val lastContext: ProxyContextObservation? = null,
    val contextLossByPhase: Map<ProxyContextPhase, Long> = emptyMap()) {
    fun display(): String = buildString {
        append("armed=$armed busy=$busy status=$status\n")
        append(counters.entries.chunked(2).joinToString("\n") { row -> row.joinToString("  ") { "${it.key}=${it.value}" } })
        append("\nGesture completion describes injection only; app behavior is unverified.")
        append("\nbefore=${beforeId != null} after=${afterId != null}")
        comparison?.let { append("\nscreenChanged=${it.screenChanged} uniqueFocusedAppeared=${it.uniqueFocusedAfter}" +
            " uniqueEditableFocusedAppeared=${it.uniqueEditableFocusedAfter} newEditableAfter=${it.newEditableAfter} treeChanged=${it.treeChanged} observedEffect=${it.observedEffect}") }
        lastContext?.let {
            append("\nLast context: phase=${it.phase} context=${it.context} reason=${it.reason}")
            append(" activeOwner=${it.activeOwner} activeWindowKind=${it.activeWindowKind ?: "NOT_FOUND"} trigger=${it.trigger}")
        }
        if (contextLossByPhase.isNotEmpty()) append("\nContext loss by phase: " +
            contextLossByPhase.entries.joinToString { "${it.key}=${it.value}" })
        ambiguity?.let { append("\n" + it.display()) }
        candidate?.let { append("\nresourceId=${it.resourceId ?: "NONE"} class=${it.className ?: "NONE"} clickable=${it.clickable} editable=${it.editable}") }
    }
}
internal enum class ProxyTouch { DOWN, MOVE, UP, CANCEL, MULTI, OTHER }
internal fun interface ProxyGesture { fun dispatch(done: (Boolean) -> Unit): Boolean }
internal data class ProxyTargetEvidence(val context: TargetContext, val snapshot: AccessibilitySnapshot?,
    val diagnostic: TargetContextDiagnostic? = null)
internal interface OverlayProxyPort {
    fun supported(): Boolean
    fun observation(): AccessibilitySessionState.Active?
    fun reserveRecorder(): Boolean
    fun releaseRecorder()
    fun evidence(session: AccessibilitySessionState.Active): ProxyTargetEvidence
    fun addOverlay()
    fun overlayAbsent(): Boolean
    fun removeOverlay(): Boolean
    fun emergencyCleanup()
    fun safePoint(x: Float, y: Float): Boolean
    fun prepareTap(x: Float, y: Float): ProxyGesture
    fun requestCapture(session: AccessibilitySessionState.Active)
}

/** One consumed physical tap, one forwarding attempt. No Android objects, histories or action recorder. */
internal class OverlayTapProxy(private val port: OverlayProxyPort, private val scheduler: CaptureScheduler,
    private val now: () -> Long, private val slop: Float, private val publish: (ProxyDiagnostics) -> Unit,
    private val lifetimeMs: Long = 30_000, private val tapMs: Long = 700,
    private val stabilityMs: Long = 400, private val maxOverlayInstallsPerAttempt: Int = 3, private val dispatchSettleMs: Long = 80) {
    init { require(slop > 0 && lifetimeMs in 1..30_000 && tapMs in 1..700 && stabilityMs in 300..500 && maxOverlayInstallsPerAttempt in 1..3 && dispatchSettleMs in 50..120) }
    // The only retained raw point; cleared before gesture dispatch and on every cleanup path.
    private data class PendingTap(val x: Float, val y: Float, val time: Long, val receipt: Long, val pointer: Int)
    private var pending: PendingTap? = null
    private var session: AccessibilitySessionState.Active? = null
    private var reserved = false
    private var overlayAttempted = false
    private var status = ProxyStatus.IDLE
    private var busy = false
    private var ticket = 0L
    private var deadline = 0L
    private var stability: ScheduledCapture? = null
    private var stabilityGeneration = 0L
    private var stabilityUntil = 0L
    private var installs = 0
    private var touchStarted = false
    private var targetAcquired = false
    private var lifetime: ScheduledCapture? = null
    private var stageTimer: ScheduledCapture? = null
    private var settle: ScheduledCapture? = null
    private var captureRequested = false
    private var afterFence: String? = null
    private var before: ProxyScreen? = null
    private var beforeId: String? = null
    private var afterId: String? = null
    private var comparison: ProxyComparison? = null
    private var candidate: ProxyCandidate? = null
    private var ambiguity: ProxyAmbiguityDiagnostics? = null
    private var counters = LongArray(ProxyCounter.entries.size)
    private var lastContext: ProxyContextObservation? = null
    private var contextLossCounts = LongArray(ProxyContextPhase.entries.size)
    fun view() = ProxyDiagnostics(status == ProxyStatus.ARMED, busy, status,
        Collections.unmodifiableMap(ProxyCounter.entries.associateWith { counters[it.ordinal] }), candidate, beforeId, afterId, comparison, ambiguity, lastContext,
        Collections.unmodifiableMap(ProxyContextPhase.entries.associateWith { contextLossCounts[it.ordinal] }))
    private fun emit() = publish(view())
    private fun phase() = when (status) {
        ProxyStatus.WAITING_FOR_TARGET -> ProxyContextPhase.WAITING_FOR_TARGET
        ProxyStatus.WAITING_FOR_TARGET_STABILITY -> ProxyContextPhase.WAITING_FOR_TARGET_STABILITY
        ProxyStatus.ARMED -> ProxyContextPhase.ARMED
        ProxyStatus.WAITING_FOR_DISPATCH_SETTLE -> ProxyContextPhase.WAITING_FOR_DISPATCH_SETTLE
        ProxyStatus.DISPATCHING -> ProxyContextPhase.DISPATCHING
        ProxyStatus.WAITING_AFTER -> ProxyContextPhase.WAITING_AFTER
        else -> null
    }
    /** Fixed categories only. Called before the lifecycle consumes an evaluated context. */
    fun recordContext(diagnostic: TargetContextDiagnostic) {
        if (!busy) return
        val phase = phase() ?: return
        lastContext = ProxyContextObservation(phase, diagnostic.context, diagnostic.reason,
            diagnostic.activeOwner, diagnostic.activeWindowKind, diagnostic.trigger)
        if (diagnostic.context != TargetContext.CURRENT && contextLossCounts[phase.ordinal] < Long.MAX_VALUE)
            contextLossCounts[phase.ordinal]++
        when (diagnostic.reason) {
            TargetContextReason.CURRENT_ACTIVE_TARGET_ROOT -> count(ProxyCounter.CONTEXT_CURRENT_ACTIVE_TARGET)
            TargetContextReason.CURRENT_RECOVERED_CACHED_TARGET -> count(ProxyCounter.CONTEXT_CURRENT_RECOVERED)
            TargetContextReason.UNCERTAIN_NO_ACTIVE_ROOT -> count(ProxyCounter.CONTEXT_UNCERTAIN_NO_ROOT)
            TargetContextReason.UNCERTAIN_OVERLAY_OR_IME_WITHOUT_CACHED_TARGET,
            TargetContextReason.UNCERTAIN_CACHED_TARGET_WINDOW_NOT_FOUND,
            TargetContextReason.UNCERTAIN_RECOVERED_ROOT_UNAVAILABLE,
            TargetContextReason.UNCERTAIN_RECOVERED_ROOT_NOT_TARGET -> count(ProxyCounter.CONTEXT_UNCERTAIN_OVERLAY_RECOVERY_FAILED)
            TargetContextReason.DEPARTED_ACTIVE_FOREIGN_APPLICATION -> count(ProxyCounter.CONTEXT_DEPARTED_APPLICATION)
            else -> Unit
        }
        emit()
    }
    private fun count(value: ProxyCounter) { if (counters[value.ordinal] < Long.MAX_VALUE) counters[value.ordinal]++ }
    private fun valid(snapshot: AccessibilitySnapshot?): AccessibilitySnapshot? = snapshot?.takeIf {
        !it.incomplete && it.sessionId == session?.sessionId && it.targetPackage == session?.targetPackage &&
            it.foregroundPackage == session?.targetPackage && it.nodes.size <= 5_000 && it.nodes.all { n -> n.packageName == it.targetPackage }
    }
    private fun current(): AccessibilitySnapshot? = session?.takeIf { port.observation() == it }?.let {
        val evidence = port.evidence(it)
        evidence.diagnostic?.let(::recordContext)
        if (evidence.context == TargetContext.CURRENT) valid(evidence.snapshot) else null
    }
    private fun cancelStability() {
        if (stability != null) count(ProxyCounter.TARGET_STABILITY_CANCELLED)
        stability?.cancel(); stability = null; stabilityGeneration++
    }
    private fun waitForRecovery() {
        cancelStability()
        if (overlayAttempted) {
            if (!remove()) { stop(ProxyStatus.REMOVE_FAILED); return }
            count(ProxyCounter.OVERLAY_REMOVED_FOR_TRANSIENT_CONTEXT)
            count(ProxyCounter.OVERLAY_REARM_WAIT)
        }
        pending = null; before = null; beforeId = null; candidate = null; ambiguity = null; afterId = null; comparison = null
        status = ProxyStatus.WAITING_FOR_TARGET
        emit()
    }
    private fun lostDuringTap() {
        if (status == ProxyStatus.WAITING_FOR_DISPATCH_SETTLE) { stop(ProxyStatus.CONTEXT_LOST_BEFORE_DISPATCH); return }
        count(ProxyCounter.CONTEXT_LOST_DURING_TAP)
        stop(ProxyStatus.CONTEXT_LOST_DURING_TAP)
    }
    fun arm() {
        if (busy || overlayAttempted) return
        counters = LongArray(ProxyCounter.entries.size); lastContext = null
        contextLossCounts = LongArray(ProxyContextPhase.entries.size); candidate = null; ambiguity = null; beforeId = null; afterId = null; comparison = null
        count(ProxyCounter.OVERLAY_ARM_ATTEMPTS)
        try {
            if (!port.supported()) { status = ProxyStatus.UNSUPPORTED; emit(); return }
            session = port.observation()
            if (session == null) { status = ProxyStatus.NO_OBSERVATION; emit(); return }
            if (!port.reserveRecorder()) { session = null; status = ProxyStatus.TEACHING_ACTIVE; emit(); return }
            installs = 0; touchStarted = false; targetAcquired = false
            reserved = true; busy = true; status = ProxyStatus.WAITING_FOR_TARGET
            val generation = ++ticket; deadline = now() + lifetimeMs
            lifetime = scheduler.schedule(lifetimeMs) { if (generation == ticket && busy) timeout() }
            refresh(); emit()
        } catch (_: RuntimeException) { stop(ProxyStatus.ERROR) }
    }
    /** Called on canonical captures/context notifications, never a polling loop. */
    fun contextChanged(context: TargetContext, diagnostic: TargetContextDiagnostic? = null) {
        if (!busy) return
        try {
            diagnostic?.let(::recordContext)
            if (port.observation() != session) { stop(ProxyStatus.CONTEXT_LOST); return }
            if (now() >= deadline) { timeout(); return }
            if (context == TargetContext.CURRENT) { refresh(); return }
            if (touchStarted) lostDuringTap()
            else if (context == TargetContext.DEPARTED && targetAcquired) stop(ProxyStatus.CONTEXT_LOST)
            else waitForRecovery()
        } catch (_: RuntimeException) { stop(ProxyStatus.ERROR) }
    }

    fun refresh() {
        if (!busy) return
        try {
            if (now() >= deadline) { timeout(); return }
            if (port.observation() != session) { stop(ProxyStatus.CONTEXT_LOST); return }
            val evidence = port.evidence(session!!)
            evidence.diagnostic?.let(::recordContext)
            val snapshot = if (evidence.context == TargetContext.CURRENT) valid(evidence.snapshot) else null
            if (evidence.context == TargetContext.DEPARTED && targetAcquired) {
                if (touchStarted) lostDuringTap() else stop(ProxyStatus.CONTEXT_LOST)
                return
            }
            if (snapshot == null) {
                if (touchStarted) lostDuringTap()
                else waitForRecovery()
                return
            }
            targetAcquired = true
            if (status == ProxyStatus.WAITING_FOR_TARGET) {
                status = ProxyStatus.WAITING_FOR_TARGET_STABILITY
                count(ProxyCounter.TARGET_STABILITY_STARTED)
                stabilityUntil = now() + stabilityMs
                val generation = ++stabilityGeneration
                stability = scheduler.schedule(stabilityMs) {
                    if (busy && generation == stabilityGeneration && status == ProxyStatus.WAITING_FOR_TARGET_STABILITY) refresh()
                }
                emit()
            } else if (status == ProxyStatus.WAITING_FOR_TARGET_STABILITY && now() >= stabilityUntil) {
                stability?.cancel(); stability = null; stabilityGeneration++
                count(ProxyCounter.TARGET_STABILITY_CONFIRMED)
                if (installs >= maxOverlayInstallsPerAttempt) {
                    count(ProxyCounter.TARGET_UNSTABLE); stop(ProxyStatus.TARGET_UNSTABLE); return
                }
                installs++; count(ProxyCounter.OVERLAY_INSTALL_COUNT)
                overlayAttempted = true
                try { port.addOverlay() } catch (_: RuntimeException) {
                    count(ProxyCounter.OVERLAY_ADD_FAILED); stop(ProxyStatus.ADD_FAILED); return
                }
                status = ProxyStatus.ARMED; count(ProxyCounter.OVERLAY_ARMED); emit()
            } else if (status == ProxyStatus.WAITING_AFTER && captureRequested && snapshot.snapshotId != beforeId && snapshot.snapshotId != afterFence) {
                val old = before ?: return
                val next = ProxyScreen.from(snapshot)
                comparison = compareProxyScreens(old, next); afterId = next.id
                count(ProxyCounter.AFTER_CAPTURE_AVAILABLE)
                if (comparison!!.screenChanged) count(ProxyCounter.SCREEN_CHANGED)
                count(if (comparison!!.observedEffect) ProxyCounter.GESTURE_COMPLETED_WITH_OBSERVED_CHANGE
                    else ProxyCounter.GESTURE_COMPLETED_NO_OBSERVED_CHANGE)
                finish(ProxyStatus.COMPLETED)
            }
        } catch (_: RuntimeException) { stop(ProxyStatus.ERROR) }
    }
    fun touch(action: ProxyTouch, x: Float, y: Float, eventTime: Long, pointer: Int, pointerCount: Int) {
        if (status != ProxyStatus.ARMED) return
        try {
            if (action == ProxyTouch.DOWN) touchStarted = true
            if (now() >= deadline) { timeout(); return }
            if (pointerCount != 1 || action == ProxyTouch.MULTI) { count(ProxyCounter.MULTITOUCH_ABORT); stop(ProxyStatus.NOT_A_TAP); return }
            if (action == ProxyTouch.CANCEL) { count(ProxyCounter.TOUCH_CANCEL); stop(ProxyStatus.CANCELLED); return }
            if (!x.isFinite() || !y.isFinite() || !port.safePoint(x, y)) { stop(ProxyStatus.UNSAFE_REGION); return }
            if (action == ProxyTouch.DOWN) {
                count(ProxyCounter.TOUCH_DOWN)
                if (pending != null || eventTime < 0) { stop(ProxyStatus.NOT_A_TAP); return }
                val snapshot = current() ?: run { lostDuringTap(); return }
                before = ProxyScreen.from(snapshot); beforeId = snapshot.snapshotId
                pending = PendingTap(x, y, eventTime, now(), pointer)
                val generation = ticket
                stageTimer = scheduler.schedule(tapMs + 1) { if (generation == ticket && pending != null) stop(ProxyStatus.NOT_A_TAP) }
                emit(); return
            }
            val tap = pending ?: run { stop(ProxyStatus.NOT_A_TAP); return }
            if (pointer != tap.pointer || eventTime < tap.time || eventTime - tap.time > tapMs || now() - tap.receipt > tapMs) {
                stop(ProxyStatus.NOT_A_TAP); return
            }
            if ((x - tap.x) * (x - tap.x) + (y - tap.y) * (y - tap.y) > slop * slop) {
                count(ProxyCounter.MOVEMENT_ABORT); stop(ProxyStatus.NOT_A_TAP); return
            }
            if (action == ProxyTouch.MOVE) return
            if (action != ProxyTouch.UP) { stop(ProxyStatus.NOT_A_TAP); return }
            count(ProxyCounter.TOUCH_UP)
            val snapshot = current() ?: run { lostDuringTap(); return }
            before = ProxyScreen.from(snapshot); beforeId = snapshot.snapshotId
            val resolution = ProxyPointResolver.resolve(tap.x, tap.y, snapshot.targetPackage, snapshot.nodes, snapshot.inputFocus)
            candidate = resolution.candidate
            ambiguity = resolution.ambiguity
            count(when (resolution.outcome) {
                ProxyResolution.UNIQUE -> ProxyCounter.POINT_UNIQUE
                ProxyResolution.AMBIGUOUS -> ProxyCounter.POINT_AMBIGUOUS
                ProxyResolution.UNRESOLVED -> ProxyCounter.POINT_UNRESOLVED
                ProxyResolution.SENSITIVE -> ProxyCounter.POINT_SENSITIVE_REJECTED
            })
            stageTimer?.cancel(); stageTimer = null
            status = ProxyStatus.DISPATCHING // Duplicate/reentrant touch callbacks cannot consume a second shot.
            if (!remove()) { pending = null; finish(ProxyStatus.REMOVE_FAILED); return }
            count(ProxyCounter.OVERLAY_REMOVED_BEFORE_DISPATCH)
            status = ProxyStatus.WAITING_FOR_DISPATCH_SETTLE
            count(ProxyCounter.DISPATCH_SETTLE_STARTED)
            val generation = ticket
            // Include removal settling in the existing callback/after safety timeout.
            stageTimer = scheduler.schedule(2_000) { if (ticket == generation && busy) timeout() }
            settle = scheduler.schedule(dispatchSettleMs) { dispatchAfterSettle(generation) }
            emit()
        } catch (_: RuntimeException) { stop(ProxyStatus.ERROR) }
    }
    private fun dispatchAfterSettle(expectedGeneration: Long) {
        if (!busy || ticket != expectedGeneration || status != ProxyStatus.WAITING_FOR_DISPATCH_SETTLE) return
        try {
            if (!port.overlayAbsent()) {
                overlayAttempted = true // Ensure an unexpectedly retained window is cleaned up, never injected through.
                stop(ProxyStatus.CONTEXT_LOST_BEFORE_DISPATCH); return
            }
            if (now() >= deadline || current() == null || overlayAttempted) {
                stop(ProxyStatus.CONTEXT_LOST_BEFORE_DISPATCH); return
            }
            val tap = pending ?: run { stop(ProxyStatus.CONTEXT_LOST_BEFORE_DISPATCH); return }
            count(ProxyCounter.DISPATCH_SETTLE_COMPLETED)
            status = ProxyStatus.DISPATCHING
            val command = try { port.prepareTap(tap.x, tap.y) } finally { pending = null }
            val generation = ticket
            count(ProxyCounter.GESTURE_DISPATCH_ATTEMPTED)
            // Android callback is asynchronous; defensive latching also handles synchronous fake adapters.
            var returned = false; var early: Boolean? = null
            val accepted = command.dispatch { completed ->
                if (!returned) early = completed else gestureResult(generation, completed)
            }
            returned = true
            if (!accepted) { count(ProxyCounter.GESTURE_DISPATCH_REJECTED); finish(ProxyStatus.DISPATCH_REJECTED); return }
            count(ProxyCounter.GESTURE_DISPATCH_ACCEPTED)
            emit(); early?.let { gestureResult(generation, it) }
        } catch (_: RuntimeException) { stop(ProxyStatus.ERROR) }
    }
    private fun gestureResult(generation: Long, completed: Boolean) {
        if (generation != ticket || status != ProxyStatus.DISPATCHING) return
        if (!completed) { count(ProxyCounter.GESTURE_CANCELLED); finish(ProxyStatus.CANCELLED); return }
        count(ProxyCounter.GESTURE_COMPLETED)
        try {
            if (current() == null || now() >= deadline) { lostDuringTap(); return }
            status = ProxyStatus.WAITING_AFTER
            settle = scheduler.schedule(200) {
                if (ticket == generation && status == ProxyStatus.WAITING_AFTER) {
                    try {
                        val baseline = current()
                        if (baseline == null || now() >= deadline) { stop(ProxyStatus.CONTEXT_LOST); return@schedule }
                        afterFence = baseline.snapshotId
                        captureRequested = true; count(ProxyCounter.AFTER_CAPTURE_REQUESTED)
                        port.requestCapture(session!!)
                        emit()
                    } catch (_: RuntimeException) { stop(ProxyStatus.ERROR) }
                }
            }
            emit()
        } catch (_: RuntimeException) { stop(ProxyStatus.ERROR) }
    }
    private fun timeout() { count(ProxyCounter.TIMEOUT); stop(ProxyStatus.TIMEOUT) }
    private fun remove(): Boolean {
        if (!overlayAttempted) return true
        val removed = try { port.removeOverlay() } catch (_: RuntimeException) { false }
        if (removed) overlayAttempted = false
        else {
            count(ProxyCounter.CLEANUP_FAILURE)
            try { port.emergencyCleanup() } catch (_: RuntimeException) { /* never dispatch after failed removal */ }
        }
        return removed
    }
    fun stop(reason: ProxyStatus = ProxyStatus.STOPPED) {
        if (!busy && !overlayAttempted) return
        val terminalReason = if (status == ProxyStatus.WAITING_FOR_DISPATCH_SETTLE &&
            reason in listOf(ProxyStatus.CONTEXT_LOST, ProxyStatus.TIMEOUT, ProxyStatus.CONTEXT_LOST_BEFORE_DISPATCH)) {
            count(ProxyCounter.CONTEXT_LOST_BEFORE_DISPATCH)
            ProxyStatus.CONTEXT_LOST_BEFORE_DISPATCH
        } else reason
        cancelStability()
        pending = null
        val removed = remove()
        candidate = null; ambiguity = null; beforeId = null; afterId = null; comparison = null
        finish(if (removed) terminalReason else ProxyStatus.REMOVE_FAILED)
    }
    private fun finish(reason: ProxyStatus) {
        cancelStability()
        pending = null; before = null; session = null; captureRequested = false; afterFence = null
        busy = false; status = reason; ticket++
        lifetime?.cancel(); lifetime = null; stageTimer?.cancel(); stageTimer = null; settle?.cancel(); settle = null
        if (reserved) { reserved = false; port.releaseRecorder() }
        emit()
    }
}
