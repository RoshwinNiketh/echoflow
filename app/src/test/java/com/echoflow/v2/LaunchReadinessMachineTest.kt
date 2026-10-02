package com.echoflow.v2

import com.echoflow.v2.model.*
import com.echoflow.v2.perception.*
import org.junit.Assert.*
import org.junit.Test

/** Pure generation/race policy only. Not Android window, screenshot or physical OCR evidence. */
class LaunchReadinessMachineTest {
    private val pkg = "org.example.target"
    private val bounds = VisualRect(0, 0, 100, 200)
    private fun permission(id: Int) = CapturePermission(id, bounds, bounds, CaptureMode.WINDOW_API_34_PLUS)
    private fun machine() = LaunchReadinessMachine(pkg, 123)
    private fun gray(value: Int) = FrameSignature.fromPixels(10, 10) { _, _ ->
        0xff000000.toInt() or (value shl 16) or (value shl 8) or value
    }
    private fun sample(machine: LaunchReadinessMachine, at: Long, value: Int = 100): Pair<CaptureAssociation, StabilityDecision?> {
        val request = machine.requestCapture(at)!!
        return request to machine.observe(request, gray(value), at)
    }
    private fun provisional(machine: LaunchReadinessMachine) {
        machine.bind(pkg, permission(10), 0)
        sample(machine, 0); sample(machine, 350)
        assertEquals(StabilityDecision.PROVISIONAL, sample(machine, 700).second)
    }

