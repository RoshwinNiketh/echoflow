package com.echoflow.v2.execution

import com.echoflow.v2.model.*
import com.echoflow.v2.perception.CaptureImageGeometry
import com.echoflow.v2.perception.CapturePermission

/** Scalar diagnostics only; UNKNOWN means the check has not run. No coordinates or UI content. */
internal data class VisualClickState(val visualBboxValid: Boolean? = null, val visualCenterValid: Boolean? = null,
    val runCurrent: Boolean? = null, val generationCurrent: Boolean? = null, val windowSafe: Boolean? = null,
    val privacySafe: Boolean? = null, val serviceReady: Boolean? = null,
    val gestureDispatchAttempted: Boolean = false, val gestureCallbackOutcome: ClickGesture? = null)

/** Transient local output; never serialized, persisted or included in diagnostics. */
internal data class VisualClickCheck(val point: LocalClickPoint? = null, val failure: ClickFailure? = null,
    val bboxValid: Boolean = false, val centerValid: Boolean = false)

/** The selected visual bbox owns location. Canonical nodes provide privacy evidence only. */
internal object V2VisualClickAuthority {
    fun locate(ticket: ClickTicket): VisualClickCheck {
        if (ticket.elementId !in ticket.request.elementIds) return VisualClickCheck(failure = ClickFailure.TARGET_MISSING)
        val graph = ticket.graph
        val selected = graph.elements.singleOrNull { it.id == ticket.elementId }
            ?: return VisualClickCheck(failure = ClickFailure.TARGET_MISSING)
        val d = ticket.diagnostics
        val window = d.chosenWindowBounds ?: return VisualClickCheck(failure = ClickFailure.INVALID_BOUNDS)
        val display = d.displayBounds ?: return VisualClickCheck(failure = ClickFailure.INVALID_BOUNDS)
        val mode = d.captureMode ?: return VisualClickCheck(failure = ClickFailure.SAFETY_BLOCKED)
        val id = d.chosenWindowId ?: return VisualClickCheck(failure = ClickFailure.STALE_WINDOW)
        if (display != VisualRect(0, 0, graph.screenWidth, graph.screenHeight) ||
            d.requestedPackage != graph.targetPackage || d.foregroundOwnership != ForegroundOwnership.TARGET ||
            d.maskedWindowCount != 0 || d.rejectionReason != null)
            return VisualClickCheck(failure = ClickFailure.SAFETY_BLOCKED)
        val permission = CapturePermission(id, window, display, mode)
        val mapping = CaptureImageGeometry.forImage(graph.capturedImageWidth, graph.capturedImageHeight, permission)
            ?: return VisualClickCheck(failure = ClickFailure.INVALID_BOUNDS)
        if (mapping.captureBounds != graph.captureBounds || graph.processedWidth <= 0 || graph.processedHeight <= 0 ||
            graph.scaleX != graph.processedWidth.toDouble() / graph.capturedImageWidth ||
            graph.scaleY != graph.processedHeight.toDouble() / graph.capturedImageHeight ||
            d.geometry != CaptureImageGeometry.classify(graph.capturedImageWidth, graph.capturedImageHeight, permission))
            return VisualClickCheck(failure = ClickFailure.INVALID_BOUNDS)
        fun inside(r: VisualRect, outer: VisualRect) = !r.isEmpty && r.left >= outer.left && r.top >= outer.top &&
            r.right <= outer.right && r.bottom <= outer.bottom
        if (!inside(window, display) || !inside(graph.captureBounds, display) || !inside(selected.bounds, window))
            return VisualClickCheck(failure = ClickFailure.INVALID_BOUNDS)
        val point = V2ClickGuard.point(selected.bounds, graph)
            ?: return VisualClickCheck(failure = ClickFailure.INVALID_BOUNDS)
        return VisualClickCheck(point = point, bboxValid = true, centerValid = true)
    }
}
