package com.echoflow.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.MagnificationConfig
import android.annotation.SuppressLint
import android.content.pm.ApplicationInfo
import android.graphics.Path
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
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

/** Sole platform owner. Dispatch exists only in the explicit debug one-shot physical-tap proxy. */
class EchoFlowAccessibilityService : AccessibilityService() {
    private var tapProxy: OverlayTapProxy? = null
    private val sessions = AccessibilityObservation.sessions
    private val targetWindows = VerifiedTargetWindowCache()
    private val observationChanged: () -> Unit = {
        val active = sessions.state() as? AccessibilitySessionState.Active
        targetWindows.bind(active?.sessionId, active?.targetPackage)
        tapProxy?.stop(ProxyStatus.CONTEXT_LOST)
    }
    init { sessions.addSessionListener(observationChanged) }
    private val engine = AccessibilitySnapshotEngine(sessions)
    private val handler = Handler(Looper.getMainLooper())
    private val recorder by lazy { TeachingRecording.get(packageName) }
    private val proxyCommand: (Boolean) -> Unit = { arm -> if (arm) tapProxy?.arm() else tapProxy?.stop() }
    override fun onServiceConnected() {
        super.onServiceConnected()
        tapProxy?.stop()
        tapProxy = OverlayTapProxy(ProxyPlatform(), CaptureScheduler { delay, task ->
            val callback = Runnable { task() }; handler.postDelayed(callback, delay)
            ScheduledCapture { handler.removeCallbacks(callback) }
        }, SystemClock::elapsedRealtime, ViewConfiguration.get(this).scaledTouchSlop.toFloat(), OverlayProxyControl::publish)
        OverlayProxyControl.attach(proxyCommand)
    }

