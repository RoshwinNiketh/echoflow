package com.echoflow.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.TouchInteractionController
import android.annotation.TargetApi
import android.annotation.SuppressLint
import android.content.pm.ApplicationInfo
import android.view.Display
import android.view.MotionEvent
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
import com.echoflow.recording.TeachingLifecycle
import com.echoflow.recording.TeachingListener
import com.echoflow.recording.TeachingStopReason
import com.echoflow.recording.TouchPointResolver
import com.echoflow.recording.TouchPointResult

/** Sole platform connection owner. Observation/teaching only; no dispatch, persistence or networking. */
class EchoFlowAccessibilityService : AccessibilityService() {
    private val sessions = AccessibilityObservation.sessions
    private val targetWindows = VerifiedTargetWindowCache()
    private val observationChanged: () -> Unit = {
        val active = sessions.state() as? AccessibilitySessionState.Active
        targetWindows.bind(active?.sessionId, active?.targetPackage)
    }
    init { sessions.addSessionListener(observationChanged) }
    private val engine = AccessibilitySnapshotEngine(sessions)
    private val handler = Handler(Looper.getMainLooper())
    private val recorder by lazy { TeachingRecording.get(packageName) }
    private var probe: DelegatingTouchProbe? = null
    private var probeTeachingId: String? = null
    private val probeScheduler = CaptureScheduler { delay, task ->
        val runnable = Runnable { task() }
        handler.postDelayed(runnable, delay)
        ScheduledCapture { handler.removeCallbacks(runnable) }
    }
    private val teachingChanged = TeachingListener { event ->
        when (event) {
            is TeachingLifecycle.Started -> {
                if (probeTeachingId != event.teachingId) {
                    probe?.disarm(ProbeStopReason.TEACHING_STOPPED); probe = null; probeTeachingId = event.teachingId
                    if (event.experimentalProbe && applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
                        if (Build.VERSION.SDK_INT >= 33) armProbe(event)
                        else recorder.updateProbeDiagnostics(event.teachingId, ProbeDiagnostics(false,
                            ProbeCounter.entries.associateWith { if (it == ProbeCounter.CONTROLLER_ARM_ATTEMPTS || it == ProbeCounter.CONTROLLER_ARM_FAILED) 1L else 0L },
                            ProbeStopReason.API_UNSUPPORTED, null))
                    }
                }
            }
            is TeachingLifecycle.Stopped -> probe?.disarm(if (event.reason == TeachingStopReason.OBSERVATION_CHANGED)
                ProbeStopReason.OBSERVATION_CHANGED else ProbeStopReason.TEACHING_STOPPED)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        probe?.disarm(ProbeStopReason.SERVICE_DESTROYED); probe = null; probeTeachingId = null
        // Reconnection never restores an experiment or leaves a prior dynamic request active.
        try {
            val info = serviceInfo
            if (info.flags and AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE != 0) {
                info.flags = info.flags and AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE.inv()
                serviceInfo = info
                check(serviceInfo.flags and AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE == 0)
            }
        } catch (_: RuntimeException) { disableSelf(); return }
        recorder.addTeachingListener(teachingChanged)
    }

    // Private API island with one explicitly SDK-gated caller; avoid an annotation-only AndroidX dependency.
    @SuppressLint("UseRequiresApi")
    @TargetApi(33)
    private fun armProbe(teaching: TeachingLifecycle.Started) {
        val active = teaching.observation
        probe = DelegatingTouchProbe(Api33TouchPort(), probeScheduler, SystemClock::elapsedRealtime,
            object : ProbeEvidenceSink {
                override fun down(eventMs: Long, x: Float, y: Float): TouchPointResult {
                    // Called synchronously ONLY after requestDelegating. Root metadata proves context;
                    // hit testing uses the existing normalized snapshot, never a second tree walk.
                    var result: TouchPointResult = TouchPointResult.Unresolved
                    withTargetWindow(active.targetPackage) { decision, _ ->
                        val current = decision.context == TargetContext.CURRENT && sessions.isCurrent(active)
                        if (!current && sessions.isCurrent(active)) loseContext(active, decision, SnapshotTrigger.TOUCH_INTERACTION_START)
                        recorder.onTouchBoundary(active.sessionId, SnapshotTrigger.TOUCH_INTERACTION_START,
                            eventMs, current, System.currentTimeMillis())
                        if (current) recorder.probeSnapshot(active.sessionId)?.let { snapshot ->
                            result = TouchPointResolver.resolve(x, y, active.targetPackage, snapshot.nodes)
                        }
                    }
                    scheduleCorrelationTick()
                    return result
                }
                override fun clear() {
                    withTargetWindow(active.targetPackage) { decision, _ ->
                        val current = decision.context == TargetContext.CURRENT && sessions.isCurrent(active)
                        if (!current && sessions.isCurrent(active)) loseContext(active, decision, SnapshotTrigger.TOUCH_INTERACTION_END)
                        val delay = recorder.onTouchBoundary(active.sessionId, SnapshotTrigger.TOUCH_INTERACTION_END,
                            SystemClock.uptimeMillis(), current, System.currentTimeMillis())
                        if (current && delay != null) coalescer.onEvent(active, SnapshotTrigger.TOUCH_INTERACTION_END,
                            windowClass, minimumDelayMs = delay)
                    }
                    scheduleCorrelationTick()
                }
                override fun discard() { coalescer.cancelDiagnosticPending(); recorder.discardProbeEvidence() }
            }, { recorder.updateProbeDiagnostics(teaching.teachingId, it) }).also { it.arm() }
    }

    /** The only TouchInteractionController/MotionEvent owner; never instantiated below API 33. */
    @SuppressLint("UseRequiresApi") // Private, constructed only from the SDK-guarded armProbe method above.
    @TargetApi(33)
    private inner class Api33TouchPort : TouchControllerPort {
        override val apiLevel: Int get() = Build.VERSION.SDK_INT
        override val explorationFlag: Int get() = AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE
        private var controller: TouchInteractionController? = null
        private var callback: TouchInteractionController.Callback? = null
        override fun hasCapability() = serviceInfo.capabilities and AccessibilityServiceInfo.CAPABILITY_CAN_REQUEST_TOUCH_EXPLORATION != 0
        override fun readFlags() = serviceInfo.flags
        override fun writeFlags(flags: Int) { serviceInfo = serviceInfo.apply { this.flags = flags } }
        override fun register(callbacks: ProbeCallbacks) {
            val connection = getTouchInteractionController(Display.DEFAULT_DISPLAY)
            controller = connection
            val listener = object : TouchInteractionController.Callback {
                override fun onMotionEvent(event: MotionEvent) {
                    val action = event.actionMasked
                    if (action == MotionEvent.ACTION_DOWN) {
                        val eventMs = event.eventTime
                        val x = event.x
                        val y = event.y
                        // Coordinator's first operation for DOWN is the unconditional delegation request.
                        callbacks.motion(true, eventMs, x, y)
                    } else callbacks.motion(false, 0, 0f, 0f)
                }
                override fun onStateChanged(state: Int) {
                    callbacks.state(when (state) {
                        TouchInteractionController.STATE_TOUCH_INTERACTING -> ProbeControllerState.TOUCH_INTERACTING
                        TouchInteractionController.STATE_DELEGATING -> ProbeControllerState.DELEGATING
                        TouchInteractionController.STATE_CLEAR -> ProbeControllerState.CLEAR
                        TouchInteractionController.STATE_TOUCH_EXPLORING -> ProbeControllerState.TOUCH_EXPLORING
                        TouchInteractionController.STATE_DRAGGING -> ProbeControllerState.DRAGGING
                        else -> ProbeControllerState.UNKNOWN
                    })
                }
            }
            callback = listener
            connection.registerCallback(null, listener) // Service main thread; no retained/cross-thread MotionEvent.
        }
        override fun unregister() {
            try { callback?.let { controller?.unregisterCallback(it) } }
            finally { callback = null; controller = null }
        }
        override fun requestDelegating() { checkNotNull(controller).requestDelegating() }
        override fun emergencyDisable() { disableSelf() }
    }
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
                recorder.onCapture(result, diagnosticOnly = request.trigger == SnapshotTrigger.TOUCH_INTERACTION_END)
            }
        }
        scheduleCorrelationTick()
    })
    private val correlationTick = Runnable {
        val active = sessions.state() as? AccessibilitySessionState.Active
        if (active != null && recorder.acceptsEvents(active.sessionId) && recorder.pendingCorrelationDelay() != null) {
            withTargetWindow(active.targetPackage) { decision, _ ->
                if (decision.context == TargetContext.CURRENT) {
                    if (recorder.needsContextRecovery()) coalescer.onEvent(active, SnapshotTrigger.MANUAL_REQUEST, windowClass)
                    recorder.tick()
                }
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
        if (decision.context == TargetContext.DEPARTED) {
            // Do not recover a former background target underneath another app's later IME.
            targetWindows.clear()
            if (sessions.repository.read().latestResult?.status != CaptureStatus.PACKAGE_MISMATCH)
                recorder.contextDiagnostic(CorrelationCounter.CONFIRMED_TARGET_DEPARTURE)
        } else recorder.contextDiagnostic(CorrelationCounter.CONTEXT_UNCERTAIN)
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
            val observation = sessions.state() as? AccessibilitySessionState.Active
            targetWindows.bind(observation?.sessionId, observation?.targetPackage)
            if (observation?.targetPackage != target) return TargetWindowDecision(TargetContext.UNCERTAIN)
            val active = (if (Build.VERSION.SDK_INT >= 33) getRootInActiveWindow(0) else rootInActiveWindow)?.also(roots::add)
            fun identity(root: AccessibilityNodeInfo?): ActiveRootMetadata? {
                if (root == null) return null
                val pkg = root.packageName?.take(256)?.toString()
                return ActiveRootMetadata(root.windowId, when { pkg == target -> WindowPackage.TARGET
                    pkg != null -> WindowPackage.OTHER; else -> WindowPackage.UNKNOWN })
            }
            val activeIdentity = identity(active)
            // Active target ownership is authoritative, even if windows metadata is stale/unavailable.
            if (activeIdentity?.owner == WindowPackage.TARGET && activeIdentity.id >= 0) {
                targetWindows.remember(activeIdentity.id, target)
                roots.removeAll { it === active }; selected = AndroidSnapshotNode(active!!)
                recorder.contextDiagnostic(CorrelationCounter.ACTIVE_TARGET_ROOT_ACCEPTED)
                return TargetWindowPolicy.select(activeIdentity, emptyList())
            }
            windowHandles = windows
            if (windowHandles.size > 32) return TargetWindowDecision(TargetContext.UNCERTAIN)
            val metadata = windowHandles.map { window ->
                val kind = when (window.type) {
                    AccessibilityWindowInfo.TYPE_APPLICATION -> WindowKind.APPLICATION
                    AccessibilityWindowInfo.TYPE_INPUT_METHOD -> WindowKind.INPUT_METHOD
                    AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY -> WindowKind.ACCESSIBILITY_OVERLAY
                    else -> WindowKind.OTHER
                }
                WindowMetadata(window.id, kind, window.isActive, window.isFocused)
            }
            val recoveryId = TargetWindowPolicy.recoveryWindowId(activeIdentity, metadata, targetWindows.windowId)
            // Only the cached, previously verified application root may be opened. Never scan other roots.
            val recoveryWindow = recoveryId?.let { id -> windowHandles.singleOrNull { it.id == id } }
            val recovered = recoveryWindow?.let { if (Build.VERSION.SDK_INT >= 33) it.getRoot(0) else it.root }?.also(roots::add)
            val decision = TargetWindowPolicy.select(activeIdentity, metadata, targetWindows.windowId, identity(recovered))
            if (decision.recovered && recovered != null) {
                roots.removeAll { it === recovered }; selected = AndroidSnapshotNode(recovered)
                recorder.contextDiagnostic(CorrelationCounter.CACHED_TARGET_WINDOW_RECOVERED)
            }
            return decision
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

    private fun stopProbeService() {
        probe?.disarm(ProbeStopReason.SERVICE_DESTROYED); probe = null; probeTeachingId = null
        recorder.removeTeachingListener(teachingChanged)
    }
    override fun onInterrupt() { probe?.disarm(ProbeStopReason.SERVICE_DESTROYED); sessions.stop(); handler.removeCallbacks(correlationTick) }
    override fun onUnbind(intent: Intent?): Boolean { stopProbeService(); sessions.stop(); handler.removeCallbacks(correlationTick); return super.onUnbind(intent) }
    override fun onDestroy() { stopProbeService(); sessions.stop(); handler.removeCallbacks(correlationTick); sessions.removeSessionListener(observationChanged); targetWindows.clear(); coalescer.close(); super.onDestroy() }
}
