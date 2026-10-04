package com.echoflow.v2

import com.echoflow.v2.execution.*
import com.echoflow.v2.model.*
import com.echoflow.v2.perception.*
import com.echoflow.v2.planner.*
import com.echoflow.v2.runtime.*
import com.echoflow.v2.spatial.SpatialGraphStage
import org.junit.Assert.*
import org.junit.Test

class PerceptionReviewLifecycleTest {
    private val target = "org.example.target"
    private val host = "com.echoflow"
    private val foreign = "org.example.foreign"
    private val display = VisualRect(0, 0, 1000, 2000)
    private inner class Attempt {
        val protected = mutableSetOf<String>()
        val runtime = VisualPerceptionRuntime({ it in protected }, host)
        var run = 0L; var receiver: ((VisualPerceptionResult) -> Unit)? = null; var cancels = 0
        init {
            runtime.port = object : VisualPerceptionPort {
                override fun captureOnce(targetPackage: String, callback: (VisualPerceptionResult) -> Unit) = error("Run required")
                override fun captureOnce(targetPackage: String, runId: Long, callback: (VisualPerceptionResult) -> Unit) {
                    run = runId; receiver = callback
                }
                override fun cancel() { cancels++ }
            }
        }
        fun success(): VisualPerceptionResult.Success {
            val graph = SpatialGraphFixtures.graph(listOf(SpatialGraphFixtures.element(9, VisualRect(10, 200, 200, 240), "Continue")))
                .copy(targetPackage = target, capturedAtEpochMs = System.currentTimeMillis())
            return SpatialGraphStage().build(graph, run).copy(diagnostics = CaptureDiagnostics(target, 35,
                chosenWindowId = 7, chosenWindowBounds = display, foregroundOwnership = ForegroundOwnership.TARGET,
                captureSafety = CaptureSafetyDiagnostics(decision = CaptureSafetyDecision.ALLOW_LOCAL_PERCEPTION,
                    metadataComplete = true, inspectedNodeCount = 2),
                startup = LaunchDiagnostics(startupState = StartupState.COMPLETED, targetWindowGeneration = 2,
                    currentWindowId = 7, finalFrameWindowId = 7, finalFrameGeneration = 2)))
        }
        fun complete(): VisualPerceptionResult.Success {
            assertTrue(runtime.captureOnce(target)); runtime.foregroundChanged(target)
            val value = success(); receiver!!(value); return value
        }
    }
    @Test fun successfulTargetThenHostPreservesExactCompletedEvidenceAndStages() {
        val a = Attempt(); val value = a.complete(); a.runtime.foregroundChanged(host)
        assertSame(value, a.runtime.lastCompletedPerception())
        assertSame(value, a.runtime.lastResult())
        val text = a.runtime.describeForReview()
        assertTrue(text.contains("V2 Perception: SUCCESS")); assertTrue(text.contains("LOCAL REVIEW"))
        assertEquals(PerceptionStageStatus.SUCCESS, a.runtime.lastCompletedPerception()!!.run.spatialGraph.status)
        assertEquals(value.run, a.runtime.lastCompletedPerception()!!.run)
    }
    @Test fun intermediateLauncherCannotEraseReviewOrRestoreActionAuthorityOnHostReturn() {
        val a = Attempt(); val value = a.complete()
        val ready = a.runtime.plannerProjection() as PlannerProjectionResult.Ready
        val request = PlannerScreenRequest.create("Continue", ready)!!
        val ticket = ClickTicket(request, 9, value.graph, value.diagnostics!!)
        a.runtime.foregroundChanged("org.example.launcher"); a.runtime.foregroundChanged(host)
        assertSame(value, a.runtime.lastCompletedPerception()); assertNull(a.runtime.lastSpatialGraph())
        assertTrue(a.runtime.describeForReview().contains("V2 Perception: SUCCESS"))
        assertEquals(PerceptionFailure.FRESH_PERCEPTION_REQUIRED, (a.runtime.lastResult() as VisualPerceptionResult.Failure).reason)
        assertTrue(a.runtime.plannerProjection() is PlannerProjectionResult.Unavailable)
        assertEquals(ClickFailure.STALE_RUN, V2ClickGuard.resolve(ticket, a.runtime.lastResult() as? VisualPerceptionResult.Success,
            a.runtime.plannerProjection()))
        a.runtime.foregroundChanged(target)
        assertTrue(a.runtime.plannerProjection() is PlannerProjectionResult.Unavailable)
    }
    @Test fun directHostReviewDoesNotAuthorizeHostOrForeignPlatformWindow() {
        val a = Attempt(); val value = a.complete(); a.runtime.foregroundChanged(host)
        val expected = CapturePermission(7, display, display, CaptureMode.WINDOW_API_34_PLUS)
        for (pkg in listOf(host, foreign)) {
            val result = TargetWindowSelector.select(target, host, 35,
                listOf(TargetWindowMetadata(8, 1, pkg, true, true, display)), display, expected, true)
            assertTrue(result is CaptureGateResult.Rejected)
        }
        assertSame(value, a.runtime.lastCompletedPerception())
    }
    @Test fun protectedForegroundClearsBothReviewAndActionStateAndReturningDoesNotRestore() {
        val a = Attempt(); a.complete(); a.protected += foreign
        a.runtime.foregroundChanged(foreign)
        assertNull(a.runtime.lastCompletedPerception()); assertNull(a.runtime.lastSpatialGraph())
        assertEquals(PlannerProjectionFailure.PROTECTED_APP, (a.runtime.plannerProjection() as PlannerProjectionResult.Unavailable).reason)
        a.runtime.foregroundChanged(host); a.runtime.foregroundChanged(target)
        assertNull(a.runtime.lastCompletedPerception()); assertTrue(a.runtime.plannerProjection() is PlannerProjectionResult.Unavailable)
    }
    @Test fun protectingReviewedTargetAfterActionInvalidationClearsReviewWithProtectedReason() {
        val a = Attempt(); a.complete(); a.runtime.foregroundChanged(foreign)
        a.protected += target; a.runtime.protectionChanged()
        assertNull(a.runtime.lastCompletedPerception())
        assertEquals(PerceptionFailure.PROTECTED_APP, (a.runtime.lastResult() as VisualPerceptionResult.Failure).reason)
    }
    @Test fun foreignDuringBoundActiveCaptureCancelsAndLateSuccessCannotPublishReview() {
        val a = Attempt(); a.runtime.captureOnce(target); a.runtime.foregroundChanged(target)
        a.runtime.foregroundChanged(foreign); a.receiver!!(a.success())
        assertFalse(a.runtime.isProcessing()); assertTrue(a.cancels > 0)
        assertNull(a.runtime.lastCompletedPerception()); assertNull(a.runtime.lastSpatialGraph())
        assertTrue(a.runtime.plannerProjection() is PlannerProjectionResult.Unavailable)
    }
    @Test fun hostDuringBoundActiveCaptureIsNotTheCompletedReviewException() {
        val a = Attempt(); a.runtime.captureOnce(target); a.runtime.foregroundChanged(target); a.runtime.foregroundChanged(host)
        assertFalse(a.runtime.isProcessing()); assertNull(a.runtime.lastCompletedPerception())
    }
    @Test fun freshAttemptAndFailureDoNotSilentlyShowOlderSuccess() {
        val a = Attempt(); a.complete(); a.runtime.captureOnce(target)
        assertNull(a.runtime.lastCompletedPerception())
        a.receiver!!(VisualPerceptionResult.Failure(PerceptionFailure.CAPTURE_WINDOW_EVENT, "Refused",
            run = PerceptionRunDiagnostics(a.run).terminal(PerceptionFailure.CAPTURE_WINDOW_EVENT)))
        assertNull(a.runtime.lastCompletedPerception())
        assertTrue(a.runtime.describeForReview().contains("V2 Perception: CAPTURE_WINDOW_EVENT"))
    }
    @Test fun reviewDoesNotBypassRunGenerationOrAgeChecks() {
        val a = Attempt(); val value = a.complete()
        val ready = a.runtime.plannerProjection() as PlannerProjectionResult.Ready
        val request = PlannerScreenRequest.create("Continue", ready)!!
        val ticket = ClickTicket(request, 9, value.graph, value.diagnostics!!)
        assertEquals(ClickFailure.STALE_RUN_ID, V2ClickGuard.resolve(ticket,
            value.copy(run = value.run.copy(runId = value.run.runId + 1)), ready))
        assertEquals(ClickFailure.STALE_GENERATION, V2ClickGuard.resolve(ticket,
            value.copy(diagnostics = value.diagnostics!!.copy(startup = value.diagnostics!!.startup.copy(targetWindowGeneration = 3))), ready))
        assertEquals(PlannerProjectionFailure.STALE_RUN, (PlannerUiProjection.create(value, value.run.runId, false,
            value.graph.capturedAtEpochMs + PlannerUiProjection.MAX_CAPTURE_AGE_MS + 1) as PlannerProjectionResult.Unavailable).reason)
    }
    @Test fun lifecycleLineHasRequiredScalarFieldsAndRejectsNonPackageContent() {
        val line = V2LifecycleEvent("INVALIDATE", "COMPLETED_FOREIGN_FOREGROUND", 9, target,
            "not a package\nPRIVATE", 2, true, false, "FRESH_PERCEPTION_REQUIRED", "SUCCESS").line()
        for (key in listOf("event=", "source=", "runId=", "targetPackage=", "foregroundPackage=UNKNOWN",
            "windowGeneration=", "hasCompletedGraph=true", "hasActionableGraph=false", "invalidationReason=", "uiReason="))
            assertTrue(key, line.contains(key))
        assertFalse(line.contains("PRIVATE")); assertFalse(line.contains("\n"))
    }
}
