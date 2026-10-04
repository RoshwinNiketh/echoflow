package com.echoflow.v2.model

/** Geometry only. OCR text does not establish clickability; canonical capabilities supply it. */
/** A container spanning the exact target is not evidence of an interaction hidden by its edge.
 * Otherwise refuse if the center is masked or >=50% of its rectangle is masked. No gesture authority. */
object MaskedClickablePolicy {
    fun hidden(bounds: VisualRect, mask: VisualRect, target: VisualRect?): Boolean {
        if (bounds.isEmpty || mask.isEmpty) return false
        val left = maxOf(bounds.left, mask.left); val top = maxOf(bounds.top, mask.top)
        val right = minOf(bounds.right, mask.right); val bottom = minOf(bounds.bottom, mask.bottom)
        if (right <= left || bottom <= top) return false
        val area = (right.toLong() - left) * (bottom.toLong() - top)
        val centerMasked = mask.contains(bounds.centerX, bounds.centerY)
        val fraction = area.toDouble() / (bounds.width.toLong() * bounds.height).toDouble()
        if (bounds == target && !centerMasked && fraction < .5) return false
        return centerMasked || fraction >= .5
    }
}

data class CaptureMaskRegionSummary(val region: VisualRect, val graphElementIds: List<Int>,
    val clickableBounds: List<VisualRect>, val edgeOnlyClickableBounds: List<VisualRect> = emptyList())
data class CaptureMaskSummary(val graphAvailable: Boolean, val evidenceConsistent: Boolean,
    val regions: List<CaptureMaskRegionSummary>) {
    val clickableOverlap: Boolean get() = regions.any { it.clickableBounds.isNotEmpty() }
    val refusalRequired: Boolean get() = !evidenceConsistent || clickableOverlap
    fun describe(): String = "Mask summary — READ ONLY (geometry only)\n" +
        "graphAvailable=$graphAvailable evidenceConsistent=$evidenceConsistent\n" +
        "clickableOverlap=$clickableOverlap refusalRequired=$refusalRequired\n" +
        regions.joinToString("\n") { r ->
            "maskedRegion=${r.region} intersectingGraphElementIds=" +
                (if (graphAvailable) r.graphElementIds.toString() else "UNAVAILABLE") +
                " hiddenClickableBounds=${r.clickableBounds} edgeOnlyClickableBounds=${r.edgeOnlyClickableBounds}"
        } + if (refusalRequired) "\nWARNING: REFUSAL REQUIRED; no actionable result is permitted" else ""
    companion object {
        fun create(d: CaptureDiagnostics, graph: VisualUiGraph?, clickables: List<CaptureClickableGeometry>): CaptureMaskSummary {
            val consistent = d.hasConsistentMaskEvidence()
            return CaptureMaskSummary(graph != null, consistent, d.maskedRegions.map { mask ->
                CaptureMaskRegionSummary(mask,
                    graph?.elements.orEmpty().filter { intersects(it.bounds, mask) }.map { it.id }.sorted(),
                    clickables.map { it.bounds }.filter { MaskedClickablePolicy.hidden(it, mask, d.chosenWindowBounds) }.distinct(),
                    clickables.map { it.bounds }.filter { intersects(it, mask) &&
                        !MaskedClickablePolicy.hidden(it, mask, d.chosenWindowBounds) }.distinct())
            })
        }
        private fun intersects(a: VisualRect, b: VisualRect) = !a.isEmpty && !b.isEmpty &&
            a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom
    }
}
