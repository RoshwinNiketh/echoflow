package com.echoflow.v2

import com.echoflow.v2.model.*
import com.echoflow.v2.perception.*
import org.junit.Assert.*
import org.junit.Test

/** Absolute deadline policy only; not physical timing evidence. */
class ConfirmationGraceTest {
    private val pkg = "org.example.target"
    private val bounds = VisualRect(0, 0, 100, 200)
    private fun permission(id: Int = 10) = CapturePermission(id, bounds, bounds, CaptureMode.WINDOW_API_34_PLUS)
    private fun machine() = LaunchReadinessMachine(pkg, 123).apply { bind(pkg, permission(), 0) }
    private fun gray(value: Int = 100) = FrameSignature.fromPixels(10, 10) { _, _ ->
        0xff000000.toInt() or (value shl 16) or (value shl 8) or value
    }
    private fun sample(machine: LaunchReadinessMachine, at: Long, value: Int = 100): Pair<CaptureAssociation, StabilityDecision?> {
        val request = machine.requestCapture(at)!!
        return request to machine.observe(request, gray(value), at)
    }
    private fun lateProvisional(machine: LaunchReadinessMachine): CaptureAssociation {
        sample(machine, 6638); sample(machine, 6988)
        val frame = sample(machine, 7338)
        assertEquals(StabilityDecision.PROVISIONAL, frame.second)
        return frame.first
    }

