package com.echoflow.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Handler
import android.view.*
import com.echoflow.recording.*
import com.echoflow.safety.*

/** Created and destroyed by the service. MotionEvent is copied synchronously, never retained. */
internal class TeachingOverlay(private val service: AccessibilityService, private val handler: Handler,
    private val coordinator: TeachingCoordinator, private val sessions: AccessibilitySessionController,
    private val capture: () -> AccessibilitySnapshot?, private val owner: TargetWindowOwner) : TeachingRelayPort {
    private val manager = service.getSystemService(AccessibilityService.WINDOW_SERVICE) as WindowManager
    private var overlay: View? = null
    private val points = mutableListOf<TouchPoint>()
    private var downAt = 0L
    private var invalid = false
    private var beforeTouch: AccessibilitySnapshot? = null
    fun arm() {
        if (!coordinator.active || coordinator.state != TeachingState.ARMING || owner.imeVisible ||
            service.magnificationController.scale != 1f) { removeOverlay(); return }
        val s = coordinator.session ?: return
        val snapshot = sessions.repository.read().currentSnapshot
        if (SafetyGate.evaluate(snapshot, s.sessionId, s.targetPackage, System.currentTimeMillis()) != SafetyDecision.ALLOW) { removeOverlay(); return }
        if (overlay != null) return
        val view = object : View(service) {
            override fun onTouchEvent(event: MotionEvent): Boolean {
                if (!coordinator.active) { removeOverlay(); return true }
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
        val params = WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT)
        try { manager.addView(view, params); overlay = view }
        catch (_: RuntimeException) { coordinator.stop() }
    }
    override fun removeOverlay(): Boolean {
        points.clear(); beforeTouch = null
        val view = overlay ?: return true
        return try { manager.removeViewImmediate(view); val absent = view.parent == null
            if (absent) overlay = null
            absent
        } catch (_: RuntimeException) { false }
    }
    override fun relay(token: String, gesture: PhysicalGesture, completed: (Boolean) -> Unit) {
        // Post gives WindowManager a main-loop boundary to finish removal before injection.
        handler.post {
            val s = coordinator.session
            val fresh = capture()
            if (overlay != null || coordinator.token != token || !coordinator.active || s == null || !sessions.isCurrent(s) ||
                owner.imeVisible || service.magnificationController.scale != 1f ||
                SafetyGate.evaluate(fresh, s.sessionId, s.targetPackage, System.currentTimeMillis()) != SafetyDecision.ALLOW) {
                completed(false); return@post
            }
            val path = Path().apply {
                moveTo(gesture.points.first().x, gesture.points.first().y)
                gesture.points.drop(1).forEach { lineTo(it.x, it.y) }
            }
            val description = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0,
                gesture.points.last().elapsedMs)).build()
            val accepted = service.dispatchGesture(description, object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) { completed(coordinator.token == token && sessions.isCurrent(s)) }
                override fun onCancelled(gestureDescription: GestureDescription?) { completed(false) }
            }, handler)
            if (!accepted) completed(false)
        }
    }
}
