package com.echoflow.v2

import com.echoflow.v2.model.*
import com.echoflow.v2.perception.*
import org.junit.Assert.*
import org.junit.Test

class SafetyMetadataRetryTest {
    private val missing = CaptureSafetyDiagnostics(CaptureSafetyDecision.BLOCK, CaptureRejection.PRIVACY_STATE_UNAVAILABLE)
    private val safe = CaptureSafetyDiagnostics(CaptureSafetyDecision.ALLOW_LOCAL_PERCEPTION, metadataComplete = true)

    @Test fun unavailableOnceThenCompleteAndSafeRecovers() {
        val retry = SafetyMetadataRetry()
        assertEquals(SafetyMetadataRetryDecision.WAIT, retry.evaluate(missing, 500))
        assertEquals(SafetyMetadataRetryDecision.READY, retry.evaluate(safe, 625))
        val diagnostic = retry.annotate(safe)
        assertEquals(1, diagnostic.safetyMetadataRetryCount)
        assertEquals(125L, diagnostic.safetyMetadataWaitMs)
        assertTrue(diagnostic.safetyMetadataRecovered); assertTrue(diagnostic.safetyMetadataFinalComplete)
    }
    @Test fun severalUnavailableChecksThenSafeRecovers() {
        val retry = SafetyMetadataRetry()
        for (time in listOf(0L, 125L, 250L)) assertEquals(SafetyMetadataRetryDecision.WAIT, retry.evaluate(missing, time))
        assertEquals(SafetyMetadataRetryDecision.READY, retry.evaluate(safe, 375))
        assertEquals(3, retry.annotate(safe).safetyMetadataRetryCount)
        assertEquals(375L, retry.annotate(safe).safetyMetadataWaitMs)
    }
    @Test fun unavailableThroughDeadlineFailsClosedAfterEightRetries() {
        val retry = SafetyMetadataRetry()
        for (time in 0L..875L step 125) assertEquals(SafetyMetadataRetryDecision.WAIT, retry.evaluate(missing, time))
        assertEquals(SafetyMetadataRetryDecision.BLOCK, retry.evaluate(missing, 1000))
        val diagnostic = retry.annotate(missing)
        assertEquals(8, diagnostic.safetyMetadataRetryCount); assertEquals(1000L, diagnostic.safetyMetadataWaitMs)
        assertFalse(diagnostic.safetyMetadataRecovered); assertFalse(diagnostic.safetyMetadataFinalComplete)
    }
    @Test fun passwordInPartialMetadataStopsImmediately() = affirmative(missing.copy(passwordNodeCount = 1))
    @Test fun otpInPartialMetadataStopsImmediately() = affirmative(missing.copy(otpBoundaryDetected = true))
    @Test fun authenticationInPartialMetadataStopsImmediately() = affirmative(missing.copy(authenticationBoundaryDetected = true))
    @Test fun paymentInPartialMetadataStopsImmediately() = affirmative(missing.copy(paymentBoundaryDetected = true))
    @Test fun secureWindowStopsImmediately() = affirmative(missing.copy(secureWindowDetected = true))
    private fun affirmative(block: CaptureSafetyDiagnostics) {
        val retry = SafetyMetadataRetry()
        retry.evaluate(missing, 0)
        assertEquals(SafetyMetadataRetryDecision.BLOCK, retry.evaluate(block, 125))
        assertEquals(125L, retry.annotate(block).safetyMetadataWaitMs)
    }
    @Test fun foreignOwnershipAndSessionAndStaleEvidenceCannotRetry() {
        for (reason in listOf(CaptureRejection.CAPTURE_OWNERSHIP_MISMATCH, CaptureRejection.CAPTURE_SESSION_MISMATCH,
            CaptureRejection.CAPTURE_METADATA_STALE)) {
            val retry = SafetyMetadataRetry(); retry.evaluate(missing, 0)
            assertEquals(SafetyMetadataRetryDecision.BLOCK, retry.evaluate(missing.copy(reason = reason), 125))
        }
    }
    @Test fun safeChecksAfterRecoveryDoNotConsumeBudgetOrBecomeStalePermission() {
        val retry = SafetyMetadataRetry(); retry.evaluate(missing, 0); retry.evaluate(safe, 125)
        assertEquals(SafetyMetadataRetryDecision.READY, retry.evaluate(safe, 9000))
        assertEquals(125L, retry.annotate(safe).safetyMetadataWaitMs)
        assertEquals(1, retry.annotate(safe).safetyMetadataRetryCount)
        assertEquals(SafetyMetadataRetryDecision.WAIT, retry.evaluate(missing, 9500))
        assertEquals(SafetyMetadataRetryDecision.BLOCK, retry.evaluate(missing, 10375))
    }
    @Test fun generationChangeDoesNotResetBudgetOrReusePreviouslySafeMetadata() {
        val launch = LaunchReadinessMachine("org.example.target", 1)
        val bounds = VisualRect(0, 0, 100, 200)
        val permission = CapturePermission(windowId = 1, bounds = bounds, displayBounds = bounds, mode = CaptureMode.WINDOW_API_34_PLUS)
        launch.bind("org.example.target", permission, 0)
        val old = launch.requestCapture(0)!!
        val retry = SafetyMetadataRetry(); retry.evaluate(missing, 0)
        launch.bind("org.example.target", permission.copy(windowId = 2), 500)
        assertFalse(launch.currentRequest(old))
        assertEquals(SafetyMetadataRetryDecision.WAIT, retry.evaluate(missing, 500))
        assertEquals(500L, retry.remainingMs(500))
        assertEquals(SafetyMetadataRetryDecision.READY, retry.evaluate(safe, 625))
        assertEquals(625L, retry.annotate(safe).safetyMetadataWaitMs)
        assertEquals(8000L, launch.effectiveDeadlineMs)
    }
    @Test fun lateCompleteMetadataCannotExtendDeadline() {
        val retry = SafetyMetadataRetry(); retry.evaluate(missing, 0)
        assertEquals(SafetyMetadataRetryDecision.BLOCK, retry.evaluate(safe, 1001))
        assertFalse(retry.annotate(safe).safetyMetadataRecovered)
        assertEquals(0L, retry.remainingMs(1001))
    }
    @Test fun repeatedMissingEpisodesShareOneWaitBudget() {
        val retry = SafetyMetadataRetry(); retry.evaluate(missing, 0); retry.evaluate(safe, 750)
        retry.evaluate(missing, 5000)
        assertEquals(SafetyMetadataRetryDecision.WAIT, retry.evaluate(missing, 5125))
        assertEquals(SafetyMetadataRetryDecision.BLOCK, retry.evaluate(missing, 5250))
        assertEquals(1000L, retry.annotate(missing).safetyMetadataWaitMs)
    }
}
