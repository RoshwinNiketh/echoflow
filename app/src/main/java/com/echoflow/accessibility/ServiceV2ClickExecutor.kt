package com.echoflow.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.SystemClock
import com.echoflow.v2.execution.*
import com.echoflow.v2.model.*
import com.echoflow.v2.perception.*

/** Sole service-owned one-shot transport; reuses the canonical engine and window selection policy. */
internal class ServiceV2ClickExecutor(private val service: AccessibilityService, private val handler: Handler,
    private val coordinator: V2ClickExecutor, private val connected: () -> Boolean,
    private val conflict: () -> Boolean, private val removeOverlays: () -> Unit) : V2ClickPort {
    private val sessions = AccessibilitySessionController()
    private val engine = AccessibilitySnapshotEngine(sessions)
    private val owner = TargetWindowOwner(service, ObservationDiagnostics())
    private val gate = ServiceCaptureGate(service, conflict)
    private var scheduled: Runnable? = null
    private var live: ClickTicket? = null
    private var completion: ((ClickReport) -> Unit)? = null
    private var epoch = 0L
    private var visualState = VisualClickState()
    private var armedAt = 0L

    override fun arm(ticket: ClickTicket, report: (ClickReport) -> Unit) {
        if (live != null) { report(coordinator.result(ticket, failure = ClickFailure.EXECUTION_CONFLICT)); return }
        live = ticket; completion = report
        val started = SystemClock.elapsedRealtime()
        armedAt = started
        visualState = VisualClickState()
        val ticketEpoch = ++epoch
        scheduled = Runnable {
            scheduled = null
            if (ticketEpoch != epoch || live !== ticket) return@Runnable
            if (V2ClickTiming.scheduledFailure(SystemClock.elapsedRealtime() - started) != null) {
                V2ClickDiagnostics.event("ARM_DEADLINE", ClickFailure.DEADLINE_EXPIRED, ticket,
                    SystemClock.elapsedRealtime() - started, visual = visualState)
                finish(ticket, failure = ClickFailure.DEADLINE_EXPIRED); return@Runnable
            }
            dispatch(ticket, ticketEpoch, started + MAX_ARM_AGE_MS)
        }.also { handler.postDelayed(it, RETURN_DELAY_MS) }
    }

    private fun dispatch(ticket: ClickTicket, ticketEpoch: Long, deadline: Long) {
        var stage = "PRECHECK"
        var windowReason: CaptureRejection? = null
        fun reject(failure: ClickFailure) {
            V2ClickDiagnostics.event(stage, failure, ticket, SystemClock.elapsedRealtime() - armedAt,
                windowReason = windowReason, visual = visualState)
            finish(ticket, failure = failure)
        }
        visualState = visualState.copy(serviceReady = connected())
        if (visualState.serviceReady != true) { reject(ClickFailure.SERVICE_UNAVAILABLE); return }
        if (conflict()) { reject(ClickFailure.EXECUTION_CONFLICT); return }
        fun authority(): ClickFailure? {
            val (run, generation) = coordinator.identityState(ticket)
            visualState = visualState.copy(runCurrent = run, generationCurrent = generation)
            return coordinator.check(ticket)
        }
        authority()?.let { reject(it); return }
        val pkg = ticket.graph.targetPackage ?: run { reject(ClickFailure.SAFETY_BLOCKED); return }
        val d = ticket.diagnostics
        val window = d.chosenWindowId ?: run { reject(ClickFailure.STALE_WINDOW); return }
        val bounds = d.chosenWindowBounds ?: run { reject(ClickFailure.INVALID_BOUNDS); return }
        val display = d.displayBounds ?: run { reject(ClickFailure.INVALID_BOUNDS); return }
        val mode = d.captureMode ?: run { reject(ClickFailure.SAFETY_BLOCKED); return }
        if (d.maskedWindowCount != 0 || display != VisualRect(0, 0, ticket.graph.screenWidth, ticket.graph.screenHeight)) {
            reject(ClickFailure.SAFETY_BLOCKED); return
        }
        val expected = CapturePermission(window, bounds, display, mode)
        try {
            removeOverlays()
            val session = sessions.start(pkg)
            // Fresh canonical metadata, not OCR/screenshot recapture. No platform handle escapes.
            fun capture(): AccessibilitySnapshot? = engine.capture(pkg, SnapshotTrigger.MANUAL_REQUEST, expectedSession = session) {
                owner.root(session)?.let(::AndroidSnapshotNode)
            }.snapshot
            var latestSnapshot: AccessibilitySnapshot? = null
            var visualCheck: VisualClickCheck? = null
            fun verify(): ClickFailure? {
                if (SystemClock.elapsedRealtime() > deadline) return ClickFailure.DEADLINE_EXPIRED
                visualState = visualState.copy(serviceReady = connected(), windowSafe = null, privacySafe = null)
                if (visualState.serviceReady != true) return ClickFailure.SERVICE_UNAVAILABLE
                if (conflict()) return ClickFailure.EXECUTION_CONFLICT
                if (ticketEpoch != epoch || !sessions.isCurrent(session)) return ClickFailure.CANCELLED
                authority()?.let { return it }
                val selection = gate.inspect(pkg, expected)
                windowReason = selection.diagnostics.rejectionReason
                visualState = visualState.copy(windowSafe = selection is CaptureGateResult.Allowed && selection.permission == expected)
                if (visualState.windowSafe != true) return ClickFailure.STALE_WINDOW
                latestSnapshot = capture()
                val privacy = V2ClickGuard.privacy(ticket, latestSnapshot, session, System.currentTimeMillis())
                visualState = visualState.copy(privacySafe = privacy == null)
                privacy?.let { return it }
                visualCheck = V2VisualClickAuthority.locate(ticket)
                visualState = visualState.copy(visualBboxValid = visualCheck!!.bboxValid, visualCenterValid = visualCheck!!.centerValid)
                visualCheck!!.failure?.let { return it }
                val point = visualCheck!!.point ?: return ClickFailure.INVALID_BOUNDS
                if (covered(window, point)) { visualState = visualState.copy(windowSafe = false); return ClickFailure.SAFETY_BLOCKED }
                // Capture can take time. Check window/occlusion/authority again with no asynchronous gap.
                val finalWindow = gate.inspect(pkg, expected)
                windowReason = finalWindow.diagnostics.rejectionReason
                if (finalWindow !is CaptureGateResult.Allowed || finalWindow.permission != expected) {
                    visualState = visualState.copy(windowSafe = false); return ClickFailure.STALE_WINDOW
                }
                if (covered(window, point)) { visualState = visualState.copy(windowSafe = false); return ClickFailure.SAFETY_BLOCKED }
                if (!sessions.isCurrent(session)) return ClickFailure.CANCELLED
                if (SystemClock.elapsedRealtime() > deadline) return ClickFailure.DEADLINE_EXPIRED
                return authority()
            }
            stage = "VISUAL_VALIDATION"
            verify()?.let { reject(it); return }
            val point = visualCheck!!.point!!
            val path = Path().apply { moveTo(point.x, point.y) }
            val gesture = GestureDescription.Builder().addStroke(
                GestureDescription.StrokeDescription(path, 0, TAP_DURATION_MS)).build()
            // Final fresh privacy/SafetyGate, visual authority and window checks on the main thread.
            stage = "FINAL_VISUAL_VALIDATION"
            verify()?.let { reject(it); return }
            if (visualCheck!!.point != point) { reject(ClickFailure.STALE_RUN); return }
            val finalPrivacy = V2ClickGuard.privacy(ticket, latestSnapshot, session, System.currentTimeMillis())
            visualState = visualState.copy(privacySafe = finalPrivacy == null)
            finalPrivacy?.let { reject(it); return }
            if (SystemClock.elapsedRealtime() > deadline) { reject(ClickFailure.DEADLINE_EXPIRED); return }
            stage = "GESTURE_DISPATCH"
            visualState = visualState.copy(gestureDispatchAttempted = true)
            V2ClickDiagnostics.event(stage, null, ticket, SystemClock.elapsedRealtime() - armedAt, visual = visualState)
            val accepted = service.dispatchGesture(gesture, object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (live === ticket && ticketEpoch == epoch)
                        finish(ticket, gesture = if (connected() && coordinator.authorized(ticket) && sessions.isCurrent(session))
                            ClickGesture.COMPLETED else ClickGesture.CANCELLED)
                }
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (live === ticket && ticketEpoch == epoch) finish(ticket, gesture = ClickGesture.CANCELLED)
                }
            }, handler)
            if (accepted) {
                V2ClickDiagnostics.event("DISPATCHED", null, ticket, SystemClock.elapsedRealtime() - armedAt, visual = visualState)
                completion?.invoke(coordinator.result(ticket, gesture = ClickGesture.DISPATCHED))
            }
            else finish(ticket, failure = ClickFailure.DISPATCH_FAILED, gesture = ClickGesture.FAILED)
            if (accepted) {
                // Bounded callback lifetime only; never another dispatch.
                handler.postDelayed({ if (live === ticket && ticketEpoch == epoch)
                    finish(ticket, failure = ClickFailure.CANCELLED, gesture = ClickGesture.CANCELLED) }, CALLBACK_TIMEOUT_MS)
            }
        } catch (_: RuntimeException) { reject(ClickFailure.SAFETY_BLOCKED) }
    }

    /** Any intersecting higher window, including IME/foreign overlays, blocks the local tap. */
    private fun covered(targetWindowId: Int, point: LocalClickPoint): Boolean {
        val windows = service.windows
        try {
            val target = windows.singleOrNull { it.id == targetWindowId } ?: return true
            return windows.any { window -> window.id != targetWindowId && window.layer >= target.layer &&
                Rect().also(window::getBoundsInScreen).let { point.x >= it.left && point.x < it.right &&
                    point.y >= it.top && point.y < it.bottom } }
        } finally {
            if (Build.VERSION.SDK_INT < 33) { @Suppress("DEPRECATION") windows.forEach { it.recycle() } }
        }
    }
    private fun finish(ticket: ClickTicket, failure: ClickFailure? = null, gesture: ClickGesture? = null) {
        if (live !== ticket) return
        visualState = visualState.copy(gestureCallbackOutcome = gesture)
        V2ClickDiagnostics.event("TERMINAL", failure, ticket, SystemClock.elapsedRealtime() - armedAt, visual = visualState)
        val callback = completion
        live = null; completion = null; scheduled?.let(handler::removeCallbacks); scheduled = null
        sessions.stop(); owner.reset()
        callback?.invoke(coordinator.result(ticket, failure, gesture))
    }
    override fun cancel() {
        ++epoch
        live?.let { finish(it, failure = ClickFailure.CANCELLED, gesture = ClickGesture.CANCELLED) }
    }
    companion object {
        const val RETURN_DELAY_MS = V2ClickTiming.RETURN_DELAY_MS
        const val MAX_ARM_AGE_MS = V2ClickTiming.MAX_ARM_AGE_MS
        const val TAP_DURATION_MS = 80L
        const val CALLBACK_TIMEOUT_MS = 1_000L
    }
}