    @Test fun firstTargetWindowEstablishesGenerationOne() {
        val machine = machine()
        assertEquals(BindingChange.FIRST_BOUND, machine.bind(pkg, permission(10), 200))
        assertEquals(1L, machine.generation)
        assertEquals(200L, machine.diagnostics().firstTargetWindowAtMs)
        assertEquals(StartupState.STARTUP_SETTLING, machine.diagnostics().startupState)
    }
    @Test fun samePackageReplacementIncrementsGenerationAndResetsBaseline() {
        val machine = machine(); machine.bind(pkg, permission(10), 0)
        sample(machine, 0); sample(machine, 350)
        assertEquals(1, machine.stability().stableTransitionCount)
        assertEquals(BindingChange.REBOUND, machine.bind(pkg, permission(11), 400))
        assertEquals(2L, machine.generation); assertNull(machine.failure)
        assertEquals(0, machine.stability().stableTransitionCount)
        assertEquals(0, machine.stability().stabilitySampleCount)
        assertEquals(10, machine.diagnostics().previousWindowId); assertEquals(11, machine.diagnostics().currentWindowId)
        assertEquals(1, machine.diagnostics().targetWindowRebindCount)
        assertEquals(StabilityDecision.WAIT, sample(machine, 450).second)
        assertNull(machine.stability().lastFrameDiff)
    }
    @Test fun replacementDuringProvisionalClearsConfirmationAndContinues() {
        val machine = machine(); provisional(machine)
        machine.bind(pkg, permission(11), 800)
        assertEquals(StartupState.STARTUP_SETTLING, machine.diagnostics().startupState)
        assertNull(machine.diagnostics().provisionalStableAtMs)
        assertFalse(machine.stability().stabilityReached)
        assertEquals(StabilityDecision.WAIT, sample(machine, 900).second)
    }
    @Test fun foreignPackageTakeoverFailsInsteadOfRebinding() {
        val machine = machine(); machine.bind(pkg, permission(10), 0)
        assertEquals(BindingChange.REJECTED, machine.bind("org.example.foreign", permission(11), 200))
        assertEquals(PerceptionFailure.TARGET_FOREGROUND_LOST, machine.failure)
        assertEquals(1L, machine.generation); assertEquals(StartupState.FAILED, machine.diagnostics().startupState)
        assertNull(machine.requestCapture(350))
    }
    @Test fun oldGenerationCallbackIsDiscardedWithoutFailingRun() {
        val machine = machine(); machine.bind(pkg, permission(10), 0)
        val old = machine.requestCapture(10)!!
        machine.bind(pkg, permission(11), 200)
        assertNull(machine.observe(old, gray(100), 250))
        assertEquals(1, machine.diagnostics().staleCaptureCallbackCount)
        assertNull(machine.failure); assertTrue(machine.watching)
        assertEquals(0, machine.stability().stabilitySampleCount)
    }
    @Test fun invalidWindowRecoversToNewSamePackageWindow() {
        val machine = machine(); machine.bind(pkg, permission(10), 0)
        val old = machine.requestCapture(10)!!
        assertTrue(machine.invalidWindow(old, 200))
        assertNull(machine.permission)
        assertEquals(BindingChange.REBOUND, machine.bind(pkg, permission(11), 400))
        assertEquals(2L, machine.generation); assertNull(machine.failure)
        assertEquals(1, machine.diagnostics().invalidWindowRecoveryCount)
    }
    @Test fun staleInvalidWindowErrorDoesNotInvalidateNewBinding() {
        val machine = machine(); machine.bind(pkg, permission(10), 0)
        val old = machine.requestCapture(10)!!; machine.bind(pkg, permission(11), 200)
        assertFalse(machine.invalidWindow(old, 250))
        assertEquals(11, machine.permission!!.windowId)
        assertEquals(0, machine.diagnostics().invalidWindowRecoveryCount)
        assertEquals(1, machine.diagnostics().staleCaptureCallbackCount)
    }
    @Test fun secureWindowFailureRemainsFatal() {
        val machine = machine(); machine.bind(pkg, permission(10), 0)
        val pending = machine.requestCapture(10)!!
        machine.fail(PerceptionFailure.SCREENSHOT_SECURE_WINDOW, 100)
        assertEquals(PerceptionFailure.SCREENSHOT_SECURE_WINDOW, machine.failure)
        assertFalse(machine.currentRequest(pending)); assertFalse(machine.watching)
        assertFalse(machine.beginOcr(pending, 200))
    }
    @Test fun twoStableTransitionsAreProvisionalAndCannotStartOcr() {
        val machine = machine(); provisional(machine)
        assertEquals(StartupState.PROVISIONAL_STABLE, machine.diagnostics().startupState)
        assertFalse(machine.stability().stabilityReached)
        val frame = machine.requestCapture(1050)!!
        assertEquals(StabilityDecision.PROVISIONAL, machine.observe(frame, gray(100), 1050))
        assertFalse(machine.beginOcr(frame, 1050))
        assertEquals(700L, machine.diagnostics().provisionalStableAtMs)
    }
    @Test fun confirmationCompletesOnlyOnAStableSampleAfterItsInterval() {
        val machine = machine(); provisional(machine)
        assertEquals(StabilityDecision.PROVISIONAL, sample(machine, 1400).second)
        val final = sample(machine, 1450)
        assertEquals(StabilityDecision.USE_STABLE, final.second)
        assertEquals(StartupState.FINAL_STABLE, machine.diagnostics().startupState)
        assertTrue(machine.beginOcr(final.first, 1450))
        assertEquals(StartupState.FINALIZING, machine.diagnostics().startupState)
    }
    @Test fun meaningfulConfirmationChangeResetsWatching() {
        val machine = machine(); provisional(machine)
        assertEquals(StabilityDecision.WAIT, sample(machine, 1050, value = 255).second)
        assertEquals(StartupState.WATCHING_STABILITY, machine.diagnostics().startupState)
        assertEquals(0, machine.stability().stableTransitionCount)
        assertNull(machine.diagnostics().provisionalStableAtMs)
        sample(machine, 1400, value = 255)
        assertEquals(StabilityDecision.PROVISIONAL, sample(machine, 1750, value = 255).second)
        assertEquals(2, machine.diagnostics().provisionalStableCount)
    }
    @Test fun launchTimeoutCanUseLatestCurrentGenerationFrame() {
        val machine = machine(); machine.bind(pkg, permission(10), 100)
        val frame = sample(machine, 200)
        assertEquals(StabilityDecision.USE_LATEST_ON_TIMEOUT, machine.deadline(frame.first, 8000))
        assertTrue(machine.diagnostics().launchTimeout)
        assertEquals(FinalFrameReason.LATEST_ON_LAUNCH_TIMEOUT, machine.stability().finalFrameReason)
        assertTrue(machine.beginOcr(frame.first, 8000))
        assertEquals(1L, machine.diagnostics().finalFrameGeneration)
    }
    @Test fun timeoutCannotUsePreviousGenerationFrame() {
        val machine = machine(); machine.bind(pkg, permission(10), 100)
        val old = sample(machine, 200).first
        machine.bind(pkg, permission(11), 7900)
        assertNull(machine.deadline(old, 8000))
        assertEquals(PerceptionFailure.TARGET_WINDOW_TIMEOUT, machine.failure)
        assertFalse(machine.beginOcr(old, 8000))
    }
    @Test fun timeoutWithoutAnyValidFrameFails() {
        val machine = machine()
        assertNull(machine.deadline(null, 8000))
        assertEquals(PerceptionFailure.TARGET_WINDOW_TIMEOUT, machine.failure)
        assertTrue(machine.diagnostics().launchTimeout)
    }
    @Test fun cancellationRejectsPendingCallbacksAndOcr() {
        val machine = machine(); machine.bind(pkg, permission(10), 0)
        val pending = machine.requestCapture(10)!!
        machine.fail(PerceptionFailure.CANCELLED, 20)
        assertNull(machine.observe(pending, gray(100), 30))
        assertFalse(machine.beginOcr(pending, 40))
        assertEquals(StartupState.CANCELLED, machine.diagnostics().startupState)
    }
    @Test fun hotPathNeedsNoInitialChangeOrMandatoryEightSecondWait() {
        val machine = machine(); provisional(machine)
        sample(machine, 1050); sample(machine, 1400)
        val final = sample(machine, 1750)
        assertEquals(StabilityDecision.USE_STABLE, final.second)
        assertTrue(machine.beginOcr(final.first, 1750))
        assertFalse(machine.diagnostics().launchTimeout)
        assertEquals(0, machine.diagnostics().targetWindowRebindCount)
        assertTrue(machine.stability().stabilityReached)
    }
    @Test fun unchangedPermissionDoesNotResetEvidence() {
        val machine = machine(); machine.bind(pkg, permission(10), 0); sample(machine, 0)
        assertEquals(BindingChange.UNCHANGED, machine.bind(pkg, permission(10), 200))
        assertEquals(1, machine.stability().stabilitySampleCount); assertEquals(1L, machine.generation)
    }
    @Test fun geometryOrMaskChangeCreatesFreshGeneration() {
        val machine = machine(); machine.bind(pkg, permission(10), 0); sample(machine, 0)
        machine.bind(pkg, permission(10).copy(bounds = VisualRect(0, 20, 100, 200)), 100)
        assertEquals(2L, machine.generation); assertEquals(0, machine.stability().stabilitySampleCount)
    }
    @Test fun differentRunTokenSequenceOrIdentityIsRejected() {
        val machine = machine(); machine.bind(pkg, permission(10), 0)
        val first = machine.requestCapture(10)!!
        assertFalse(machine.currentRequest(first.copy(runToken = 124)))
        assertFalse(machine.currentRequest(first.copy(selectedWindowId = 11)))
        machine.requestCapture(360)
        assertFalse(machine.currentRequest(first))
    }
    @Test fun repeatedCallbackCannotManufactureStableTransitions() {
        val machine = machine(); machine.bind(pkg, permission(10), 0)
        val request = machine.requestCapture(10)!!
        machine.observe(request, gray(100), 10)
        assertNull(machine.observe(request, gray(100), 20))
        assertEquals(1, machine.stability().stabilitySampleCount)
        assertEquals(1, machine.diagnostics().staleCaptureCallbackCount)
    }
    @Test fun disappearingThenReappearingIdStillGetsFreshGeneration() {
        val machine = machine(); machine.bind(pkg, permission(10), 0); sample(machine, 0)
        machine.waitForTarget(100); machine.bind(pkg, permission(10), 200)
        assertEquals(2L, machine.generation); assertEquals(0, machine.stability().stabilitySampleCount)
    }
    @Test fun rebindDoesNotExtendAbsoluteLaunchDeadline() {
        val machine = machine(); machine.bind(pkg, permission(10), 7900)
        assertNull(machine.requestCapture(8000))
        assertNull(machine.deadline(null, 8000))
        assertEquals(PerceptionFailure.TARGET_WINDOW_TIMEOUT, machine.failure)
    }
    @Test fun idleCandidateIsValidWhileNextSameGenerationCaptureIsPending() {
        val machine = machine(); machine.bind(pkg, permission(10), 0)
        val latest = sample(machine, 0).first; val pending = machine.requestCapture(350)!!
        assertEquals(StabilityDecision.USE_LATEST_ON_TIMEOUT, machine.deadline(latest, 8000))
        assertTrue(machine.beginOcr(latest, 8000))
        assertNull(machine.observe(pending, gray(100), 8001))
        assertEquals(1, machine.diagnostics().staleCaptureCallbackCount)
    }
    @Test fun completionPreservesFinalStabilityMetrics() {
        val machine = machine(); provisional(machine)
        val final = sample(machine, 1450).first
        machine.beginOcr(final, 1450); machine.complete(true)
        assertEquals(StartupState.COMPLETED, machine.diagnostics().startupState)
        assertTrue(machine.stability().stabilityReached)
        assertEquals(FinalFrameReason.STABLE, machine.stability().finalFrameReason)
    }
    @Test fun deadlineOverridesConfirmationCompletingOnSameSample() {
        val machine = machine(); machine.bind(pkg, permission(10), 100)
        sample(machine, 200); sample(machine, 550); sample(machine, 900)
        val final = machine.requestCapture(7900)!!
        assertEquals(StabilityDecision.USE_LATEST_ON_TIMEOUT, machine.observe(final, gray(100), 8000))
        assertFalse(machine.stability().stabilityReached)
        assertEquals(FinalFrameReason.LATEST_ON_LAUNCH_TIMEOUT, machine.stability().finalFrameReason)
    }
    @Test fun replacementBetweenStableDecisionAndOcrBlocksObsoleteFrame() {
        val machine = machine(); provisional(machine)
        val old = sample(machine, 1450).first
        machine.bind(pkg, permission(11), 1460)
        assertFalse(machine.beginOcr(old, 1470))
        assertNull(machine.failure); assertTrue(machine.watching)
        assertEquals(0, machine.stability().stableTransitionCount)
    }
}
