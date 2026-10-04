package com.echoflow.v2

import com.echoflow.v2.model.*
import com.echoflow.v2.perception.*
import org.junit.Assert.*
import org.junit.Test

class VerifiedSystemBarTest {
    private val bar = VisualRect(0, 0, 1200, 100)
    @Test fun initialManualRecentsWaitCannotRecoverAfterBindingOrFromCapturePrivacyErrors() {
        assertTrue(TargetReadinessWait.initialMetadataWait(PerceptionFailure.TARGET_NOT_READY, false))
        assertFalse(TargetReadinessWait.initialMetadataWait(PerceptionFailure.TARGET_NOT_READY, true))
        for (error in listOf(PerceptionFailure.SAFETY_REJECTED, PerceptionFailure.SCREENSHOT_SECURE_WINDOW,
            PerceptionFailure.SCREENSHOT_INVALID_WINDOW, PerceptionFailure.OCR_FAILED))
            assertFalse(TargetReadinessWait.initialMetadataWait(error, false))
    }
    @Test fun onlyExactInsetWithPlatformOwnershipInactiveSystemWindowQualifies() {
        assertTrue(VerifiedSystemBar.matches(3, false, false, 0, true, true, bar, listOf(bar)))
        assertFalse(VerifiedSystemBar.matches(3, false, false, 0, false, true, bar, listOf(bar)))
        assertFalse(VerifiedSystemBar.matches(3, false, false, 0, true, false, bar, listOf(bar)))
        assertFalse(VerifiedSystemBar.matches(3, true, false, 0, true, true, bar, listOf(bar)))
        assertFalse(VerifiedSystemBar.matches(3, false, true, 0, true, true, bar, listOf(bar)))
        assertFalse(VerifiedSystemBar.matches(4, false, false, 0, true, true, bar, listOf(bar)))
        assertFalse(VerifiedSystemBar.matches(3, false, false, 1, true, true, bar, listOf(bar)))
        assertFalse(VerifiedSystemBar.matches(3, false, false, 0, true, true, bar.copy(bottom = 300), listOf(bar)))
        assertFalse(VerifiedSystemBar.matches(3, false, false, 0, true, true, bar, emptyList()))
    }
    @Test fun verifiedBarIsExcludedFromCoverRefusalButAlwaysMaskedOnDisplayCapture() {
        val display = VisualRect(0, 0, 1200, 2400)
        val app = TargetWindowMetadata(1, 1, "org.example.target", true, true, display)
        val verified = TargetWindowMetadata(2, 3, null, false, false, bar, 1, verifiedSystemBar = true)
        for (sdk in listOf(30, 33, 34, 36)) {
            val result = TargetWindowSelector.select("org.example.target", "org.example.controller", sdk,
                listOf(app, verified), display, rejectCovering = true) as CaptureGateResult.Allowed
            assertEquals(if (sdk < 34) listOf(bar) else emptyList<VisualRect>(), result.permission.maskedBounds)
            assertTrue(TargetWindowSelector.select("org.example.target", "org.example.controller", sdk,
                listOf(app, verified.copy(verifiedSystemBar = false)), display, rejectCovering = true) is CaptureGateResult.Rejected)
        }
    }
}
