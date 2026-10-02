package com.echoflow.v2

import com.echoflow.v2.model.FinalFrameReason
import com.echoflow.v2.perception.*
import org.junit.Assert.*
import org.junit.Test

/** Pure sampling/policy only; no Android screenshot, OCR, timer or physical success claims. */
class VisualStabilityWatcherTest {
    private fun gray(value: Int, width: Int = 10, height: Int = 10) =
        FrameSignature.fromPixels(width, height) { _, _ -> rgb(value, value, value) }
    private fun rgb(r: Int, g: Int, b: Int) = 0xff000000.toInt() or (r shl 16) or (g shl 8) or b

    @Test fun identicalFramesHaveZeroDifferenceAndNeedTwoTransitions() {
        val watcher = VisualStabilityWatcher(); val frame = gray(100)
        assertEquals(0.0, frame.difference(frame)!!, 0.0)
        assertEquals(StabilityDecision.WAIT, watcher.observe(frame, 10))
        assertEquals(StabilityDecision.WAIT, watcher.observe(frame, 260))
        assertEquals(StabilityDecision.USE_STABLE, watcher.observe(frame, 510))
        assertEquals(3, watcher.diagnostics().stabilitySampleCount)
        assertEquals(2, watcher.diagnostics().stableTransitionCount)
        assertTrue(watcher.diagnostics().stabilityReached)
    }
    @Test fun verySmallChangesCountAsStable() {
        val watcher = VisualStabilityWatcher()
        watcher.observe(gray(100), 0)
        assertEquals(StabilityDecision.WAIT, watcher.observe(gray(102), 250))
        assertEquals(1, watcher.diagnostics().stableTransitionCount)
        assertEquals(StabilityDecision.USE_STABLE, watcher.observe(gray(104), 500))
        assertEquals(2.0 / 255, watcher.diagnostics().lastFrameDiff!!, 1e-12)
    }
    @Test fun largeChangeResetsConsecutiveCount() {
        val watcher = VisualStabilityWatcher()
        watcher.observe(gray(0), 0); watcher.observe(gray(0), 250)
        assertEquals(1, watcher.diagnostics().stableTransitionCount)
        assertEquals(StabilityDecision.WAIT, watcher.observe(gray(255), 500))
        assertEquals(0, watcher.diagnostics().stableTransitionCount)
        assertEquals(1.0, watcher.diagnostics().lastFrameDiff!!, 0.0)
    }
    @Test fun changingChangingStableStableFinishesAtCorrectFrame() {
        val watcher = VisualStabilityWatcher()
        assertEquals(StabilityDecision.WAIT, watcher.observe(gray(0), 0))
        assertEquals(StabilityDecision.WAIT, watcher.observe(gray(100), 250))
        assertEquals(StabilityDecision.WAIT, watcher.observe(gray(200), 500))
        assertEquals(StabilityDecision.WAIT, watcher.observe(gray(200), 750))
        assertEquals(StabilityDecision.USE_STABLE, watcher.observe(gray(200), 1000))
        assertEquals(5, watcher.diagnostics().stabilitySampleCount)
    }
    @Test fun deadlineSelectsLatestFrameWithoutDemandingAnotherCapture() {
        val watcher = VisualStabilityWatcher()
        watcher.observe(gray(0), 0); watcher.observe(gray(100), 4900)
        assertEquals(StabilityDecision.WAIT, watcher.deadline(4999))
        assertEquals(StabilityDecision.USE_LATEST_ON_TIMEOUT, watcher.deadline(5000))
        val diagnostics = watcher.diagnostics()
        assertFalse(diagnostics.stabilityReached); assertTrue(diagnostics.stabilityTimeout)
        assertEquals(2, diagnostics.stabilitySampleCount)
        assertEquals(5000L, diagnostics.stabilityWaitMs)
        assertEquals(FinalFrameReason.LATEST_ON_TIMEOUT, diagnostics.finalFrameReason)
    }
    @Test fun completedSampleAtDeadlineUsesTimeoutPolicy() {
        val watcher = VisualStabilityWatcher()
        watcher.observe(gray(0), 10); watcher.observe(gray(0), 4990)
        assertEquals(StabilityDecision.USE_LATEST_ON_TIMEOUT, watcher.observe(gray(0), 5000))
        assertTrue(watcher.diagnostics().stabilityTimeout)
    }
    @Test fun deadlineWithoutValidFrameDoesNotAuthorizeOcr() {
        assertEquals(StabilityDecision.WAIT, VisualStabilityWatcher().deadline(5000))
    }
    @Test fun localizedAnimatedNoiseIsTolerated() {
        val baseline = gray(0)
        val animated = FrameSignature.fromPixels(10, 10) { x, y -> if (x == 0 && y == 0) rgb(255, 255, 255) else rgb(0, 0, 0) }
        assertEquals(.01, baseline.difference(animated)!!, 1e-12)
        val watcher = VisualStabilityWatcher()
        watcher.observe(baseline, 0); watcher.observe(animated, 250)
        assertEquals(StabilityDecision.USE_STABLE, watcher.observe(baseline, 500))
    }
    @Test fun thresholdBoundaryIsStrictAndDeterministic() {
        val baseline = gray(0)
        val boundary = FrameSignature.fromPixels(10, 10) { x, y -> if (y == 0 && x < 3) rgb(255, 255, 255) else rgb(0, 0, 0) }
        assertEquals(VisualStabilityWatcher.STABLE_DIFF_THRESHOLD, baseline.difference(boundary)!!, 1e-12)
        val watcher = VisualStabilityWatcher()
        watcher.observe(baseline, 0); watcher.observe(boundary, 250)
        assertEquals(0, watcher.diagnostics().stableTransitionCount)
        assertEquals(StabilityDecision.WAIT, watcher.observe(baseline, 500))
        assertEquals(0, watcher.diagnostics().stableTransitionCount)
    }
    @Test fun diagnosticCounterWaitAndExtremaAreDeterministic() {
        val watcher = VisualStabilityWatcher()
        watcher.observe(gray(0), 12); watcher.observe(gray(255), 280); watcher.observe(gray(254), 600)
        val diagnostics = watcher.diagnostics()
        assertEquals(3, diagnostics.stabilitySampleCount); assertEquals(600L, diagnostics.stabilityWaitMs)
        assertEquals(1.0 / 255, diagnostics.minFrameDiff!!, 1e-12)
        assertEquals(1.0, diagnostics.maxFrameDiff!!, 0.0)
        assertEquals(VisualStabilityWatcher.SAMPLE_INTERVAL_MS, diagnostics.sampleIntervalMs)
        assertEquals(VisualStabilityWatcher.REQUIRED_STABLE_TRANSITIONS, diagnostics.requiredStableTransitions)
        assertEquals(VisualStabilityWatcher.STABLE_DIFF_THRESHOLD, diagnostics.stableDiffThreshold, 0.0)
    }
    @Test fun cancellationPreventsEveryLateOcrDecision() {
        val watcher = VisualStabilityWatcher()
        watcher.observe(gray(100), 0); watcher.observe(gray(100), 250); watcher.cancel()
        assertEquals(StabilityDecision.CANCELLED, watcher.observe(gray(100), 500))
        assertEquals(StabilityDecision.CANCELLED, watcher.deadline(5000))
        assertEquals(2, watcher.diagnostics().stabilitySampleCount)
        assertFalse(watcher.diagnostics().stabilityReached)
        assertEquals(FinalFrameReason.CANCELLED, watcher.diagnostics().finalFrameReason)
    }
    @Test fun terminalDecisionDoesNotAcceptExtraSamples() {
        val watcher = VisualStabilityWatcher(); val frame = gray(100)
        watcher.observe(frame, 0); watcher.observe(frame, 250); watcher.observe(frame, 500)
        assertEquals(StabilityDecision.USE_STABLE, watcher.observe(gray(255), 750))
        assertEquals(3, watcher.diagnostics().stabilitySampleCount)
    }
    @Test fun portraitSignatureHasExpectedAspectRatioAndBoundedSampling() {
        var reads = 0
        val signature = FrameSignature.fromPixels(1272, 2800) { x, y ->
            assertTrue(x in 0 until 1272); assertTrue(y in 0 until 2800); reads++; rgb(0, 0, 0)
        }
        assertEquals(64, signature.width); assertEquals(141, signature.height)
        assertEquals(64 * 141, reads)
    }
    @Test fun signaturesAreBoundedForVeryTallAndVeryWideWindows() {
        val tall = FrameSignature.fromPixels(1, 100000) { _, _ -> 0 }
        val wide = FrameSignature.fromPixels(100000, 1) { _, _ -> 0 }
        assertEquals(1, tall.width); assertEquals(256, tall.height)
        assertEquals(64, wide.width); assertEquals(1, wide.height)
    }
    @Test fun signatureLuminanceUsesUnsignedBytesAndRgbWeights() {
        val black = gray(0, 1, 1); val white = gray(255, 1, 1)
        assertEquals(1.0, black.difference(white)!!, 0.0)
        assertEquals(1.0, white.difference(black)!!, 0.0)
        val red = FrameSignature.fromPixels(1, 1) { _, _ -> rgb(255, 0, 0) }
        assertEquals(54.0 / 255, black.difference(red)!!, 1e-12)
    }
    @Test fun signatureGeometryMismatchResetsInsteadOfGuessing() {
        val watcher = VisualStabilityWatcher(); val first = gray(0, 10, 10); val changed = gray(0, 10, 11)
        assertNull(first.difference(changed))
        watcher.observe(first, 0); watcher.observe(first, 250)
        assertEquals(StabilityDecision.WAIT, watcher.observe(changed, 500))
        assertEquals(0, watcher.diagnostics().stableTransitionCount)
    }
    @Test fun diagnosticsDoNotExposeSignatureBytes() {
        val watcher = VisualStabilityWatcher(); watcher.observe(gray(123), 12)
        val description = watcher.diagnostics().describe()
        assertTrue(description.contains("stabilitySampleCount=1")); assertTrue(description.contains("lastFrameDiff=NOT_COMPARED"))
        assertFalse(description.contains("[B@")); assertFalse(description.contains("data:image"))
    }
    @Test(expected = IllegalArgumentException::class) fun invalidSignatureDimensionsAreRejected() {
        FrameSignature.fromPixels(0, 10) { _, _ -> 0 }
    }
    @Test(expected = IllegalArgumentException::class) fun backwardsMonotonicWaitIsRejected() {
        val watcher = VisualStabilityWatcher(); watcher.observe(gray(0), 10); watcher.observe(gray(0), 9)
    }
}
