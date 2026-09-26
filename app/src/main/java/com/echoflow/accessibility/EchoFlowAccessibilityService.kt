package com.echoflow.accessibility

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.content.Intent
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.echoflow.recording.CorrelationCounter
import com.echoflow.recording.TeachingSourcePolicy
import com.echoflow.recording.RecordingSource
import com.echoflow.recording.SourceInspection
import com.echoflow.recording.RecordingEvent
import com.echoflow.recording.TeachingRecording

/** Sole platform connection owner. Observation/teaching only; no dispatch, persistence or networking. */
class EchoFlowAccessibilityService : AccessibilityService() {
    private val sessions = AccessibilityObservation.sessions
    private val engine = AccessibilitySnapshotEngine(sessions)
    private val handler = Handler(Looper.getMainLooper())
    private val recorder by lazy { TeachingRecording.get(packageName) }
    private val coalescer = CaptureCoalescer(sessions, CaptureScheduler { delayMs, task ->
        val callback = Runnable { task() }
        handler.postDelayed(callback, delayMs)
        ScheduledCapture { handler.removeCallbacks(callback) }
    }, SystemClock::elapsedRealtime, { request ->
        withTargetWindow(request.session.targetPackage) { decision, root ->
            if (decision.context != TargetContext.CURRENT) {
                loseContext(request.session, decision, request.trigger)
            } else {
                if (decision.recovered) recorder.contextDiagnostic(CorrelationCounter.TARGET_WINDOW_RECOVERED)
                val result = engine.capture(request.session.targetPackage, request.trigger, request.windowClassName,
                    request.session, request.revision) { root }
                recorder.onCapture(result)
            }
        }
        scheduleCorrelationTick()
    })
    private val correlationTick = Runnable {
        val active = sessions.state() as? AccessibilitySessionState.Active
        if (active != null && recorder.acceptsEvents(active.sessionId) && recorder.pendingCorrelationDelay() != null) {
            withTargetWindow(active.targetPackage) { decision, _ ->
                if (decision.context == TargetContext.CURRENT) recorder.tick()
                else loseContext(active, decision, SnapshotTrigger.MANUAL_REQUEST)
            }
        }
        scheduleCorrelationTick()
    }
    private fun scheduleCorrelationTick() {
        handler.removeCallbacks(correlationTick)
        recorder.pendingCorrelationDelay()?.let { handler.postDelayed(correlationTick, it) }
    }
    private var windowSessionId: String? = null
    private var windowClass: String? = null

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val active = sessions.state() as? AccessibilitySessionState.Active ?: return
        if (event == null) return
        val observedPackage = event.packageName?.take(256)?.toString()
        val trigger = when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> SnapshotTrigger.WINDOW_STATE_CHANGED
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> SnapshotTrigger.WINDOW_CONTENT_CHANGED
            AccessibilityEvent.TYPE_VIEW_CLICKED -> SnapshotTrigger.VIEW_CLICKED
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> SnapshotTrigger.VIEW_TEXT_CHANGED
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> SnapshotTrigger.VIEW_SCROLLED
            AccessibilityEvent.TYPE_VIEW_FOCUSED -> SnapshotTrigger.VIEW_FOCUSED
            AccessibilityEvent.TYPE_VIEW_SELECTED -> SnapshotTrigger.VIEW_SELECTED
            else -> SnapshotTrigger.UNKNOWN
        }
        // Confirm context before any event can authorize teaching evidence from the repository.
        var context = TargetContext.UNCERTAIN
        withTargetWindow(active.targetPackage) { decision, _ ->
            context = decision.context
            if (context != TargetContext.CURRENT) loseContext(active, decision, trigger)
            else {
                if (observedPackage != active.targetPackage) recorder.contextDiagnostic(CorrelationCounter.BENIGN_FOREIGN_RETAINED)
                if (decision.recovered) recorder.contextDiagnostic(CorrelationCounter.TARGET_WINDOW_RECOVERED)
            }
        }
        if (recorder.acceptsEvents(active.sessionId)) {
            val actionEvent = trigger == SnapshotTrigger.VIEW_CLICKED ||
                trigger == SnapshotTrigger.VIEW_TEXT_CHANGED || trigger == SnapshotTrigger.VIEW_SCROLLED ||
                trigger == SnapshotTrigger.VIEW_FOCUSED || trigger == SnapshotTrigger.VIEW_SELECTED
            val sensitive = actionEvent && observedPackage == active.targetPackage && event.isPassword
            var inspection = SourceInspection(skipped = true)
            var source: RecordingSource? = null
            // Target focus/selection sources are structural evidence only. Foreign sources are never inspected.
            if (context == TargetContext.CURRENT && TeachingSourcePolicy.shouldInspect(active.targetPackage, observedPackage, trigger, sensitive)) {
                inspection = SourceInspection()
                try {
                    val platformNode = event.source
                    inspection = SourceInspection(present = platformNode != null)
                    if (platformNode != null) {
                        val handle = AndroidSnapshotNode(platformNode)
                        try {
                            val matched = handle.packageName == active.targetPackage
                            inspection = inspection.copy(packageMatched = matched)
                            if (matched) source = handle.recordingSource(active.targetPackage, engine.limits.maxTextLength)
                        } finally { handle.close() }
                    }
                } catch (_: RuntimeException) { inspection = inspection.copy(readFailed = true) }
            }
            // All received types reach counters, including foreign and omitted action events.
            recorder.onEvent(RecordingEvent(active.sessionId, observedPackage.orEmpty(), trigger,
                System.currentTimeMillis(), event.eventTime, source, sensitive, inspection))
            scheduleCorrelationTick()
        }
        if (observedPackage != active.targetPackage || context != TargetContext.CURRENT) return
        if (trigger == SnapshotTrigger.UNKNOWN || active.targetPackage == packageName) return
        if (windowSessionId != active.sessionId) { windowSessionId = active.sessionId; windowClass = null }
        if (trigger == SnapshotTrigger.WINDOW_STATE_CHANGED) windowClass = event.className?.take(engine.limits.maxTextLength)?.toString()
        coalescer.onEvent(active, trigger, windowClass)
    }

    private fun loseContext(active: AccessibilitySessionState.Active, decision: TargetWindowDecision, trigger: SnapshotTrigger) {
        coalescer.cancelPending(); windowClass = null
        recorder.contextDiagnostic(if (decision.context == TargetContext.DEPARTED)
            CorrelationCounter.CONFIRMED_TARGET_DEPARTURE else CorrelationCounter.CONTEXT_UNCERTAIN)
        val result = if (decision.context == TargetContext.DEPARTED)
            sessions.packageMismatch(active, null, trigger, System.currentTimeMillis())
        else CaptureResult(CaptureStatus.WINDOW_UNAVAILABLE).also { sessions.publish(active, it) }
        recorder.onCapture(result)
    }

    /** All roots/windows stay in this synchronous scope. Foreign roots get package/ID reads only. */
    private fun withTargetWindow(target: String, consume: (TargetWindowDecision, SnapshotNode?) -> Unit) {
        val roots = ArrayList<AccessibilityNodeInfo>(3)
        var windowHandles: List<AccessibilityWindowInfo> = emptyList()
        var selected: AndroidSnapshotNode? = null
        fun inspect(): TargetWindowDecision {
            val active = (if (Build.VERSION.SDK_INT >= 33) getRootInActiveWindow(0) else rootInActiveWindow)?.also(roots::add)
            val activeId = active?.windowId
            val activePackage = active?.packageName?.take(256)?.toString()
            windowHandles = windows
            if (windowHandles.size > 32) return TargetWindowDecision(TargetContext.UNCERTAIN)
            var targetRoot: AccessibilityNodeInfo? = if (activePackage == target) active else null
            val metadata = windowHandles.map { window ->
                val kind = when (window.type) {
                    AccessibilityWindowInfo.TYPE_APPLICATION -> WindowKind.APPLICATION
                    AccessibilityWindowInfo.TYPE_INPUT_METHOD -> WindowKind.INPUT_METHOD
                    AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY -> WindowKind.ACCESSIBILITY_OVERLAY
                    else -> WindowKind.OTHER
                }
                var owner = WindowPackage.UNKNOWN
                if (kind == WindowKind.APPLICATION && (window.isActive || window.isFocused)) {
                    // WindowInfo has no package field. Probe only the root identity, never its UI contents.
                    val root = if (window.id == activeId) active else (if (Build.VERSION.SDK_INT >= 33) window.getRoot(0) else window.root)?.also(roots::add)
                    val pkg = root?.packageName?.take(256)?.toString()
                    owner = when { pkg == target -> WindowPackage.TARGET; pkg != null -> WindowPackage.OTHER; else -> WindowPackage.UNKNOWN }
                    if (owner == WindowPackage.TARGET) targetRoot = root
                }
                WindowMetadata(window.id, kind, window.isActive, window.isFocused, owner)
            }
            val decision = TargetWindowPolicy.select(activeId?.takeIf { activePackage == target }, metadata)
            val root = targetRoot?.takeIf { decision.context == TargetContext.CURRENT && it.windowId == decision.windowId }
            if (root != null) {
                roots.removeAll { it === root }
                selected = AndroidSnapshotNode(root)
            }
            return if (decision.context == TargetContext.CURRENT && selected == null)
                TargetWindowDecision(TargetContext.UNCERTAIN) else decision
        }
        try {
            val decision = try { inspect() } catch (_: RuntimeException) {
                // Never retain platform exception messages, which may contain application data.
                TargetWindowDecision(TargetContext.UNCERTAIN)
            }
            consume(decision, if (decision.context == TargetContext.CURRENT) selected else null)
        } finally {
            try { selected?.close() } catch (_: RuntimeException) { /* best-effort release */ }
            roots.forEach { try { releaseNode(it) } catch (_: RuntimeException) { /* release remaining handles */ } }
            windowHandles.forEach { try { releaseWindow(it) } catch (_: RuntimeException) { /* release remaining handles */ } }
        }
    }
    @Suppress("DEPRECATION")
    private fun releaseNode(node: AccessibilityNodeInfo) { if (Build.VERSION.SDK_INT < 33) node.recycle() }
    @Suppress("DEPRECATION")
    private fun releaseWindow(window: AccessibilityWindowInfo) { if (Build.VERSION.SDK_INT < 33) window.recycle() }

    override fun onInterrupt() { sessions.stop(); handler.removeCallbacks(correlationTick) }
    override fun onUnbind(intent: Intent?): Boolean { sessions.stop(); handler.removeCallbacks(correlationTick); return super.onUnbind(intent) }
    override fun onDestroy() { sessions.stop(); handler.removeCallbacks(correlationTick); coalescer.close(); super.onDestroy() }
}
