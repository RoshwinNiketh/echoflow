package com.echoflow.v2

import com.echoflow.v2.model.*
import com.echoflow.v2.perception.*
import org.junit.Assert.*
import org.junit.Test

class ManualDisplayCaptureTest {
    private val display = VisualRect(0, 0, 1272, 2800)
    private val bounds = VisualRect(20, 30, 1200, 2700)
    private fun state() = ManualDisplayState(CapturePermission(7, bounds, display,
        CaptureMode.WINDOW_API_34_PLUS), 0, 1,
        listOf(ManualDisplayWindow(7, 1, 1, bounds)), 3, 10)
    private class Resource : AutoCloseable { var closes = 0; override fun close() { closes++ } }
    private inner class Payload(val hardware: Resource = Resource(),
        override val width: Int = 1272, override val height: Int = 2800) :
        ReleasingDisplayPayload<Resource, Resource>(hardware) {
        val full = Resource(); val image = Resource()
        var copied = false
        var cropBounds: VisualRect? = null
        var maskRects: List<VisualRect> = emptyList()
        var cropFailure = false
        var duringCrop: () -> Unit = {}
        override fun copyFull(): Resource { copied = true; return full }
        override fun cropFull(full: Resource, bounds: VisualRect, masks: List<VisualRect>): Resource {
            cropBounds = bounds; maskRects = masks; duringCrop()
            if (cropFailure) throw IllegalArgumentException()
            return image
        }
    }
    private inner class Port : ManualDisplayPort<Resource> {
        var valid = true
        var evidence = state()
        var readFailure: PerceptionFailure? = null
        val calls = mutableListOf<String>()
        var probeCallback: ((Boolean) -> Unit)? = null
        var displayCallback: ((ManualDisplayPayload<Resource>?, PerceptionFailure?) -> Unit)? = null
        override fun current() = valid
        override fun read(): ManualDisplayState {
            readFailure?.let { throw ManualCaptureRefusal(it) }
            return evidence
        }
        override fun probe(windowId: Int, afterDisplay: Boolean, callback: (Boolean) -> Unit) {
            calls += "probe:$windowId:$afterDisplay"; probeCallback = callback
        }
        override fun display(callback: (ManualDisplayPayload<Resource>?, PerceptionFailure?) -> Unit) {
            calls += "display"; displayCallback = callback
        }
        fun probe(ok: Boolean) { val cb = probeCallback!!; probeCallback = null; cb(ok) }
        fun display(payload: Payload?, error: PerceptionFailure? = null) { displayCallback!!(payload, error) }
    }
    private inner class Attempt {
        val port = Port()
        var result: Resource? = null
        var failure: PerceptionFailure? = null
        var masks = emptyList<VisualRect>()
        var deliveries = 0
        val transaction = ManualDisplayTransaction(port) { image, _, regions, error ->
            result = image; masks = regions; failure = error; deliveries++
        }
        fun startDisplay() { transaction.start(); port.probe(true) }
    }
    private fun refusal(expected: PerceptionFailure, block: () -> Unit) {
        try { block(); fail("Expected refusal") } catch (e: ManualCaptureRefusal) { assertEquals(expected, e.reason) }
    }
    @Test fun clickableUnderMaskRefusesBeforeAnyBackendCall() {
        val a = Attempt()
        val bar = ManualDisplayWindow(8, 3, 2, VisualRect(0, 0, 1272, 100), true)
        a.port.evidence = state().copy(windows = state().windows + bar,
            clickables = listOf(CaptureClickableGeometry(VisualRect(30, 40, 100, 90))))
        a.transaction.start()
        assertEquals(PerceptionFailure.CAPTURE_MASKED_CLICKABLE, a.failure)
        assertTrue(a.port.calls.isEmpty()); assertNull(a.result)
    }
    @Test fun newClickableOverlapAtPostProbeDisposesCropWithoutPublication() {
        val a = Attempt(); val p = Payload()
        val bar = ManualDisplayWindow(8, 3, 2, VisualRect(0, 0, 1272, 100), true)
        a.port.evidence = state().copy(windows = state().windows + bar)
        a.startDisplay(); a.port.display(p)
        a.port.evidence = a.port.evidence.copy(clickables =
            listOf(CaptureClickableGeometry(VisualRect(30, 40, 100, 90))))
        a.port.probe(true)
        assertEquals(PerceptionFailure.CAPTURE_MASKED_CLICKABLE, a.failure)
        assertNull(a.result); assertEquals(1, p.image.closes)
        assertEquals(1, p.full.closes); assertEquals(1, p.hardware.closes)
    }

