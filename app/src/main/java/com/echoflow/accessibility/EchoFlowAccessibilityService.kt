package com.echoflow.accessibility

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.content.Intent
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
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
        val result = engine.capture(request.session.targetPackage, request.trigger, request.windowClassName,
            request.session, request.revision) { rootInActiveWindow?.let(::AndroidSnapshotNode) }
        recorder.onCapture(result)
    })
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
            else -> SnapshotTrigger.UNKNOWN
        }
        if (observedPackage != active.targetPackage) {
            coalescer.cancelPending()
            windowClass = null
            val result = sessions.packageMismatch(active, observedPackage, trigger, System.currentTimeMillis())
            recorder.onCapture(result)
            return
        }
        if (trigger == SnapshotTrigger.UNKNOWN || active.targetPackage == packageName) return
        if (windowSessionId != active.sessionId) { windowSessionId = active.sessionId; windowClass = null }
        if (trigger == SnapshotTrigger.WINDOW_STATE_CHANGED) windowClass = event.className?.take(engine.limits.maxTextLength)?.toString()
        if (recorder.acceptsEvents(active.sessionId) && (trigger == SnapshotTrigger.VIEW_CLICKED ||
                trigger == SnapshotTrigger.VIEW_TEXT_CHANGED || trigger == SnapshotTrigger.VIEW_SCROLLED)) {
            // Copy only source structure synchronously. Never read event.text or source text.
            val sensitive = event.isPassword
            val source = if (sensitive) null else try {
                event.source?.let { platformNode ->
                    val handle = AndroidSnapshotNode(platformNode)
                    try { handle.recordingSource(active.targetPackage, engine.limits.maxTextLength) }
                    finally { handle.close() }
                }
            } catch (_: RuntimeException) { null }
            recorder.onEvent(RecordingEvent(active.sessionId, active.targetPackage, trigger,
                System.currentTimeMillis(), event.eventTime, source, sensitive))
        }
        coalescer.onEvent(active, trigger, windowClass)
    }

    override fun onInterrupt() { sessions.stop() }
    override fun onUnbind(intent: Intent?): Boolean { sessions.stop(); return super.onUnbind(intent) }
    override fun onDestroy() { sessions.stop(); coalescer.close(); super.onDestroy() }
}