    @Test fun preDeadlineProvisionalEarnsOnlyItsConfirmationPlusSmallMargin() {
        val machine = machine(); val frame = lateProvisional(machine)
        assertEquals(8000L, machine.diagnostics().normalLaunchDeadlineMs)
        assertTrue(machine.diagnostics().confirmationGraceApplied)
        assertEquals(8088L + 200, machine.effectiveDeadlineMs)
        assertEquals(machine.effectiveDeadlineMs, machine.diagnostics().confirmationGraceDeadlineMs)
        assertEquals(StabilityDecision.WAIT, machine.deadline(frame, 8021))
        assertFalse(machine.diagnostics().launchTimeout)
    }
    @Test fun confirmedGraceFrameIsStableAndCanStartOcr() {
        val machine = machine(); lateProvisional(machine); sample(machine, 7688)
        val final = sample(machine, 8088)
        assertEquals(StabilityDecision.USE_STABLE, final.second)
        assertEquals(FinalFrameReason.STABLE, machine.stability().finalFrameReason)
        assertTrue(machine.stability().stabilityReached)
        assertFalse(machine.stability().stabilityTimeout)
        assertFalse(machine.diagnostics().launchTimeout)
        assertTrue(machine.diagnostics().confirmationCompletedDuringGrace)
        assertTrue(machine.beginOcr(final.first, 8088))
    }
    @Test fun confirmationDueExactlyAtNormalDeadlineGetsOnlyItsSchedulerMargin() {
        val machine = machine(); sample(machine, 6550); sample(machine, 6900)
        assertEquals(StabilityDecision.PROVISIONAL, sample(machine, 7250).second)
        assertEquals(8200L, machine.effectiveDeadlineMs)
        assertEquals(StabilityDecision.USE_STABLE, sample(machine, 8000).second)
        assertFalse(machine.diagnostics().launchTimeout)
        assertTrue(machine.diagnostics().confirmationCompletedDuringGrace)
    }
    @Test fun noProvisionalRetainsEightSecondDeadline() {
        val machine = machine(); val frame = sample(machine, 7900).first
        assertEquals(8000L, machine.effectiveDeadlineMs)
        assertEquals(StabilityDecision.USE_LATEST_ON_TIMEOUT, machine.deadline(frame, 8000))
        assertFalse(machine.diagnostics().confirmationGraceApplied)
        assertNull(machine.diagnostics().confirmationGraceDeadlineMs)
        assertTrue(machine.diagnostics().launchTimeout)
    }
    @Test fun provisionalFirstObservedAfterEightSecondsCannotEarnGrace() {
        val machine = machine(); sample(machine, 7000); sample(machine, 7350)
        val pending = machine.requestCapture(7900)!!
        assertEquals(StabilityDecision.USE_LATEST_ON_TIMEOUT, machine.observe(pending, gray(), 8100))
        assertEquals(8100L, machine.diagnostics().provisionalStableAtMs)
        assertFalse(machine.diagnostics().confirmationGraceApplied)
        assertFalse(machine.diagnostics().confirmationCompletedDuringGrace)
        assertFalse(machine.stability().stabilityReached)
    }
    @Test fun meaningfulChangeDuringGraceRevokesConfirmationAndTimesOutLatestCurrentFrame() {
        val machine = machine(); lateProvisional(machine)
        val changed = sample(machine, 8020, 255)
        assertNull(machine.diagnostics().provisionalStableAtMs)
        assertEquals(0, machine.stability().stableTransitionCount)
        assertEquals(8000L, machine.effectiveDeadlineMs)
        assertEquals(StabilityDecision.USE_LATEST_ON_TIMEOUT, changed.second)
        assertEquals(FinalFrameReason.LATEST_ON_LAUNCH_TIMEOUT, machine.stability().finalFrameReason)
        assertFalse(machine.diagnostics().confirmationCompletedDuringGrace)
        assertTrue(machine.beginOcr(changed.first, 8020))
    }
    @Test fun aSecondProvisionalCannotRenewTheOneShotGrace() {
        val machine = machine(); lateProvisional(machine)
        sample(machine, 7688, 255); sample(machine, 7800, 255)
        val second = sample(machine, 7900, 255)
        assertEquals(StabilityDecision.PROVISIONAL, second.second)
        assertEquals(7900L, machine.diagnostics().provisionalStableAtMs)
        assertEquals(2, machine.diagnostics().provisionalStableCount)
        assertEquals(8288L, machine.diagnostics().confirmationGraceDeadlineMs)
        assertEquals(8000L, machine.effectiveDeadlineMs)
        assertNull(machine.requestCapture(8000))
        assertEquals(StabilityDecision.USE_LATEST_ON_TIMEOUT, machine.deadline(second.first, 8000))
    }
    @Test fun cancellationDuringGraceCannotAuthorizeOcrOrCallbacks() {
        val machine = machine(); val frame = lateProvisional(machine)
        val pending = machine.requestCapture(8001)!!
        machine.fail(PerceptionFailure.CANCELLED, 8002)
        assertNull(machine.requestCapture(8088))
        assertNull(machine.observe(pending, gray(), 8088))
        assertFalse(machine.beginOcr(frame, 8088))
        assertFalse(machine.diagnostics().confirmationCompletedDuringGrace)
    }
    @Test fun rebindDuringGraceRevokesOldGenerationAndCannotReuseItsFrame() {
        val machine = machine(); val frame = lateProvisional(machine)
        val pending = machine.requestCapture(8001)!!
        assertEquals(BindingChange.REBOUND, machine.bind(pkg, permission(11), 8020))
        assertEquals(2L, machine.generation)
        assertEquals(0, machine.stability().stabilitySampleCount)
        assertEquals(8000L, machine.effectiveDeadlineMs)
        assertNull(machine.observe(pending, gray(), 8088))
        assertFalse(machine.beginOcr(frame, 8088))
        assertNull(machine.deadline(frame, 8088))
        assertEquals(PerceptionFailure.TARGET_WINDOW_TIMEOUT, machine.failure)
    }
    @Test fun duplicateCallbackDuringGraceCannotAdvanceConfirmation() {
        val machine = machine(); val frame = lateProvisional(machine)
        assertNull(machine.observe(frame, gray(), 8088))
        assertEquals(1, machine.diagnostics().staleCaptureCallbackCount)
        assertEquals(3, machine.stability().stabilitySampleCount)
        assertFalse(machine.stability().stabilityReached)
        assertFalse(machine.beginOcr(frame, 8088))
        assertEquals(8288L, machine.effectiveDeadlineMs)
    }
    @Test fun schedulerMarginAllowsDelayedConfirmationButDoesNotChange750MsInterval() {
        val machine = machine(); lateProvisional(machine)
        assertEquals(StabilityDecision.PROVISIONAL, sample(machine, 8038).second)
        assertFalse(machine.stability().stabilityReached)
        assertEquals(StabilityDecision.USE_STABLE, sample(machine, 8188).second)
        assertEquals(750L, machine.diagnostics().stabilityConfirmationMs)
    }
    @Test fun graceExpiryDoesNotAuthorizeLateStableCallback() {
        val machine = machine(); lateProvisional(machine)
        val pending = machine.requestCapture(8088)!!
        assertEquals(StabilityDecision.USE_LATEST_ON_TIMEOUT, machine.observe(pending, gray(), 8288))
        assertTrue(machine.diagnostics().launchTimeout)
        assertFalse(machine.diagnostics().confirmationCompletedDuringGrace)
        assertEquals(FinalFrameReason.LATEST_ON_LAUNCH_TIMEOUT, machine.stability().finalFrameReason)
    }
    @Test fun confirmationSamplingAlignsTo8088WhilePreservingMinimumSpacing() {
        val machine = machine(); lateProvisional(machine)
        assertEquals(350L, machine.nextSampleDelayMs(7338))
        sample(machine, 7688)
        assertEquals(400L, machine.nextSampleDelayMs(7688))
        assertEquals(StabilityDecision.USE_STABLE, sample(machine, 8088).second)
    }
}
