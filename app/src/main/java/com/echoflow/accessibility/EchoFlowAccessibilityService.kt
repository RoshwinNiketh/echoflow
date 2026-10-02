package com.echoflow.accessibility

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import com.echoflow.EchoFlowRuntime
import com.echoflow.v2.perception.ServiceVisualPerception

/** Sole owner of every platform root, overlay, gesture and accessibility action. */
class EchoFlowAccessibilityService : AccessibilityService() {
    private val sessions = AccessibilityObservation.sessions
    private val engine = AccessibilitySnapshotEngine(sessions)
    private val handler = Handler(Looper.getMainLooper())
    private val runtime by lazy { EchoFlowRuntime.get(this) }
    private val owner by lazy { TargetWindowOwner(this, runtime.diagnostics) }
    private val overlay by lazy { TeachingOverlay(this, handler, runtime.teaching, sessions, ::capture, owner, runtime.diagnostics, handoff::remove) }
    private val handoff by lazy { HandoffBanner(this, handler) { runtime.teaching.active } }
    private val executor by lazy { ServiceActionExecutor(this, sessions, owner, ::capture) { token ->
        (runtime.replay.active && runtime.replay.token == token) || (runtime.semantic.active && runtime.semantic.token == token)
    } }
    private var generation = 0L
    private var connected = false
    private var visualPerception: ServiceVisualPerception? = null
    private val coalescer = CaptureCoalescer(sessions, CaptureScheduler { delay, task ->
        val r = Runnable { task() }; handler.postDelayed(r, delay)
        ScheduledCapture { handler.removeCallbacks(r) }
    }, SystemClock::elapsedRealtime, { request ->
        val timestamp = System.currentTimeMillis()
        var rootAvailable = false
        val result = engine.capture(request.session.targetPackage, request.trigger, null, request.session, request.revision) {
            owner.root(request.session)?.also { rootAvailable = true }?.let(::AndroidSnapshotNode)
        }
        runtime.diagnostics.capture = CaptureDiagnostic.from(result, request.session.targetPackage, timestamp, rootAvailable)
        runtime.teaching.snapshot(result.snapshot?.takeUnless { it.incomplete }, owner.imeVisible, owner.foregroundChanged); overlay.arm()
    })
    override fun onServiceConnected() {
        connected = true
        visualPerception?.close()
        visualPerception = ServiceVisualPerception(this, { connected }, {
            runtime.replay.active || runtime.semantic.active || runtime.teaching.active ||
                sessions.state() is AccessibilitySessionState.Active
        }).also { runtime.visualPerception.port = it }
        runtime.actionPort = executor; runtime.teachingPort = overlay; runtime.wake = ::wake
        runtime.handoffPort = handoff
        sessions.addSessionListener(changed)
    }
    private val changed: () -> Unit = {
        handler.post {
            owner.reset(); overlay.removeOverlay()
            if (sessions.state() is AccessibilitySessionState.Active) handoff.remove()
            if (runtime.teaching.session != null && runtime.teaching.active && !sessions.isCurrent(runtime.teaching.session!!)) runtime.teaching.stop()
            if (sessions.state() is AccessibilitySessionState.Idle) { runtime.replay.cancel(); runtime.semantic.cancel() }
        }
    }
    private fun capture(): AccessibilitySnapshot? {
        val timestamp = System.currentTimeMillis()
        val active = sessions.state() as? AccessibilitySessionState.Active ?: run {
            runtime.diagnostics.capture = CaptureDiagnostic.from(CaptureResult(CaptureStatus.SESSION_INACTIVE), null, timestamp, false)
            return null
        }
        var rootAvailable = false
        val result = engine.capture(active.targetPackage, SnapshotTrigger.MANUAL_REQUEST, expectedSession = active) {
            owner.root(active)?.also { rootAvailable = true }?.let(::AndroidSnapshotNode)
        }
        runtime.diagnostics.capture = CaptureDiagnostic.from(result, active.targetPackage, timestamp, rootAvailable)
        return result.snapshot?.takeUnless { it.incomplete }
    }
    private fun wake() {
        generation++
        val ticket = generation
        fun schedule() {
            handler.postDelayed({
                if (!connected || ticket != generation) return@postDelayed
                if (!runtime.replay.active && !runtime.semantic.active && !runtime.teaching.active) { overlay.removeOverlay(); return@postDelayed }
                val snapshot = capture()
                runtime.teaching.snapshot(snapshot, owner.imeVisible, owner.foregroundChanged); overlay.arm(); runtime.replay.tick(snapshot); runtime.semantic.tick(snapshot)
                if (runtime.replay.active || runtime.semantic.active || runtime.teaching.active) schedule() else overlay.removeOverlay()
            }, 150)
        }
        schedule()
    }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (connected && event?.eventType in setOf(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
                AccessibilityEvent.TYPE_WINDOWS_CHANGED))
            visualPerception?.onWindowChanged()
        // Newly subscribed window-list events wake V2 only; preserve V1 event routing.
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) return
        val active = sessions.state() as? AccessibilitySessionState.Active ?: return
        if (event == null || !connected) return
        val observed = event.packageName?.take(256)?.toString()
        val trigger = when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> SnapshotTrigger.WINDOW_STATE_CHANGED
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> SnapshotTrigger.WINDOW_CONTENT_CHANGED
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> SnapshotTrigger.VIEW_TEXT_CHANGED
            AccessibilityEvent.TYPE_VIEW_CLICKED -> SnapshotTrigger.VIEW_CLICKED
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> SnapshotTrigger.VIEW_SCROLLED
            AccessibilityEvent.TYPE_VIEW_FOCUSED -> SnapshotTrigger.VIEW_FOCUSED
            else -> SnapshotTrigger.UNKNOWN
        }
        if (observed != active.targetPackage) {
            coalescer.cancelPending()
            val snapshot = capture()
            if (snapshot == null) sessions.packageMismatch(active, observed, trigger, System.currentTimeMillis())
            runtime.teaching.snapshot(snapshot, owner.imeVisible, owner.foregroundChanged); overlay.arm(); return
        }
        if (trigger != SnapshotTrigger.UNKNOWN) coalescer.onEvent(active, trigger, null)
    }
    private fun disconnect() {
        runtime.visualPerception.clearPreview()
        runtime.visualPerception.port = null
        visualPerception?.close(); visualPerception = null
        connected = false; generation++; runtime.replay.cancel(); runtime.semantic.cancel(); runtime.teaching.stop(); overlay.removeOverlay()
        handoff.remove(); runtime.handoffPort = null
        runtime.actionPort = null; runtime.teachingPort = null; runtime.wake = null
        sessions.removeSessionListener(changed); sessions.stop(); owner.reset(); coalescer.close(); handler.removeCallbacksAndMessages(null)
    }
    override fun onInterrupt() { disconnect() }
    override fun onUnbind(intent: Intent?): Boolean { disconnect(); return super.onUnbind(intent) }
    override fun onDestroy() { disconnect(); super.onDestroy() }
}
