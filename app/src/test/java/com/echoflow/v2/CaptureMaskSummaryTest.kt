package com.echoflow.v2

import com.echoflow.v2.model.*
import com.echoflow.v2.perception.*
import org.junit.Assert.*
import org.junit.Test

class CaptureMaskSummaryTest {
    private val display = VisualRect(0, 0, 1000, 2000)
    private val bar = VisualRect(0, 0, 1000, 100)
    private fun state(windows: List<ManualDisplayWindow>, clickables: List<CaptureClickableGeometry> = emptyList()) =
        ManualDisplayState(CapturePermission(7, display, display, CaptureMode.WINDOW_API_34_PLUS),
            0, 1, listOf(ManualDisplayWindow(7, 1, 1, display)) + windows, 0, 0, clickables = clickables)
    private fun diagnostic(s: ManualDisplayState) = CaptureDiagnostics("org.example", 35,
        transport = "DISPLAY_CROP_API_34_PLUS").withVerifiedMasks(ManualDisplayPolicy.maskContributors(s))

    @Test fun debugSummaryOnlyReadsLastResultAndDoesNotInvokeCapturePort() {
        val runtime = com.echoflow.v2.runtime.VisualPerceptionRuntime()
        var calls = 0
        var callback: ((VisualPerceptionResult) -> Unit)? = null
        runtime.port = object : com.echoflow.v2.runtime.VisualPerceptionPort {
            override fun captureOnce(targetPackage: String, callbackValue: (VisualPerceptionResult) -> Unit) {
                calls++; callback = callbackValue
            }
            override fun cancel() { calls++ }
        }
        assertTrue(runtime.debugMaskSummary().contains("unavailable"))
        runtime.captureOnce("org.example")
        assertTrue(runtime.debugMaskSummary().contains("in progress"))
        val d = diagnostic(state(listOf(ManualDisplayWindow(8, 3, 2, bar, true))))
        val summary = CaptureMaskSummary.create(d, null, emptyList())
        callback!!(VisualPerceptionResult.Failure(PerceptionFailure.OCR_FAILED, "Fixture",
            diagnostics = d.copy(maskSummary = summary)))
        assertEquals(summary.describe(), runtime.debugMaskSummary())
        repeat(3) { runtime.debugMaskSummary() }
        assertEquals(1, calls)
        runtime.captureOnce("org.example")
        val graph = SpatialGraphFixtures.graph(emptyList())
        val successSummary = CaptureMaskSummary.create(d, graph, emptyList())
        callback!!(VisualPerceptionResult.Success(graph, diagnostics = d.copy(maskSummary = successSummary)))
        assertEquals(successSummary.describe(), runtime.debugMaskSummary())
        assertEquals(2, calls)
    }