    @Test fun newTransportIsLimitedToManualApi34Plus() {
        for (sdk in listOf(26, 29, 30, 33, 34, 35, 36)) {
            assertEquals(sdk >= 34, ManualDisplayPolicy.enabledFor(sdk, false))
            assertFalse(ManualDisplayPolicy.enabledFor(sdk, true))
        }
    }

    @Test fun successReleasesFullHardwareAndSoftwareBeforePostProbeAndBeforeOcrOwnership() {
        val a = Attempt(); val payload = Payload()
        a.startDisplay(); a.port.display(payload)
        assertEquals(listOf("probe:7:false", "display", "probe:7:true"), a.port.calls)
        assertEquals(1, payload.full.closes); assertEquals(1, payload.hardware.closes)
        assertNull(a.result); assertEquals(0, payload.image.closes)
        a.port.probe(true)
        assertSame(payload.image, a.result); assertNull(a.failure); assertEquals(1, a.deliveries)
        assertEquals(bounds, payload.cropBounds)
        val geometry = CaptureImageGeometry.forImage(bounds.width, bounds.height, state().permission)!!
        assertEquals(bounds, geometry.captureBounds)
        assertEquals(VisualRect(20, 30, 120, 130), geometry.copy(processedWidth = bounds.width,
            processedHeight = bounds.height).toOriginal(VisualRect(0, 0, 100, 100)))
    }
    @Test fun geometryMismatchReleasesHardwareWithoutCopyingAndNeverPostProbes() {
        for ((w, h) in listOf(1496 to 3024, 1271 to 2800, 1272 to 2799, 2800 to 1272, 0 to 0, -1 to 2800)) {
            val a = Attempt(); val p = Payload(width = w, height = h)
            a.startDisplay(); a.port.display(p)
            assertEquals(PerceptionFailure.BITMAP_GEOMETRY_MISMATCH, a.failure)
            assertEquals(1, p.hardware.closes); assertFalse(p.copied)
            assertEquals(2, a.port.calls.size)
        }
    }
    @Test fun cropFailureReleasesHardwareAndFullSoftwareAndNeverPublishes() {
        val a = Attempt(); val p = Payload().apply { cropFailure = true }
        a.startDisplay(); a.port.display(p)
        assertEquals(1, p.hardware.closes); assertEquals(1, p.full.closes)
        assertNull(a.result); assertNotNull(a.failure)
    }
    @Test fun cancellationDuringCopyReleasesFullResourcesAndCrop() {
        val a = Attempt(); val p = Payload().apply { duringCrop = { a.port.valid = false } }
        a.startDisplay(); a.port.display(p)
        assertEquals(PerceptionFailure.CANCELLED, a.failure)
        assertEquals(1, p.hardware.closes); assertEquals(1, p.full.closes); assertEquals(1, p.image.closes)
        assertEquals(2, a.port.calls.size)
    }
    @Test fun cancelledOrExpiredLateDisplayCallbackOnlyClosesHardware() {
        for (reason in listOf(PerceptionFailure.CANCELLED, PerceptionFailure.CAPTURE_TRANSACTION_EXPIRED,
            PerceptionFailure.SERVICE_NOT_CONNECTED)) {
            val a = Attempt(); a.startDisplay(); a.transaction.cancel(reason)
            val p = Payload(); a.port.display(p)
            assertEquals(1, p.hardware.closes); assertFalse(p.copied)
            assertEquals(reason, a.failure); assertEquals(1, a.deliveries)
            assertEquals(2, a.port.calls.size)
        }
    }
    @Test fun cancellationAfterCropDisposesCropAndLatePostProbeCannotPublish() {
        val a = Attempt(); val p = Payload()
        a.startDisplay(); a.port.display(p); a.transaction.cancel(); a.port.probe(true)
        assertEquals(1, p.hardware.closes); assertEquals(1, p.full.closes); assertEquals(1, p.image.closes)
        assertNull(a.result); assertEquals(1, a.deliveries)
    }
    @Test fun eitherSecureProbeFailureRefusesAndNeverRetries() {
        val pre = Attempt(); pre.transaction.start(); pre.port.probe(false)
        assertEquals(PerceptionFailure.CAPTURE_SECURE_PROBE_FAILED, pre.failure)
        assertEquals(1, pre.port.calls.size)
        val post = Attempt(); val p = Payload()
        post.startDisplay(); post.port.display(p); post.port.probe(false)
        assertEquals(PerceptionFailure.CAPTURE_SECURE_PROBE_FAILED, post.failure)
        assertEquals(1, p.image.closes); assertEquals(1, p.full.closes); assertEquals(1, p.hardware.closes)
        assertNull(post.result); assertEquals(3, post.port.calls.size)
    }
    @Test fun sdkDisplayErrorsAreTerminalWithoutRecovery() {
        for (error in listOf(PerceptionFailure.SCREENSHOT_INTERVAL_TOO_SHORT, PerceptionFailure.SCREENSHOT_NO_ACCESS,
            PerceptionFailure.SCREENSHOT_INVALID_DISPLAY, PerceptionFailure.SCREENSHOT_INTERNAL_ERROR)) {
            val a = Attempt(); a.startDisplay(); a.port.display(null, error)
            assertEquals(error, a.failure); assertEquals(2, a.port.calls.size)
        }
    }
    @Test fun exactBoundsIdRotationAndDisplayEqualityAreRequired() {
        val initial = state()
        for (after in listOf(initial.copy(permission = initial.permission.copy(windowId = 8)),
            initial.copy(permission = initial.permission.copy(bounds = VisualRect(21, 30, 1200, 2700)))))
            refusal(PerceptionFailure.TARGET_CHANGED) { ManualDisplayPolicy.verify(initial, after) }
        for (after in listOf(initial.copy(rotation = 1), initial.copy(permission = initial.permission.copy(
            displayBounds = VisualRect(0, 0, 1272, 2799)))))
            refusal(PerceptionFailure.DISPLAY_CAPTURE_GEOMETRY_CHANGED) { ManualDisplayPolicy.verify(initial, after) }
    }
    @Test fun changedAndReturnedBoundsStillRefuseEventOrTransitionEvidence() {
        val initial = state()
        for (after in listOf(initial.copy(eventEpoch = 4), initial.copy(transitionTime = 11)))
            refusal(PerceptionFailure.CAPTURE_WINDOW_EVENT) { ManualDisplayPolicy.verify(initial, after) }
    }
    @Test fun changedStackOrLayerCannotBeIgnored() {
        val s = state()
        for (after in listOf(s.copy(layer = 2), s.copy(windows = s.windows + ManualDisplayWindow(9, 3, 0, display))))
            refusal(PerceptionFailure.CAPTURE_OCCLUDED) { ManualDisplayPolicy.verify(s, after) }
    }
    @Test fun offDisplayEmptyAndNonrectangularBoundsAreNeverClamped() {
        for (b in listOf(VisualRect(-1, 0, 100, 100), VisualRect(0, -1, 100, 100),
            VisualRect(0, 0, 1273, 100), VisualRect(0, 0, 100, 2801), VisualRect(1, 1, 1, 10)))
            refusal(PerceptionFailure.TARGET_CROP_OUT_OF_DISPLAY) {
                ManualDisplayPolicy.masks(state().let { it.copy(permission = it.permission.copy(bounds = b)) })
            }
        refusal(PerceptionFailure.TARGET_CROP_OUT_OF_DISPLAY) { ManualDisplayPolicy.masks(state().copy(rectangular = false)) }
        refusal(PerceptionFailure.DISPLAY_CAPTURE_GEOMETRY_UNAVAILABLE) {
            ManualDisplayPolicy.masks(state().let { it.copy(permission = it.permission.copy(displayBounds = VisualRect(1, 0, 1273, 2800))) })
        }
    }
    @Test fun everyIntersectingHigherOrEqualWindowOccludesRegardlessOfAppOrTransparency() {
        for (type in listOf(1, 2, 3, 4, 5)) for (layer in listOf(1, 2)) {
            val s = state().let { it.copy(windows = it.windows + ManualDisplayWindow(9, type, layer, bounds)) }
            refusal(PerceptionFailure.CAPTURE_OCCLUDED) { ManualDisplayPolicy.masks(s) }
        }
    }
    @Test fun barRequiresSystemTypeKnownSystemUiAndDisplayEdgeAndRecordsExactIntersection() {
        val bar = ManualDisplayWindow(9, 3, 2, VisualRect(0, 0, 1272, 141), true)
        val s = state().let { it.copy(windows = it.windows + bar) }
        assertEquals(listOf(VisualRect(20, 30, 1200, 141)), ManualDisplayPolicy.masks(s))
        for (bad in listOf(bar.copy(type = 1), bar.copy(knownSystemUi = false),
            bar.copy(bounds = VisualRect(10, 40, 1200, 141))))
            refusal(PerceptionFailure.CAPTURE_OCCLUDED) { ManualDisplayPolicy.masks(s.copy(windows = listOf(bad))) }
        val a = Attempt(); a.port.evidence = s
        val p = Payload(); a.startDisplay(); a.port.display(p); a.port.probe(true)
        assertEquals(ManualDisplayPolicy.masks(s), a.masks); assertEquals(a.masks, p.maskRects)
        assertTrue(CaptureDiagnostics("example.app", 34, maskedRegions = a.masks).describe().contains("maskedRegions="))
    }
    @Test fun nonintersectingAndLowerWindowsDoNotProduceMasks() {
        val s = state().let { it.copy(windows = it.windows + listOf(
            ManualDisplayWindow(9, 4, 2, VisualRect(0, 0, 10, 10)), ManualDisplayWindow(10, 1, 0, display))) }
        assertTrue(ManualDisplayPolicy.masks(s).isEmpty())
    }
    @Test fun unsafeMetadataAtAnyReadDisposesAllResourcesWithoutPublishing() {
        for (phase in 0..3) {
            val a = Attempt(); val p = Payload()
            if (phase == 0) a.port.readFailure = PerceptionFailure.SAFETY_REJECTED
            a.transaction.start()
            if (phase == 0) { assertEquals(0, a.port.calls.size); continue }
            if (phase == 1) a.port.readFailure = PerceptionFailure.SAFETY_REJECTED
            a.port.probe(true)
            if (phase == 1) { assertEquals(1, a.port.calls.size); continue }
            if (phase == 2) a.port.readFailure = PerceptionFailure.SAFETY_REJECTED
            a.port.display(p)
            if (phase == 3) { a.port.readFailure = PerceptionFailure.SAFETY_REJECTED; a.port.probe(true) }
            assertEquals(PerceptionFailure.SAFETY_REJECTED, a.failure); assertNull(a.result)
            assertEquals(1, p.hardware.closes)
            if (phase == 3) { assertEquals(1, p.full.closes); assertEquals(1, p.image.closes) }
        }
    }
    @Test fun changedBoundsAfterPostProbeDiscardsTheAlreadyCroppedImage() {
        val a = Attempt(); val p = Payload(); a.startDisplay(); a.port.display(p)
        a.port.evidence = a.port.evidence.let { it.copy(permission = it.permission.copy(bounds = display)) }
        a.port.probe(true)
        assertEquals(PerceptionFailure.TARGET_CHANGED, a.failure); assertEquals(1, p.image.closes)
    }
    @Test fun duplicateDisplayCallbackCannotLeakOrDeliverTwice() {
        val a = Attempt(); a.startDisplay(); a.port.display(Payload())
        val extra = Payload(); a.port.display(extra); assertEquals(1, extra.hardware.closes); assertFalse(extra.copied)
        a.port.probe(true); assertEquals(1, a.deliveries)
    }
}