    private inner class ProxyPlatform : OverlayProxyPort {
        private val manager get() = getSystemService(WINDOW_SERVICE) as WindowManager
        private var overlay: View? = null
        private var layout: WindowManager.LayoutParams? = null
        private var displayBounds: NodeBounds? = null
        private var rotation: Int? = null
        override fun supported() = Build.VERSION.SDK_INT >= 30 &&
            applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0 &&
            serviceInfo.capabilities and AccessibilityServiceInfo.CAPABILITY_CAN_PERFORM_GESTURES != 0
        override fun observation() = (sessions.state() as? AccessibilitySessionState.Active)?.takeIf { it.targetPackage != packageName }
        override fun reserveRecorder() = recorder.reserveDiagnosticProxy()
        override fun releaseRecorder() = recorder.releaseDiagnosticProxy()
        override fun evidence(session: AccessibilitySessionState.Active): ProxyTargetEvidence {
            if (!sessions.isCurrent(session)) return ProxyTargetEvidence(TargetContext.UNCERTAIN, null,
                TargetContextDiagnostic.from(TargetWindowDecision(TargetContext.UNCERTAIN,
                    reason = TargetContextReason.UNCERTAIN_SESSION_MISMATCH), SnapshotTrigger.MANUAL_REQUEST))
            var decision = TargetWindowDecision(TargetContext.UNCERTAIN,
                reason = TargetContextReason.UNCERTAIN_SESSION_MISMATCH)
            var snapshot: AccessibilitySnapshot? = null
            withTargetWindow(session.targetPackage) { evaluated, _ ->
                decision = evaluated
                if (decision.context == TargetContext.CURRENT) {
                    val result = sessions.repository.read().latestResult
                    if (result?.status == CaptureStatus.SUCCESS) snapshot = result.snapshot?.takeIf {
                        !it.incomplete && it.sessionId == session.sessionId && it.targetPackage == session.targetPackage &&
                            it.foregroundPackage == session.targetPackage
                    }
                }
            }
            return ProxyTargetEvidence(decision.context, snapshot, TargetContextDiagnostic.from(decision, SnapshotTrigger.MANUAL_REQUEST))
        }
        @SuppressLint("ClickableViewAccessibility") // Input proxy hidden from accessibility; semantic view clicks are intentionally forbidden.
        override fun addOverlay() {
            check(supported() && overlay == null)
            if (Build.VERSION.SDK_INT < 30) error("Unsupported")
            val bounds = manager.currentWindowMetrics.bounds
            check(bounds.left == 0 && bounds.top == 0)
            displayBounds = NodeBounds(bounds.left, bounds.top, bounds.right, bounds.bottom)
            val view = View(this@EchoFlowAccessibilityService).apply {
                setBackgroundColor(ProxyOverlayStyle.background); isFocusable = false; isFocusableInTouchMode = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                isSaveEnabled = false
                setOnTouchListener { _, event ->
                    // Always consume the physical sequence. Never pass MotionEvent into the coordinator.
                    try {
                    val action = if (display?.displayId != Display.DEFAULT_DISPLAY) ProxyTouch.CANCEL else when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> ProxyTouch.DOWN
                        MotionEvent.ACTION_MOVE -> ProxyTouch.MOVE
                        MotionEvent.ACTION_UP -> ProxyTouch.UP
                        MotionEvent.ACTION_CANCEL -> ProxyTouch.CANCEL
                        MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> ProxyTouch.MULTI
                        else -> ProxyTouch.OTHER
                    }
                    tapProxy?.touch(action, event.rawX, event.rawY, event.eventTime, event.getPointerId(0), event.pointerCount)
                    } catch (_: RuntimeException) { tapProxy?.stop(ProxyStatus.ERROR) }
                    true
                }
            }
            val params = WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                ProxyOverlayStyle.type, ProxyOverlayStyle.flags, ProxyOverlayStyle.format).apply {
                gravity = Gravity.TOP or Gravity.START
                softInputMode = ProxyOverlayStyle.softInputMode
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER
            }
            overlay = view; layout = params // Keep partial add state for failure cleanup.
            manager.addView(view, params)
            @Suppress("DEPRECATION")
            val displayRotation = manager.defaultDisplay.rotation
            rotation = displayRotation
        }
        override fun safePoint(x: Float, y: Float): Boolean {
            if (Build.VERSION.SDK_INT < 30) return false
            val view = overlay ?: return false
            val bounds = displayBounds ?: return false
            val insets = view.rootWindowInsets ?: return false
            if (!view.isAttachedToWindow || view.display?.displayId != Display.DEFAULT_DISPLAY || view.display?.rotation != rotation ||
                !unmagnified() || insets.isVisible(WindowInsets.Type.ime())) return false
            val current = manager.currentWindowMetrics.bounds
            if (NodeBounds(current.left, current.top, current.right, current.bottom) != bounds) return false
            val excluded = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.systemGestures() or WindowInsets.Type.displayCutout())
            val margin = (24 * resources.displayMetrics.density).toInt()
            return x >= maxOf(excluded.left, margin) && x < bounds.right - maxOf(excluded.right, margin) &&
                y >= maxOf(excluded.top, margin) && y < bounds.bottom - maxOf(excluded.bottom, margin)
        }
        override fun overlayAbsent() = overlay == null
        override fun removeOverlay(): Boolean {
            val view = overlay ?: return true
            if (view.isAttachedToWindow || view.parent != null) manager.removeViewImmediate(view)
            if (view.isAttachedToWindow || view.parent != null) return false
            view.setOnTouchListener(null); overlay = null; layout = null
            return true
        }
        override fun emergencyCleanup() {
            val view = overlay ?: return
            try {
                layout?.let { it.flags = it.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE; manager.updateViewLayout(view, it) }
            } catch (_: RuntimeException) { /* continue to removal and service disable */ }
            try { if (removeOverlay()) return } catch (_: RuntimeException) { /* fixed failure diagnostics only */ }
            disableSelf() // Last resort: revoke this service's window ownership, never inject through a stuck overlay.
        }
        override fun prepareTap(x: Float, y: Float): ProxyGesture {
            check(overlay == null && supported())
            if (Build.VERSION.SDK_INT < 30) error("Unsupported")
            val bounds = manager.currentWindowMetrics.bounds
            @Suppress("DEPRECATION")
            val currentRotation = manager.defaultDisplay.rotation
            check(currentRotation == rotation &&
                NodeBounds(bounds.left, bounds.top, bounds.right, bounds.bottom) == displayBounds && unmagnified())
            val path = Path().apply { moveTo(x, y) }
            val gesture = GestureDescription.Builder().setDisplayId(Display.DEFAULT_DISPLAY)
                .addStroke(GestureDescription.StrokeDescription(path, 0, 60)).build()
            return ProxyGesture { done ->
                dispatchGesture(gesture, object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) { done(true) }
                    override fun onCancelled(gestureDescription: GestureDescription?) { done(false) }
                }, handler)
            }
        }
        override fun requestCapture(session: AccessibilitySessionState.Active) {
            coalescer.onEvent(session, SnapshotTrigger.MANUAL_REQUEST, windowClass)
        }
        private fun unmagnified(): Boolean {
            if (Build.VERSION.SDK_INT >= 33) {
                val config = magnificationController.magnificationConfig ?: return false
                return config.scale == 1f && config.mode == MagnificationConfig.MAGNIFICATION_MODE_FULLSCREEN
            }
            @Suppress("DEPRECATION")
            return magnificationController.scale == 1f
        }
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
                tapProxy?.recordContext(TargetContextDiagnostic.from(decision, request.trigger))
                if (decision.recovered) recorder.contextDiagnostic(CorrelationCounter.TARGET_WINDOW_RECOVERED)
                val result = engine.capture(request.session.targetPackage, request.trigger, request.windowClassName,
                    request.session, request.revision) { root }
                recorder.onCapture(result)
                tapProxy?.refresh()
            }
        }
        scheduleCorrelationTick()
    })
    private val correlationTick = Runnable {
        val active = sessions.state() as? AccessibilitySessionState.Active
        if (active != null && recorder.acceptsEvents(active.sessionId) && recorder.pendingCorrelationDelay() != null) {
            withTargetWindow(active.targetPackage) { decision, _ ->
                if (decision.context == TargetContext.CURRENT) {
                    tapProxy?.recordContext(TargetContextDiagnostic.from(decision, SnapshotTrigger.MANUAL_REQUEST))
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
            if (decision.context == TargetContext.CURRENT) tapProxy?.recordContext(TargetContextDiagnostic.from(decision, trigger))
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
        tapProxy?.contextChanged(decision.context, TargetContextDiagnostic.from(decision, trigger))
    }

    /** All roots/windows stay in this synchronous scope. Foreign roots get package/ID reads only. */
    private fun withTargetWindow(target: String, consume: (TargetWindowDecision, SnapshotNode?) -> Unit) {
        val roots = ArrayList<AccessibilityNodeInfo>(3)
        var windowHandles: List<AccessibilityWindowInfo> = emptyList()
        var selected: AndroidSnapshotNode? = null
        fun inspect(): TargetWindowDecision {
            val observation = sessions.state() as? AccessibilitySessionState.Active
            targetWindows.bind(observation?.sessionId, observation?.targetPackage)
            if (observation?.targetPackage != target) return TargetWindowDecision(TargetContext.UNCERTAIN,
                reason = TargetContextReason.UNCERTAIN_SESSION_MISMATCH)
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
            if (windowHandles.size > 32) return TargetWindowPolicy.tooManyWindows(activeIdentity?.owner ?: WindowPackage.UNKNOWN)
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
                TargetWindowPolicy.platformException()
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

    override fun onInterrupt() { tapProxy?.stop(); sessions.stop(); handler.removeCallbacks(correlationTick) }
    override fun onUnbind(intent: Intent?): Boolean { tapProxy?.stop(); OverlayProxyControl.detach(proxyCommand); sessions.stop(); handler.removeCallbacks(correlationTick); return super.onUnbind(intent) }
    override fun onDestroy() { tapProxy?.stop(); OverlayProxyControl.detach(proxyCommand); sessions.stop(); handler.removeCallbacks(correlationTick); sessions.removeSessionListener(observationChanged); targetWindows.clear(); coalescer.close(); super.onDestroy() }
}