    @Test fun freshInventoryCannotEraseAppliedVerifiedMaskCount() {
        val applied = diagnostic(state(listOf(ManualDisplayWindow(8, 3, 2, bar, true))))
        val refreshed = CaptureDiagnostics("org.example", 35).retainAppliedMasks(applied)
        assertEquals(1, refreshed.maskedWindowCount)
        assertEquals(listOf(bar), refreshed.maskedRegions)
        assertEquals(applied.maskContributors, refreshed.maskContributors)
        assertTrue(refreshed.hasConsistentMaskEvidence())
    }
    @Test fun countIsDistinctVerifiedContributingWindowsRatherThanRectangles() {
        val cases = listOf(emptyList(), listOf(ManualDisplayWindow(8, 3, 2, bar, true)),
            listOf(ManualDisplayWindow(8, 3, 2, bar, true), ManualDisplayWindow(9, 3, 3, bar, true)),
            listOf(ManualDisplayWindow(8, 3, 2, bar, true), ManualDisplayWindow(8, 3, 2, bar, true)))
        for ((index, windows) in cases.withIndex()) {
            val d = diagnostic(state(windows))
            assertEquals(listOf(0, 1, 2, 1)[index], d.maskedWindowCount)
            assertEquals(d.maskContributors.map { it.windowId }.distinct().size, d.maskedWindowCount)
            assertTrue(d.hasConsistentMaskEvidence())
        }
    }
    @Test fun lowerLayerAndNonIntersectingWindowsDoNotContribute() {
        val d = diagnostic(state(listOf(ManualDisplayWindow(8, 3, 0, bar, true),
            ManualDisplayWindow(9, 3, 2, VisualRect(1000, 0, 1100, 100), true))))
        assertEquals(0, d.maskedWindowCount); assertTrue(d.maskedRegions.isEmpty())
    }
    @Test fun unverifiedWrongTypeAndNonEdgeWindowsRefuseInsteadOfMasking() {
        for (w in listOf(ManualDisplayWindow(8, 3, 2, bar, false),
            ManualDisplayWindow(8, 1, 2, bar, true),
            ManualDisplayWindow(8, 3, 2, VisualRect(20, 20, 100, 100), true))) {
            try { diagnostic(state(listOf(w))); fail("Unverified mask accepted") }
            catch (e: ManualCaptureRefusal) { assertEquals(PerceptionFailure.CAPTURE_OCCLUDED, e.reason) }
        }
    }
    @Test fun inconsistentEvidenceRequiresRefusalAndIsNotSilentlyRepaired() {
        val broken = diagnostic(state(listOf(ManualDisplayWindow(8, 3, 2, bar, true)))).copy(maskedWindowCount = 0)
        val retained = CaptureDiagnostics("org.example", 35).retainAppliedMasks(broken)
        assertFalse(retained.hasConsistentMaskEvidence())
        assertTrue(CaptureMaskSummary.create(retained, null, emptyList()).refusalRequired)
        assertTrue(CaptureMaskSummary.create(retained, null, emptyList()).describe().contains("REFUSAL REQUIRED"))
    }
    @Test fun graphIntersectionSummaryContainsGeometryAndIdsOnly() {
        val d = diagnostic(state(listOf(ManualDisplayWindow(8, 3, 2, bar, true))))
        val graph = SpatialGraphFixtures.graph(listOf(
            SpatialGraphFixtures.element(4, VisualRect(10, 90, 40, 110), "PRIVATE_OCR_SENTINEL"),
            SpatialGraphFixtures.element(2, VisualRect(10, 10, 40, 40), "PRIVATE_LABEL"),
            SpatialGraphFixtures.element(5, VisualRect(10, 100, 40, 110))))
        val s = CaptureMaskSummary.create(d, graph, emptyList())
        assertEquals(listOf(2, 4), s.regions.single().graphElementIds)
        assertFalse(s.clickableOverlap); assertFalse(s.refusalRequired)
        assertFalse(s.describe().contains("PRIVATE"))
        assertTrue(s.describe().contains("[2, 4]"))
        assertTrue(CaptureMaskSummary.create(d, null, emptyList()).describe().contains("UNAVAILABLE"))
    }
    @Test fun clickableMaskOverlapIsRefusalWhileEdgeTouchIsAllowed() {
        val windows = listOf(ManualDisplayWindow(8, 3, 2, bar, true))
        val clickable = CaptureClickableGeometry(VisualRect(10, 90, 40, 110))
        val s = state(windows, listOf(clickable))
        val summary = CaptureMaskSummary.create(diagnostic(s), null, s.clickables)
        assertTrue(summary.clickableOverlap); assertTrue(summary.refusalRequired)
        try { ManualDisplayPolicy.masks(s); fail("Clickable mask accepted") }
        catch (e: ManualCaptureRefusal) { assertEquals(PerceptionFailure.CAPTURE_MASKED_CLICKABLE, e.reason) }
        assertEquals(listOf(bar), ManualDisplayPolicy.masks(state(windows,
            listOf(CaptureClickableGeometry(VisualRect(10, 100, 40, 110))))))
    }
}
