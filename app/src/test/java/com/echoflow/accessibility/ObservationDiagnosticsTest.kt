package com.echoflow.accessibility

import com.echoflow.recording.TeachingState
import com.echoflow.safety.SafetyDecision
import com.echoflow.safety.SafetyGate
import com.echoflow.storage.StoreEnvelope
import com.echoflow.storage.StorageCodec
import kotlinx.serialization.SerializationException
import kotlinx.serialization.serializer
import org.junit.Assert.*
import org.junit.Test

class ObservationDiagnosticsTest {
    private val pkg = "org.example.target"
    private fun snapshot(incomplete: Boolean = false): AccessibilitySnapshot {
        val node = UiNodeDescriptor("private-node", pkg, "PrivateClass", "private-resource", "PRIVATE TEXT",
            "PRIVATE DESCRIPTION", NodeBounds(1234, 2345, 3456, 4567), true, true, false, false, false, true, listOf(42))
        val metrics = SnapshotMetrics(1, 1, 1, 1, 0, true, incomplete,
            if (incomplete) listOf(IncompleteReason.TIME_LIMIT) else emptyList(), SnapshotTrigger.MANUAL_REQUEST, 123,
            1, 1, 1, 1, 0)
        return AccessibilitySnapshot("private-snapshot", "session", 123, pkg, pkg, "PrivateWindow",
            SnapshotTrigger.MANUAL_REQUEST, listOf(node), listOf(node),
            ScreenSignature(pkg, "PrivateWindow", listOf("private-resource"), listOf("PRIVATE TEXT")), metrics)
    }
    @Test fun completeCaptureMapsOnlyAllowedMetadata() {
        val s = snapshot()
        val d = CaptureDiagnostic.from(CaptureResult(CaptureStatus.SUCCESS, s), "other", 999, false)
        assertEquals(CaptureStatus.SUCCESS, d.status)
        assertEquals(1, d.normalizedCount); assertEquals(1, d.prunedCount)
        assertTrue(d.rootAvailable); assertEquals(pkg, d.targetPackage); assertEquals(pkg, d.foregroundPackage)
        assertEquals(123L, d.capturedAtEpochMs); assertTrue(d.incompleteReasons.isEmpty())
    }
    @Test fun incompleteCaptureReasonsRemainAvailableWithoutAuthorizingIt() {
        val s = snapshot(true)
        val d = CaptureDiagnostic.from(CaptureResult(CaptureStatus.TRUNCATED, s), pkg, 999, true)
        assertEquals(listOf(IncompleteReason.TIME_LIMIT), d.incompleteReasons)
        assertNull(s.takeUnless { it.incomplete })
        assertEquals(SafetyDecision.BLOCK, SafetyGate.evaluate(s, "session", pkg, 123))
        assertTrue(s.incomplete)
    }
    @Test fun missingRootAndInactiveCaptureHaveNoInventedForegroundOrNodes() {
        for (status in listOf(CaptureStatus.ROOT_UNAVAILABLE, CaptureStatus.SESSION_INACTIVE)) {
            val d = CaptureDiagnostic.from(CaptureResult(status), pkg, 500, false)
            assertEquals(status, d.status); assertEquals(0, d.normalizedCount); assertEquals(0, d.prunedCount)
            assertFalse(d.rootAvailable); assertNull(d.foregroundPackage); assertEquals(500L, d.capturedAtEpochMs)
        }
    }
    @Test fun failedCaptureCanStillReportAnAvailableRoot() {
        assertTrue(CaptureDiagnostic.from(CaptureResult(CaptureStatus.ERROR), pkg, 500, true).rootAvailable)
    }
    @Test fun packageTransitionMapsBoundedMetadata() {
        val result = CaptureResult(CaptureStatus.PACKAGE_MISMATCH, packageTransition =
            PackageTransition("session", pkg, "org.example.foreign", 700, SnapshotTrigger.UNKNOWN))
        val d = CaptureDiagnostic.from(result, null, 999, false)
        assertEquals(pkg, d.targetPackage); assertEquals("org.example.foreign", d.foregroundPackage)
        assertEquals(700L, d.capturedAtEpochMs)
        assertNull(CaptureDiagnostic.from(result.copy(packageTransition = result.packageTransition!!.copy(observedPackage = "raw content!")), null, 999, false).foregroundPackage)
    }
    @Test fun gateReasonsCoverEveryEarlyGateAndKeepTheirPrecedence() {
        assertEquals(OverlayArmReason.NEVER_ATTEMPTED, ObservationDiagnostics().overlay.armReason)
        assertEquals(OverlayArmReason.NOT_ACTIVE, OverlayArmDiagnostics.earlyReason(false, TeachingState.IDLE, true, 2f))
        assertEquals(OverlayArmReason.WRONG_TEACHING_STATE, OverlayArmDiagnostics.earlyReason(true, TeachingState.PAUSED_FOREIGN_APP, true, 2f))
        assertEquals(OverlayArmReason.IME_VISIBLE, OverlayArmDiagnostics.earlyReason(true, TeachingState.ARMING, true, 2f))
        assertEquals(OverlayArmReason.MAGNIFICATION_ACTIVE, OverlayArmDiagnostics.earlyReason(true, TeachingState.ARMING, false, 2f))
        assertNull(OverlayArmDiagnostics.earlyReason(true, TeachingState.ARMING, false, 1f))
        assertEquals(OverlayArmReason.NO_CURRENT_SNAPSHOT, OverlayArmDiagnostics.safetyReason(false, SafetyDecision.BLOCK))
        assertEquals(OverlayArmReason.SAFETY_BLOCK, OverlayArmDiagnostics.safetyReason(true, SafetyDecision.BLOCK))
        assertEquals(OverlayArmReason.SAFETY_HANDOFF, OverlayArmDiagnostics.safetyReason(true, SafetyDecision.HANDOFF))
        assertNull(OverlayArmDiagnostics.safetyReason(true, SafetyDecision.ALLOW))
    }
    @Test fun diagnosticReasonsMatchOriginalEarlyGateForAllStates() {
        for (state in TeachingState.entries) for (active in listOf(false, true)) for (ime in listOf(false, true))
            for (scale in listOf(1f, 2f, Float.NaN)) {
                val oldWouldRemove = !active || state != TeachingState.ARMING || ime || scale != 1f
                assertEquals(oldWouldRemove, OverlayArmDiagnostics.earlyReason(active, state, ime, scale) != null)
            }
        for (decision in SafetyDecision.entries)
            assertEquals(decision != SafetyDecision.ALLOW, OverlayArmDiagnostics.safetyReason(true, decision) != null)
    }
    @Test fun renderedDiagnosticsContainNoRawContentOrGeometry() {
        val state = ObservationDiagnostics()
        state.capture = CaptureDiagnostic.from(CaptureResult(CaptureStatus.SUCCESS, snapshot()), pkg, 999, true)
        state.overlay = OverlayDiagnostic(TeachingState.ARMING, OverlayArmReason.ARMED, false, 1f, true)
        state.targetWindow = TargetWindowDiagnostic(1, 7, true, true, true, false, TargetRootOutcome.ACTIVE_TARGET)
        val rendered = state.describe(TeachingState.PAUSED_FOREIGN_APP)
        for (secret in listOf("PRIVATE TEXT", "PRIVATE DESCRIPTION", "private-resource", "PrivateClass", "private-node", "private-snapshot", "1234", "2345", "3456", "4567", "bounds", "childIndexPath"))
            assertFalse(secret, rendered.contains(secret))
        assertTrue(rendered.contains("state=PAUSED_FOREIGN_APP")); assertTrue(rendered.contains("activeType=APPLICATION"))
    }
    @Test fun diagnosticStateIsLatestOnlyAndHasNoSerializationContract() {
        val state = ObservationDiagnostics()
        val d = CaptureDiagnostic.from(CaptureResult(CaptureStatus.SUCCESS, snapshot()), pkg, 999, true)
        state.capture = d
        state.capture = CaptureDiagnostic.from(CaptureResult(CaptureStatus.ROOT_UNAVAILABLE), pkg, 1000, false)
        assertEquals(0, state.capture.normalizedCount)
        assertEquals(6, ObservationDiagnostics::class.java.declaredFields.count { !it.isSynthetic })
        assertThrows(SerializationException::class.java) { serializer<CaptureDiagnostic>() }
        assertThrows(SerializationException::class.java) { serializer<OverlayDiagnostic>() }
        assertThrows(SerializationException::class.java) { serializer<TargetWindowDiagnostic>() }
        assertThrows(SerializationException::class.java) { serializer<TeachingTransportDiagnostic>() }
        assertThrows(SerializationException::class.java) { serializer<DirectRetryDiagnostic>() }
        assertThrows(SerializationException::class.java) { serializer<ObservationDiagnostics>() }
        val stored = StorageCodec.encode(StoreEnvelope(flows = emptyList(), recentRuns = emptyList()))
        assertFalse(stored.contains("diagnostic", ignoreCase = true)); assertFalse(stored.contains("capture"))
    }
}
