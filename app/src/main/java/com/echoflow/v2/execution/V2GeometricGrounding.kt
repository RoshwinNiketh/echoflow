package com.echoflow.v2.execution

import com.echoflow.accessibility.UiNodeDescriptor
import com.echoflow.v2.model.*
import com.echoflow.v2.perception.CaptureImageGeometry
import com.echoflow.v2.perception.CapturePermission
import kotlin.math.abs

/** Local scalar evidence only. No serializer, platform handles or model coordinates. */
internal data class GeometryGrounding(val reason: GroundingRefusal, val target: UiNodeDescriptor? = null,
    val centerCount: Int = 0, val overlapCount: Int = 0, val finalCount: Int = 0,
    val groupRegionContributed: Boolean = false) {
    val uniqueWinner: Boolean get() = target != null
}

/** Optional cross-modal diagnostic/fixture helper; production visual CLICK does not call this. */
internal object V2GeometricGrounding {
    private const val MIN_OCR_COVERAGE = .90
    private const val RIVAL_OCR_COVERAGE = .25
    private const val MAX_ACTION_TO_OCR_AREA = 8.0
    private const val MAX_CENTER_OFFSET_FRACTION = .25
    fun resolve(ticket: ClickTicket, ocr: VisualRect, candidates: List<UiNodeDescriptor>): GeometryGrounding {
        val graph = ticket.graph
        val d = ticket.diagnostics
        val display = d.displayBounds
        val window = d.chosenWindowBounds
        val mode = d.captureMode
        // Reuse the capture pipeline's verified scale/crop classification; never infer a transform.
        if (display != VisualRect(0, 0, graph.screenWidth, graph.screenHeight) || window == null ||
            mode == null || d.chosenWindowId == null || d.foregroundOwnership != ForegroundOwnership.TARGET ||
            d.requestedPackage != graph.targetPackage || d.maskedWindowCount != 0 || d.rejectionReason != null)
            return GeometryGrounding(GroundingRefusal.GEOMETRY_SPACE_MISMATCH)
        val permission = CapturePermission(d.chosenWindowId, window, display, mode)
        val mapping = CaptureImageGeometry.forImage(graph.capturedImageWidth, graph.capturedImageHeight, permission)
            ?: return GeometryGrounding(GroundingRefusal.GEOMETRY_SPACE_MISMATCH)
        if (mapping.captureBounds != graph.captureBounds || graph.processedWidth <= 0 || graph.processedHeight <= 0 ||
            graph.scaleX != graph.processedWidth.toDouble() / graph.capturedImageWidth ||
            graph.scaleY != graph.processedHeight.toDouble() / graph.capturedImageHeight ||
            d.geometry != CaptureImageGeometry.classify(graph.capturedImageWidth, graph.capturedImageHeight, permission))
            return GeometryGrounding(GroundingRefusal.GEOMETRY_SPACE_MISMATCH)
        fun inside(r: VisualRect, outer: VisualRect) = !r.isEmpty && r.left >= outer.left && r.top >= outer.top &&
            r.right <= outer.right && r.bottom <= outer.bottom
        if (!inside(window, display) || !inside(graph.captureBounds, display))
            return GeometryGrounding(GroundingRefusal.GEOMETRY_SPACE_MISMATCH)
        if (V2ClickGuard.point(ocr, graph) == null || !inside(ocr, window))
            return GeometryGrounding(GroundingRefusal.GEOMETRY_INVALID_TARGET)
        fun area(r: VisualRect) = r.width.toDouble() * r.height
        fun coverage(r: VisualRect): Double {
            val width = (minOf(r.right, ocr.right).toLong() - maxOf(r.left, ocr.left)).coerceAtLeast(0)
            val height = (minOf(r.bottom, ocr.bottom).toLong() - maxOf(r.top, ocr.top)).coerceAtLeast(0)
            return width.toDouble() * height / area(ocr)
        }
        // Do not discard an invalid rival and thereby manufacture uniqueness.
        if (candidates.any { node ->
            val r = node.bounds.let { VisualRect(it.left, it.top, it.right, it.bottom) }
            node.packageName != graph.targetPackage || V2ClickGuard.point(r, graph) == null || !inside(r, window)
        }) return GeometryGrounding(GroundingRefusal.GEOMETRY_INVALID_TARGET)
        val valid = candidates
        fun bounds(node: UiNodeDescriptor) = node.bounds.let { VisualRect(it.left, it.top, it.right, it.bottom) }
        val center = valid.filter { bounds(it).contains(ocr.centerX, ocr.centerY) }
        val overlap = valid.filter { coverage(bounds(it)) >= MIN_OCR_COVERAGE }
        val strong = center.filter { node -> val r = bounds(node)
            coverage(r) >= MIN_OCR_COVERAGE && area(r) <= area(ocr) * MAX_ACTION_TO_OCR_AREA &&
                abs(r.centerX - ocr.centerX) <= r.width * MAX_CENTER_OFFSET_FRACTION &&
                abs(r.centerY - ocr.centerY) <= r.height * MAX_CENTER_OFFSET_FRACTION }
        // A weaker overlapping rival still blocks a winner. No score, nearest or first-match selection.
        val plausible = valid.filter { bounds(it).contains(ocr.centerX, ocr.centerY) || coverage(bounds(it)) >= RIVAL_OCR_COVERAGE }
        val reason = when {
            plausible.size > 1 -> GroundingRefusal.GEOMETRY_AMBIGUOUS
            strong.size == 1 -> GroundingRefusal.GEOMETRY_UNIQUE_MATCH
            else -> GroundingRefusal.GEOMETRY_NO_MATCH
        }
        return GeometryGrounding(reason, strong.singleOrNull().takeIf { reason == GroundingRefusal.GEOMETRY_UNIQUE_MATCH },
            center.size, overlap.size, strong.size)
    }
}
