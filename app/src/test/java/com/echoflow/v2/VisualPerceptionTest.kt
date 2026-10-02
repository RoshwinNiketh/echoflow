package com.echoflow.v2

import android.accessibilityservice.AccessibilityService
import com.echoflow.v2.model.*
import com.echoflow.v2.perception.*
import com.echoflow.v2.runtime.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

/** Pure logic only: these tests provide no device screenshot/OCR/performance evidence. */
class VisualPerceptionTest {
    private val identity = ImageGeometry(1200, 2400, 1200, 2400)
    private fun line(text: String, x: Int, y: Int) = OcrLine(text, VisualRect(x, y, x + 20, y + 10))

    @Test fun processedToOriginalExample() {
        assertEquals(VisualRect(100, 200, 500, 400),
            ImageGeometry(1200, 2400, 600, 1200).toOriginal(VisualRect(50, 100, 250, 200)))
    }
    @Test fun mappingUsesActualRoundedDimensionsAndEnclosesText() {
        val g = ImageGeometry.forScreen(1272, 2800)
        assertEquals(818, g.processedWidth); assertEquals(1800, g.processedHeight)
        assertEquals(818.0 / 1272, g.scaleX, 0.000001)
        assertEquals(1800.0 / 2800, g.scaleY, 0.000001)
        val r = g.toOriginal(VisualRect(1, 1, 817, 1799))
        assertTrue(r.left <= 1 / g.scaleX); assertTrue(r.right >= 817 / g.scaleX)
        assertTrue(r.top <= 1 / g.scaleY); assertTrue(r.bottom >= 1799 / g.scaleY)
    }
    @Test fun smallImagesAreNotUpscaled() {
        assertEquals(ImageGeometry(400, 800, 400, 800), ImageGeometry.forScreen(400, 800))
        assertEquals(ImageGeometry(1800, 900, 1800, 900), ImageGeometry.forScreen(1800, 900))
    }
    @Test fun landscapeAspectRatioIsPreserved() {
        assertEquals(ImageGeometry(2400, 1200, 1800, 900), ImageGeometry.forScreen(2400, 1200))
    }
    @Test fun normalizedBounds() {
        assertEquals(NormalizedRect(.25f, .25f, .5f, .5f), VisualRect(300, 600, 600, 1200).normalized(1200, 2400))
        val r = VisualRect(-20, -10, 9999, 9999).normalized(1200, 2400)
        assertEquals(NormalizedRect(0f, 0f, 1f, 1f), r)
        assertTrue(listOf(r.left, r.top, r.right, r.bottom).all { it in 0f..1f })
    }
    @Test fun clampNegativeAndOversizedCoordinates() {
        val r = VisualRect(-30, -40, 2000, 3000)
        assertEquals(VisualRect(0, 0, 1200, 2400), r.clamp(1200, 2400))
        assertEquals(VisualRect(0, 0, 1200, 2400), ImageGeometry(1200, 2400, 600, 1200).toOriginal(r))
        assertTrue(identity.toOriginal(VisualRect(-40, 20, -10, 40)).isEmpty)
    }
    @Test fun rectangleUtilitiesUseHalfOpenBounds() {
        val r = VisualRect(10, 20, 30, 60)
        assertEquals(20, r.width); assertEquals(40, r.height)
        assertEquals(20f, r.centerX, 0f); assertEquals(40f, r.centerY, 0f)
        assertTrue(r.contains(10f, 20f)); assertTrue(r.contains(29.9f, 59.9f))
        assertFalse(r.contains(30f, 40f)); assertFalse(r.contains(20f, 60f))
        assertFalse(VisualRect(10, 20, 10, 20).contains(10f, 20f))
    }
    @Test fun extremeCoordinatesDoNotOverflowGeometryUtilities() {
        val r = VisualRect(Int.MIN_VALUE, Int.MIN_VALUE, Int.MAX_VALUE, Int.MAX_VALUE)
        assertEquals(Int.MAX_VALUE, r.width); assertEquals(Int.MAX_VALUE, r.height)
        assertEquals(-.5f, r.centerX, 0f); assertEquals(-.5f, r.centerY, 0f)
    }
    @Test fun sortsByTopThenLeftAndAssignsSequentialIds() {
        val lines = listOf(line("Right", 300, 100), line("Bottom", 10, 200), line("Top", 500, 10), line("Left", 20, 100))
        val graph = VisualGraphBuilder.build(lines.asSequence(), identity)
        assertEquals(listOf("Top", "Left", "Right", "Bottom"), graph.elements.map { it.text })
        assertEquals(listOf(0, 1, 2, 3), graph.elements.map { it.id })
        assertEquals(graph, VisualGraphBuilder.build(lines.reversed().asSequence(), identity))
    }
    @Test fun exactGeometryTiesHaveDeterministicTextOrder() {
        val lines = listOf(line("Z", 20, 100), line("A", 20, 100))
        assertEquals(listOf("A", "Z"), VisualGraphBuilder.build(lines.asSequence(), identity).elements.map { it.text })
        assertEquals(VisualGraphBuilder.build(lines.asSequence(), identity),
            VisualGraphBuilder.build(lines.reversed().asSequence(), identity))
    }
    @Test fun rejectsBlankNullEmptyInvertedAndOffscreenBounds() {
        val lines = sequenceOf(line("  \n\t", 20, 100), OcrLine("null", null),
            OcrLine("empty", VisualRect(20, 100, 20, 110)), OcrLine("inverted", VisualRect(30, 100, 20, 110)),
            line("outside", 1500, 100), line(" valid ", 20, 100))
        assertEquals(listOf("valid"), VisualGraphBuilder.build(lines, identity).elements.map { it.text })
    }
    @Test fun boundsTextByCodePointsWithoutBreakingUnicode() {
        val text = "🙂".repeat(161)
        val bounded = VisualGraphBuilder.boundedText(" $text ")!!
        assertEquals(160, bounded.codePointCount(0, bounded.length))
        assertEquals("🙂".repeat(160), bounded)
        assertEquals("Café हिन्दी", VisualGraphBuilder.boundedText("  Café हिन्दी  "))
        assertEquals("x".repeat(160), VisualGraphBuilder.boundedText("x".repeat(300)))
        assertNull(VisualGraphBuilder.boundedText(" \n "))
    }
    @Test fun capsGraphDeterministicallyAndCountsTruncation() {
        val lines = (0..249).map { line("row $it", 20, it * 5) }
        val result = VisualGraphBuilder.build(lines.reversed().asSequence(), identity)
        assertEquals(200, result.elements.size); assertEquals(50, result.truncatedElements)
        assertEquals("row 0", result.elements.first().text); assertEquals("row 199", result.elements.last().text)
        assertEquals((0..199).toList(), result.elements.map { it.id })
        assertEquals(result, VisualGraphBuilder.build(lines.asSequence(), identity))
    }
    @Test fun graphCompactJsonRoundTrips() {
        val elements = VisualGraphBuilder.build(sequenceOf(line("Café \"Label\" 🙂", 20, 100)), identity)
        val graph = VisualUiGraph(capturedAtEpochMs = 123, targetPackage = "org.example.app", screenWidth = 1200,
            screenHeight = 2400, processedWidth = 1200, processedHeight = 2400, scaleX = 1.0, scaleY = 1.0,
            elements = elements.elements, timings = PerceptionTimings(1, 2, 3, 4, 12))
        val json = graph.compactJson()
        assertFalse(json.contains('\n')); assertTrue(json.contains("\"schemaVersion\":1"))
        assertEquals(graph, Json.decodeFromString<VisualUiGraph>(json))
        assertEquals(graph, Json.decodeFromString<VisualUiGraph>(Json.encodeToString(graph)))
    }
    @Test fun resultFailuresRemainDistinguishable() {
        val failures = PerceptionFailure.entries.map { VisualPerceptionResult.Failure(it, "bounded diagnostic") }
        assertEquals(PerceptionFailure.entries.size, failures.toSet().size)
        assertNotEquals(PerceptionFailure.SCREENSHOT_NO_ACCESS, PerceptionFailure.SCREENSHOT_SECURE_WINDOW)
        assertNull(failures.first().timings)
    }
    @Test fun mapsAllPlatformScreenshotCodesAndUnknownCode() {
        val expected = mapOf(
            AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR to PerceptionFailure.SCREENSHOT_INTERNAL_ERROR,
            AccessibilityService.ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS to PerceptionFailure.SCREENSHOT_NO_ACCESS,
            AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT to PerceptionFailure.SCREENSHOT_INTERVAL_TOO_SHORT,
            AccessibilityService.ERROR_TAKE_SCREENSHOT_INVALID_DISPLAY to PerceptionFailure.SCREENSHOT_INVALID_DISPLAY,
            AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW to PerceptionFailure.SCREENSHOT_SECURE_WINDOW,
            AccessibilityService.ERROR_TAKE_SCREENSHOT_INVALID_WINDOW to PerceptionFailure.SCREENSHOT_INVALID_WINDOW)
        expected.forEach { (code, reason) -> assertEquals(reason, ServiceVisualPerception.screenshotFailure(code)) }
        assertEquals(PerceptionFailure.SCREENSHOT_UNKNOWN_ERROR, ServiceVisualPerception.screenshotFailure(-42))
    }
    @Test fun disconnectedRuntimeExplainsFailure() {
        val runtime = VisualPerceptionRuntime()
        assertFalse(runtime.captureOnce("org.example.app"))
        assertEquals(PerceptionFailure.SERVICE_NOT_CONNECTED, (runtime.lastResult() as VisualPerceptionResult.Failure).reason)
        assertTrue(runtime.describe().contains("Enable EchoFlow accessibility first"))
    }
    @Test fun runtimeCoalescesRequestsAndIgnoresLateLaunchFailureCallback() {
        val port = FakePort()
        val runtime = VisualPerceptionRuntime().also { it.port = port }
        assertTrue(runtime.captureOnce("org.example.app")); assertTrue(runtime.isProcessing())
        assertFalse(runtime.captureOnce("org.example.other")); assertEquals(1, port.calls)
        val stale = port.callback!!
        runtime.cancelLaunch(); assertTrue(port.cancelled); assertFalse(runtime.isProcessing())
        assertTrue(runtime.captureOnce("org.example.other"))
        stale(VisualPerceptionResult.Failure(PerceptionFailure.EMPTY_RESULT, "stale"))
        assertTrue(runtime.isProcessing()); assertNull(runtime.lastResult())
        port.callback!!(VisualPerceptionResult.Failure(PerceptionFailure.OCR_FAILED, "fresh"))
        assertFalse(runtime.isProcessing())
        assertEquals(PerceptionFailure.OCR_FAILED, (runtime.lastResult() as VisualPerceptionResult.Failure).reason)
    }
    @Test fun diagnosticCapsDisplayedElementsWithoutLosingGraphOrJson() {
        val port = FakePort()
        val runtime = VisualPerceptionRuntime().also { it.port = port }
        runtime.captureOnce("org.example.app")
        val built = VisualGraphBuilder.build((0..49).asSequence().map { line("row $it", 20, it * 5) }, identity)
        val graph = VisualUiGraph(capturedAtEpochMs = 1, targetPackage = "org.example.app", screenWidth = 1200,
            screenHeight = 2400, processedWidth = 1200, processedHeight = 2400, scaleX = 1.0, scaleY = 1.0,
            elements = built.elements, timings = PerceptionTimings(5, 10, 20, 5, 40))
        port.callback!!(VisualPerceptionResult.Success(graph))
        val display = runtime.describe()
        assertTrue(display.contains("#39 ")); assertFalse(display.contains("#40 "))
        assertTrue(display.contains("capture=5ms")); assertTrue(display.contains("total=40ms"))
        assertEquals(50, (runtime.lastResult() as VisualPerceptionResult.Success).graph.elements.size)
        assertTrue(graph.compactJson().contains("row 49"))
    }
    @Test(expected = IllegalArgumentException::class) fun rejectsInvalidImageDimensions() {
        ImageGeometry.forScreen(0, 100)
    }

    private class FakePort : VisualPerceptionPort {
        var callback: ((VisualPerceptionResult) -> Unit)? = null
        var calls = 0
        var cancelled = false
        override fun captureOnce(targetPackage: String, callback: (VisualPerceptionResult) -> Unit) {
            calls++; this.callback = callback
        }
        override fun cancel() { cancelled = true }
    }
}
