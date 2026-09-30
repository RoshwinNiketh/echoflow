package com.echoflow.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Color
import android.os.Handler
import android.view.*
import android.widget.FrameLayout
import android.widget.TextView
import android.view.accessibility.AccessibilityNodeInfo
import com.echoflow.recording.*
import com.echoflow.safety.*

/** Created and destroyed by the service. MotionEvent is copied synchronously, never retained. */
internal class TeachingOverlay(private val service: AccessibilityService, private val handler: Handler,
    private val coordinator: TeachingCoordinator, private val sessions: AccessibilitySessionController,
    private val capture: () -> AccessibilitySnapshot?, private val owner: TargetWindowOwner,
    private val diagnostics: ObservationDiagnostics,
    private val removeOtherWindows: () -> Boolean) : TeachingRelayPort {
    private val manager = service.getSystemService(AccessibilityService.WINDOW_SERVICE) as WindowManager
    private var overlay: View? = null
    private var guarding = false
    private var injectionInFlight = false
    private var relayGeneration = 0L
    private val settle = TeachingRelayDelay(CaptureScheduler { delay, task ->
        val runnable = Runnable { task() }; handler.postDelayed(runnable, delay)
        ScheduledCapture { handler.removeCallbacks(runnable) }
    })
    private val afterPoller = TeachingAfterPoller(CaptureScheduler { delay, task ->
        val runnable = Runnable { task() }; handler.postDelayed(runnable,delay)
        ScheduledCapture { handler.removeCallbacks(runnable) }
    }, {
        val token = coordinator.token
        val s = coordinator.session
        if (token == null || s == null) null else coordinator.pendingSnapshotGeneration(token)?.let {
            TeachingPollRequest(token,it,s)
        }
    }, coordinator::pendingSnapshotRemainingMs, { request ->
        if (!sessions.isCurrent(request.session)) coordinator.stop()
        else coordinator.pendingSnapshot(request.token,request.generation,request.session,capture(),owner.imeVisible,owner.foregroundChanged)
    }, ::arm)
    private val points = mutableListOf<TouchPoint>()
    private var downAt = 0L
    private var invalid = false
    private var beforeTouch: AccessibilitySnapshot? = null
    private fun report(reason: OverlayArmReason, scale: Float?, exceptionClass: String? = null) {
        // A diagnostic-only read after an earlier gate must not interrupt its existing return/removal path.
        val observedScale = scale ?: runCatching { service.magnificationController.scale }.getOrNull()
        diagnostics.overlay = OverlayDiagnostic(coordinator.state, reason, owner.imeVisible, observedScale, overlay != null, exceptionClass)
    }
    fun arm() {
        if (coordinator.active && coordinator.state == TeachingState.WAITING_DIRECT_RETRY) {
            val s = coordinator.session
            if (s == null || !sessions.isCurrent(s)) { coordinator.stop(); return }
            if (!directRetryWithoutWindows()) coordinator.stop()
            return
        }
        val guardMode = teachingGuardMode(coordinator.active, coordinator.state, injectionInFlight)
        if (guardMode != TeachingGuardMode.NONE) {
            val s = coordinator.session
            if (s == null || !sessions.isCurrent(s)) { coordinator.stop(); return }
            if (guardMode == TeachingGuardMode.INJECTION_GAP) { report(OverlayArmReason.INJECTION_GAP, null); return }
            if (!processingGuard()) coordinator.stop()
            else if (coordinator.state == TeachingState.WAITING_AFTER) afterPoller.arm()
            return
        }
        var scale: Float? = null
        if (!coordinator.active || coordinator.state != TeachingState.ARMING || owner.imeVisible ||
            service.magnificationController.scale.also { scale = it } != 1f) {
            val reason = OverlayArmDiagnostics.earlyReason(coordinator.active, coordinator.state, owner.imeVisible, scale ?: 1f)!!
            removeOverlay(); report(reason, scale); return
        }
        val s = coordinator.session ?: run { report(OverlayArmReason.NO_CURRENT_SESSION, scale); return }
        val snapshot = sessions.repository.read().currentSnapshot
        val safety = SafetyGate.evaluate(snapshot, s.sessionId, s.targetPackage, System.currentTimeMillis())
        if (safety != SafetyDecision.ALLOW) {
            removeOverlay(); report(OverlayArmDiagnostics.safetyReason(snapshot != null, safety)!!, scale); return
        }
        if (overlay != null && !guarding) { report(OverlayArmReason.ALREADY_ARMED, scale); return }
        if (guarding && !removeOverlay()) { coordinator.stop(); return }
        val view = object : FrameLayout(service) {
            override fun onInterceptTouchEvent(event: MotionEvent): Boolean = true
            override fun onTouchEvent(event: MotionEvent): Boolean {
                if (!coordinator.active) { removeOverlay(); return true }
                // Follow-up touches on an old Ready view are swallowed while the attempt is pending.
                if (coordinator.state != TeachingState.ARMING) return true
                val insets = rootWindowInsets
                if (insets == null) { coordinator.stop(); return true }
                @Suppress("DEPRECATION")
                val edgeLeft = maxOf(24, insets.stableInsetLeft)
                @Suppress("DEPRECATION")
                val edgeTop = maxOf(24, insets.stableInsetTop)
                @Suppress("DEPRECATION")
                val edgeRight = maxOf(24, insets.stableInsetRight)
                @Suppress("DEPRECATION")
                val edgeBottom = maxOf(24, insets.stableInsetBottom)
                val gestureEdges = if (android.os.Build.VERSION.SDK_INT >= 29) {
                    val i = insets.systemGestureInsets; intArrayOf(i.left, i.top, i.right, i.bottom)
                } else intArrayOf(0, 0, 0, 0)
                val unsafeEdge = event.rawX < maxOf(edgeLeft, gestureEdges[0]) ||
                    event.rawY < maxOf(edgeTop, gestureEdges[1]) ||
                    event.rawX > resources.displayMetrics.widthPixels - maxOf(edgeRight, gestureEdges[2]) ||
                    event.rawY > resources.displayMetrics.heightPixels - maxOf(edgeBottom, gestureEdges[3])
                if (unsafeEdge) invalid = true
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        points.clear(); downAt = event.eventTime; invalid = event.pointerCount != 1 || unsafeEdge
                        @Suppress("DEPRECATION")
                        if (manager.defaultDisplay.displayId != 0) invalid = true
                        val fresh = capture()
                        beforeTouch = fresh
                        if (fresh == null || coordinator.session?.sessionId != fresh.sessionId ||
                            SafetyGate.evaluate(fresh, s.sessionId, s.targetPackage, System.currentTimeMillis()) != SafetyDecision.ALLOW) invalid = true
                        points.add(TouchPoint(event.rawX, event.rawY, 0))
                    }
                    MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> { invalid = true; points.clear(); removeOverlay(); coordinator.stop() }
                    MotionEvent.ACTION_MOVE -> {
                        if (event.pointerCount != 1 || points.size >= 63) invalid = true
                        if (!invalid) points.add(TouchPoint(event.rawX, event.rawY, event.eventTime - downAt))
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!invalid) points.add(TouchPoint(event.rawX, event.rawY, event.eventTime - downAt))
                        val gesture = if (invalid) null else GestureClassifier.classify(points,
                            resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
                        if (gesture?.kind == GestureKind.TAP) performClick()
                        val fresh = beforeTouch
                        beforeTouch = null
                        points.clear()
                        if (gesture == null || fresh == null || !coordinator.gesture(gesture, fresh)) {
                            removeOverlay(); coordinator.stop()
                        }
                    }
                }
                return true
            }
            override fun performClick(): Boolean = super.performClick()
        }
        status(view, if (coordinator.message.startsWith("Tap was not applied") || coordinator.message.startsWith("Direct retry was not verified") ||
            coordinator.message.startsWith("Effect not verified automatically"))
            "Ready\n${coordinator.message}" else "Ready")
        try { manager.addView(view, params()); overlay = view; guarding = false; report(OverlayArmReason.ARMED, scale) }
        catch (e: RuntimeException) { coordinator.stop(); report(OverlayArmReason.ADD_VIEW_FAILED, scale, e.javaClass.name.take(255)) }
    }
    private fun params() = WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT)
    private fun status(parent: FrameLayout, text: String) {
        parent.addView(TextView(service).apply {
            this.text = text; textSize = 14f; setTextColor(Color.WHITE); setBackgroundColor(Color.rgb(35,45,55))
            val padding = (8 * resources.displayMetrics.density).toInt(); setPadding(padding,padding,padding,padding)
            isFocusable = false; isClickable = false
        }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = (32 * service.resources.displayMetrics.density).toInt() })
    }
    private fun processingGuard(): Boolean {
        if (guarding && overlay != null) { report(OverlayArmReason.PROCESSING_GUARD, null); return true }
        if (overlay != null && !detachOverlay()) return false
        val view = object : FrameLayout(service) {
            override fun onInterceptTouchEvent(event: MotionEvent): Boolean = true
            // This guard has no click action: every touch must be swallowed, including ACTION_UP.
            @SuppressLint("ClickableViewAccessibility")
            override fun onTouchEvent(event: MotionEvent): Boolean = true // Never capture or forward these touches.
        }
        status(view,"Processing… do not touch")
        return try {
            manager.addView(view,params()); overlay = view; guarding = true
            report(OverlayArmReason.PROCESSING_GUARD,null); true
        } catch (e: RuntimeException) {
            report(OverlayArmReason.ADD_VIEW_FAILED,null,e.javaClass.name.take(255)); false
        }
    }
    private fun directRetryWithoutWindows(): Boolean = TeachingDirectWindow.enter(
        removeTeaching = { relayGeneration++; settle.cancel(); injectionInFlight = false; detachOverlay() },
        removeOther = removeOtherWindows,
        poll = { coordinator.directRetryWindowsRemoved(); report(OverlayArmReason.DIRECT_RETRY_ZERO_WINDOWS,null); afterPoller.arm() })
    override fun removeOverlay(): Boolean {
        afterPoller.cancel()
        relayGeneration++; settle.cancel(); injectionInFlight = false
        val teachingRemoved = detachOverlay()
        val othersRemoved = if (coordinator.active) removeOtherWindows() else true
        return teachingRemoved && othersRemoved
    }
    private fun detachOverlay(): Boolean {
        points.clear(); beforeTouch = null
        val view = overlay ?: run { diagnostics.overlay = diagnostics.overlay.copy(overlayPresent = false); return true }
        return try { manager.removeViewImmediate(view); val absent = view.parent == null
            if (absent) { overlay = null; guarding = false }
            diagnostics.overlay = diagnostics.overlay.copy(overlayPresent = overlay != null)
            absent
        } catch (_: RuntimeException) { false }
    }
    override fun relay(token: String, gesture: PhysicalGesture, completed: (Boolean) -> Unit) {
        val s = coordinator.session ?: run { completed(false); return }
        if (!coordinator.active || coordinator.token != token || coordinator.state != TeachingState.FORWARDING_GESTURE) return
        val ticket = ++relayGeneration
        if (!sessions.isCurrent(s) || !processingGuard()) { coordinator.stop(); return }
        val duration = try { TeachingRelayTiming.strokeDuration(gesture) } catch (_: IllegalArgumentException) {
            completed(false); arm(); return
        }
        // Guard during settling; remove only for the injected stroke. The physical-input gap is unavoidable.
        settle.schedule {
            if (ticket != relayGeneration || coordinator.token != token || coordinator.state != TeachingState.FORWARDING_GESTURE) return@schedule
            val fresh = capture()
            if (!coordinator.active || coordinator.session != s || !sessions.isCurrent(s) ||
                owner.imeVisible || service.magnificationController.scale != 1f ||
                SafetyGate.evaluate(fresh, s.sessionId, s.targetPackage, System.currentTimeMillis()) != SafetyDecision.ALLOW) {
                if (fresh == null || !sessions.isCurrent(s) ||
                    SafetyGate.evaluate(fresh,s.sessionId,s.targetPackage,System.currentTimeMillis()) != SafetyDecision.ALLOW)
                    coordinator.snapshot(fresh,owner.imeVisible,owner.foregroundChanged)
                completed(false); arm(); return@schedule
            }
            coordinator.snapshot(fresh,owner.imeVisible,owner.foregroundChanged)
            if (ticket != relayGeneration || coordinator.state != TeachingState.FORWARDING_GESTURE) return@schedule
            if (fresh == null || !coordinator.relayDispatching(token, fresh)) { completed(false); arm(); return@schedule }
            if (!detachOverlay() || overlay != null) { coordinator.stop(); return@schedule }
            var transportAttempt: Long? = null
            fun finish(success: Boolean) {
                if (ticket != relayGeneration || coordinator.token != token || coordinator.state != TeachingState.FORWARDING_GESTURE) return
                injectionInFlight = false
                if (!sessions.isCurrent(s) || coordinator.session != s) { removeOverlay(); coordinator.stop(); return }
                if (success) transportAttempt?.let { coordinator.transportCallbackObserved(token,it) }
                // Reinstall before delivering transport completion or observing semantic AFTER state.
                if (!processingGuard()) { coordinator.stop(); return }
                // Validate current target and buffer one immediate capture before committing buffered evidence.
                coordinator.snapshot(capture(), owner.imeVisible, owner.foregroundChanged)
                completed(success)
                arm()
            }
            // Capture again after removal: no action is authorized by the guarded snapshot alone.
            val dispatchState = capture()
            if (dispatchState == null || ticket != relayGeneration || !sessions.isCurrent(s) ||
                owner.imeVisible || service.magnificationController.scale != 1f ||
                !coordinator.relayDispatching(token,dispatchState)) {
                coordinator.snapshot(dispatchState,owner.imeVisible,owner.foregroundChanged); finish(false); return@schedule
            }
            val target = TeachingTransportPolicy.clickTarget(gesture,dispatchState)?.takeIf { coordinator.transportCandidateMatches(token,it) }
            fun gestureFallback() {
                // A rejected semantic action may fall back once, after fresh authorization. Accepted never does.
                val gestureState = if (target == null) dispatchState else capture()
                if (gestureState == null || ticket != relayGeneration || !sessions.isCurrent(s) ||
                    owner.imeVisible || service.magnificationController.scale != 1f ||
                    !coordinator.relayDispatching(token,gestureState)) {
                    coordinator.snapshot(gestureState,owner.imeVisible,owner.foregroundChanged); finish(false); return
                }
                injectionInFlight = true
                val path = Path().apply {
                    moveTo(gesture.points.first().x, gesture.points.first().y)
                    gesture.points.drop(1).forEach { lineTo(it.x, it.y) }
                }
                val description = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0,duration)).build()
                val attempt = coordinator.transportStarted(token,TeachingTransport.GESTURE) ?: run { finish(false); return }
                transportAttempt = attempt
                val accepted = try { service.dispatchGesture(description, object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) { finish(true) }
                    override fun onCancelled(gestureDescription: GestureDescription?) { finish(false) }
                }, handler) } catch (_: RuntimeException) { false }
                coordinator.transportAccepted(token,attempt,accepted)
                if (!accepted) finish(false)
            }
            TeachingTapTransport.forward(target, { selected ->
                semanticClick(token,ticket,s,selected) { transportAttempt = it }
            }, ::gestureFallback, ::finish)
        }
    }
    private fun semanticClick(token: String, ticket: Long, session: AccessibilitySessionState.Active,
        selected: UiNodeDescriptor, started: (Long) -> Unit): TeachingClickTransport {
        val handles = mutableListOf<AccessibilityNodeInfo>()
        try {
            val node = ServiceNodeReacquisition.acquire(owner,session,selected,handles) ?: return TeachingClickTransport.UNAVAILABLE
            val read = AndroidSnapshotNode(node).read(SnapshotLimits()).values.copy(childIndexPath=selected.childIndexPath)
            if (!ServiceNodeReacquisition.same(read,selected) || read.password || !read.visibleToUser || !read.enabled ||
                SnapshotPrivacy.isSensitive(read.password,read.inputType) || AccessibilityNodeInfo.ACTION_CLICK !in read.supportedActions.orEmpty())
                return TeachingClickTransport.UNAVAILABLE
            val fresh = capture()
            if (fresh == null || overlay != null || ticket != relayGeneration || coordinator.token != token ||
                !sessions.isCurrent(session) || coordinator.session != session || owner.imeVisible ||
                service.magnificationController.scale != 1f ||
                SafetyGate.evaluate(fresh,session.sessionId,session.targetPackage,System.currentTimeMillis()) != SafetyDecision.ALLOW ||
                fresh.nodes.singleOrNull { it.childIndexPath == selected.childIndexPath && ServiceNodeReacquisition.same(it,selected) } == null ||
                !coordinator.relayDispatching(token,fresh)) return TeachingClickTransport.BLOCKED
            // Final platform revalidation after the canonical capture, immediately before action.
            if (!node.refresh()) return TeachingClickTransport.UNAVAILABLE
            val finalRead = AndroidSnapshotNode(node).read(SnapshotLimits()).values.copy(childIndexPath=selected.childIndexPath)
            if (!ServiceNodeReacquisition.same(finalRead,selected) || !finalRead.enabled || !finalRead.visibleToUser ||
                finalRead.password || SnapshotPrivacy.isSensitive(finalRead.password,finalRead.inputType) ||
                AccessibilityNodeInfo.ACTION_CLICK !in finalRead.supportedActions.orEmpty()) return TeachingClickTransport.UNAVAILABLE
            val attempt = coordinator.transportStarted(token,TeachingTransport.ACTION_CLICK) ?: return TeachingClickTransport.BLOCKED
            started(attempt)
            val accepted = node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            coordinator.transportAccepted(token,attempt,accepted)
            return if (accepted) TeachingClickTransport.ACCEPTED else TeachingClickTransport.REJECTED
        } catch (_: RuntimeException) { return TeachingClickTransport.BLOCKED }
        finally { handles.asReversed().forEach(TargetWindowOwner::release) }
    }
}
