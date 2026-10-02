package com.echoflow.v2

import com.echoflow.v2.model.*
import com.echoflow.v2.perception.*
import com.echoflow.v2.runtime.*
import org.junit.Assert.*
import org.junit.Test

/** Pure diagnostics/ownership only; no ScreenshotResult or real ML Kit/device evidence. */
class OcrDiagnosticsTest {
    private fun uniform(pixel: Int) = PixelHealthAnalyzer.measure(1272, 2800, "ARGB_8888", true) { _, _ -> pixel }

    @Test fun blackSamplesAreNearBlack() {
        val health = uniform(0xff000000.toInt())
        assertEquals(PixelHealth.NEAR_BLACK, health.pixelHealth)
        assertEquals(0.0, health.meanLuminance, 0.0)
        assertEquals(0.0, health.luminanceVariance, 0.0)
        assertEquals(1, health.approximateUniqueColorCount)
        assertEquals(1.0, health.opaquePixelFraction, 0.0)
    }
    @Test fun whiteSamplesAreNearWhite() {
        val health = uniform(0xffffffff.toInt())
        assertEquals(PixelHealth.NEAR_WHITE, health.pixelHealth)
        assertEquals(255.0, health.meanLuminance, 0.000001)
        assertEquals(255.0, health.meanRed, 0.0)
        assertEquals(0.0, health.luminanceVariance, 0.000001)
    }
    @Test fun uniformMidGrayIsLowVariance() {
        assertEquals(PixelHealth.LOW_VARIANCE, uniform(0xff808080.toInt()).pixelHealth)
    }
    @Test fun variedRgbSamplesHaveVarianceAndCoarseBuckets() {
        val health = PixelHealthAnalyzer.measure(32, 32, "ARGB_8888", false) { x, y ->
            0xff000000.toInt() or ((x * 8) shl 16) or ((y * 8) shl 8) or ((x + y) * 4)
        }
        assertEquals(PixelHealth.NORMAL_VARIANCE, health.pixelHealth)
        assertTrue(health.luminanceVariance > 0)
        assertTrue(health.luminanceMax > health.luminanceMin)
        assertTrue(health.approximateUniqueColorCount in 2..512)
        assertFalse(health.hasAlpha)
    }
    @Test fun fullyTransparentSamplesAreClassifiedBeforeRgb() {
        val health = uniform(0x00ffffff)
        assertEquals(PixelHealth.ALL_TRANSPARENT, health.pixelHealth)
        assertEquals(1.0, health.transparentPixelFraction, 0.0)
        assertEquals(0.0, health.opaquePixelFraction, 0.0)
    }
    @Test fun mixedAlphaFractionsDoNotCountSemiTransparentAsOpaque() {
        val pixels = intArrayOf(0x00abcdef, 0x80abcdef.toInt(), 0xffabcdef.toInt(), 0xff123456.toInt())
        val health = PixelHealthAnalyzer.measure(4, 1, "ARGB_8888", true) { x, _ -> pixels[x] }
        assertEquals(.25, health.transparentPixelFraction, 0.0)
        assertEquals(.5, health.opaquePixelFraction, 0.0)
        assertEquals(4, health.sampledPixelCount)
    }
    @Test fun samplingIsBoundedAndIncludesImageEdges() {
        val positions = mutableSetOf<Pair<Int, Int>>()
        val health = PixelHealthAnalyzer.measure(1272, 2800, "ARGB_8888", true) { x, y ->
            assertTrue(x in 0 until 1272); assertTrue(y in 0 until 2800)
            positions.add(x to y); 0xff000000.toInt()
        }
        assertEquals(1024, health.sampledPixelCount)
        assertEquals(1024, positions.size)
        assertTrue(positions.contains(0 to 0)); assertTrue(positions.contains(1271 to 2799))
    }
    @Test fun singlePixelSamplingDoesNotDivideByZero() {
        var calls = 0
        val health = PixelHealthAnalyzer.measure(1, 1, "ARGB_8888", true) { x, y ->
            assertEquals(0, x); assertEquals(0, y); calls++; 0xff123456.toInt()
        }
        assertEquals(1, calls); assertEquals(1, health.sampledPixelCount)
    }
    @Test fun emptyProcessedOcrRequestsExactlyOneFallbackDecision() {
        assertTrue(OriginalOcrFallbackPolicy.shouldAttempt(0, false))
        assertFalse(OriginalOcrFallbackPolicy.shouldAttempt(0, true))
        assertFalse(OriginalOcrFallbackPolicy.shouldAttempt(0, false, cancelled = true))
    }
    @Test fun successfulOrUncompletedProcessedOcrDoesNotFallback() {
        assertFalse(OriginalOcrFallbackPolicy.shouldAttempt(1, false))
        assertFalse(OriginalOcrFallbackPolicy.shouldAttempt(null, false))
    }
    @Test fun everyLineIsAccountedForByARejectionOrAcceptance() {
        val lines = sequenceOf(OcrLine(" ", null), OcrLine("no box", null),
            OcrLine("inverted", VisualRect(30, 10, 20, 20)), OcrLine("empty", VisualRect(20, 10, 20, 20)),
            OcrLine("outside", VisualRect(110, 10, 120, 20)), OcrLine("valid", VisualRect(10, 10, 20, 20)))
        val counts = VisualGraphBuilder.build(lines, ImageGeometry(100, 100, 100, 100)).rejectionCounts
        assertEquals(OcrRejectionCounts(6, 1, 1, 1, 2, 1), counts)
        assertEquals(counts.inputLineCount, counts.accountedLineCount)
    }
    @Test fun elementLimitIsAccountedAsOtherRejections() {
        val lines = (0..249).asSequence().map { OcrLine("row", VisualRect(0, it, 10, it + 1)) }
        val built = VisualGraphBuilder.build(lines, ImageGeometry(100, 1000, 100, 1000))
        assertEquals(200, built.rejectionCounts.acceptedLineCount)
        assertEquals(50, built.rejectionCounts.rejectedOtherCount)
        assertEquals(250, built.rejectionCounts.accountedLineCount)
    }
    @Test fun diagnosticFormattingContainsOnlyAggregatesAndSeparateFallbackTiming() {
        val health = uniform(0xff123456.toInt())
        val diagnostics = OcrDiagnostics(capturePixelHealth = health, processedPixelHealth = health,
            processedWidth = 818, processedHeight = 1800, scaleX = 818.0 / 1272, scaleY = 1800.0 / 2800,
            primaryRaw = RawOcrCounts(0, 0, 0, 0), originalFallbackAttempted = true,
            originalFallbackOcrMs = 123, originalRaw = RawOcrCounts(12, 2, 3, 4),
            diagnosticReason = OcrDiagnosticReason.PREPROCESSING_LOST_TEXT)
        val text = diagnostics.describe()
        assertTrue(text.contains("rawLineCount=0")); assertTrue(text.contains("originalRawLineCount=3"))
        assertTrue(text.contains("processedImage=818×1800")); assertTrue(text.contains("rotationDegrees=0"))
        assertTrue(text.contains("originalFallbackOcrMs=123")); assertTrue(text.contains("PREPROCESSING_LOST_TEXT"))
        assertFalse(text.contains("ff123456")); assertFalse(text.contains("[B@"))
        assertFalse(text.contains("base64")); assertFalse(text.contains("data:image"))
    }
    @Test fun previewReplacementAndClearReleaseEachPreviousOwner() {
        val slot = MemoryPreviewSlot<Resource>()
        val first = Resource(); val second = Resource()
        slot.replace(first); slot.replace(first)
        assertEquals(0, first.closes)
        slot.replace(second); assertEquals(1, first.closes)
        slot.clear(); slot.clear(); assertEquals(1, second.closes)
        assertNull(slot.read { it })
    }
    @Test fun takingPreviewTransfersOwnershipWithoutRecyclingIt() {
        val slot = MemoryPreviewSlot<Resource>(); val resource = Resource()
        slot.replace(resource); assertSame(resource, slot.take())
        slot.close(); assertEquals(0, resource.closes)
        resource.close(); assertEquals(1, resource.closes)
    }
    @Test fun closingPreviewSlotRecyclesLateGenerationArrivals() {
        val slot = MemoryPreviewSlot<Resource>(); val resource = Resource(); val late = Resource()
        slot.replace(resource); slot.close(); slot.close(); slot.replace(late)
        assertEquals(1, resource.closes); assertEquals(1, late.closes); assertNull(slot.take())
    }
    @Test fun previewPolicyRejectsEveryPrivacyTransportAndCancellationFailure() {
        val allowed = setOf(PerceptionFailure.EMPTY_RESULT, PerceptionFailure.OCR_FAILED, PerceptionFailure.PREPROCESS_FAILED)
        PerceptionFailure.entries.forEach {
            assertEquals(it.name, it in allowed, BenchmarkPreviewPolicy.mayRetain(VisualPerceptionResult.Failure(it, "")))
        }
    }
    @Test fun runtimeDestructionCancelsAndIgnoresLateResults() {
        var callback: ((VisualPerceptionResult) -> Unit)? = null
        var cancels = 0
        val runtime = VisualPerceptionRuntime().also { it.port = object : VisualPerceptionPort {
            override fun captureOnce(targetPackage: String, completion: (VisualPerceptionResult) -> Unit) { callback = completion }
            override fun cancel() { cancels++ }
        } }
        runtime.captureOnce("org.example.app"); runtime.close()
        callback!!(VisualPerceptionResult.Failure(PerceptionFailure.EMPTY_RESULT, "late"))
        assertEquals(1, cancels); assertNull(runtime.lastResult()); assertFalse(runtime.isProcessing())
        assertFalse(runtime.captureOnce("org.example.app"))
    }
    private class Resource : AutoCloseable {
        var closes = 0
        override fun close() { closes++ }
    }
}
