package com.echoflow.v2

import com.echoflow.accessibility.*
import com.echoflow.v2.agent.*
import com.echoflow.v2.execution.ClickReport
import com.echoflow.v2.model.*
import com.echoflow.v2.perception.CaptureSafetyGate
import com.echoflow.v2.planner.*
import com.echoflow.v2.privacy.CaptureContentPolicy
import com.echoflow.v2.spatial.SpatialGraphStage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class V2DeadlineRegressionTest {
    private val pkg = "org.example.target"
    private fun safety(reasons: List<IncompleteReason> = listOf(IncompleteReason.SIBLING_LIMIT)): CaptureSafetyDiagnostics {
        val node = UiNodeDescriptor("node", pkg, "TextView", null, "Continue", null, NodeBounds(0, 0, 100, 100),
            false, true, false, false, false, true, listOf(0))
        val metrics = SnapshotMetrics(0, 1, 1, 1, 1, true, true, reasons, SnapshotTrigger.MANUAL_REQUEST,
            1, 0, 0, 0, 0, 0)
        val snapshot = AccessibilitySnapshot("snapshot", "session", 1, pkg, pkg, null, SnapshotTrigger.MANUAL_REQUEST,
            listOf(node), listOf(node), ScreenSignature(pkg, null, emptyList(), emptyList()), metrics)
        return CaptureSafetyGate.evaluate(snapshot, "session", pkg, 1)
    }
    private fun result(s: CaptureSafetyDiagnostics = safety(), text: String = "Option A"): VisualPerceptionResult.Success {
        val flat = SpatialGraphFixtures.graph(listOf(
            SpatialGraphFixtures.element(4, VisualRect(10, 100, 210, 130), text),
            SpatialGraphFixtures.element(9, VisualRect(10, 200, 120, 230), "ADD"),
            SpatialGraphFixtures.element(13, VisualRect(10, 1200, 260, 1230), "Option B"),
            SpatialGraphFixtures.element(17, VisualRect(10, 1300, 120, 1330), "ADD")))
            .copy(targetPackage = pkg, capturedAtEpochMs = System.currentTimeMillis())
        return SpatialGraphStage().build(flat, 42).copy(diagnostics = CaptureDiagnostics(pkg, 35,
            chosenWindowId = 7, foregroundOwnership = ForegroundOwnership.TARGET, captureSafety = s,
            contentSafetyFailure = CaptureContentPolicy.failure(s, flat),
            startup = LaunchDiagnostics(startupState = StartupState.COMPLETED, targetWindowGeneration = 2,
                currentWindowId = 7, finalFrameWindowId = 7, finalFrameGeneration = 2)))
    }
    @Test fun siblingOnlyRetainsIncompleteDiagnosticsButCanReachPlannerOnce() = runBlocking {
        val s = safety()
        assertFalse(s.metadataComplete); assertFalse(s.safetyMetadataFinalComplete)
        assertEquals("TRUNCATED", s.metadataCaptureStatus); assertEquals(listOf("SIBLING_LIMIT"), s.metadataIncompleteReasons)
        assertEquals(CaptureSafetyDecision.ALLOW_LOCAL_PERCEPTION, s.decision)
        val value = result(s); assertNull(value.diagnostics!!.contentSafetyFailure)
        val projection = PlannerUiProjection.create(value, 42, false)
        assertTrue(projection is PlannerProjectionResult.Ready)
        var calls = 0
        val backend = object : V2Planner {
            override suspend fun testV2Planner() = error("No fixture call")
            override suspend fun planCurrentScreen(request: PlannerScreenRequest): PlannerResult {
                calls++; assertTrue(9 in request.elementIds && 17 in request.elementIds)
                return PlannerResult.Validated(PlannerProposal.Click(9))
            }
        }
        val planned = CurrentScreenPlanner(backend) { projection }.plan("Choose Option A")
        assertEquals(PlannerResult.Validated(PlannerProposal.Click(9)), planned.result); assertEquals(1, calls)
    }
    @Test fun siblingOnlyWithAnyPositiveEvidenceOrRejectedOcrStaysBlocked() {
        val s = safety()
        for (blocked in listOf(s.copy(passwordNodeCount = 1), s.copy(otpBoundaryDetected = true),
            s.copy(authenticationBoundaryDetected = true), s.copy(paymentBoundaryDetected = true),
            s.copy(sensitiveNodeCount = 1), s.copy(dataSensitiveNodeCount = 1), s.copy(editableNodeCount = 1),
            s.copy(focusedEditableCount = 1), s.copy(secureWindowDetected = true),
            s.copy(reason = CaptureRejection.CAPTURE_OWNERSHIP_MISMATCH))) {
            val value = result(blocked)
            assertNotNull(value.diagnostics!!.contentSafetyFailure)
            assertTrue(PlannerUiProjection.create(value, 42, false) is PlannerProjectionResult.Unavailable)
        }
        assertEquals(PerceptionFailure.SENSITIVE_STATE, result(s, "Enter verification code").diagnostics!!.contentSafetyFailure)
        assertEquals(PerceptionFailure.PROJECTION_PRIVACY_BLOCKED, result(s, "private@example.org").diagnostics!!.contentSafetyFailure)
    }
    @Test fun protectedCandidateCannotUseSiblingException() {
        val value = result().let { it.copy(diagnostics = it.diagnostics!!.copy(protectedApp = true)) }
        assertEquals(PlannerProjectionFailure.PROTECTED_APP,
            (PlannerUiProjection.create(value, 42, false) as PlannerProjectionResult.Unavailable).reason)
    }
    private fun assertMetadataAllowed(s: CaptureSafetyDiagnostics) {
        assertFalse(s.metadataComplete)
        val value = result(s)
        assertNull(value.diagnostics!!.contentSafetyFailure)
        assertTrue(PlannerUiProjection.create(value, 42, false) is PlannerProjectionResult.Ready)
    }
    @Test fun timeLimitIsDiagnosticOnly() {
        val s = safety(listOf(IncompleteReason.TIME_LIMIT))
        assertEquals(CaptureSafetyDecision.ALLOW_LOCAL_PERCEPTION, s.decision)
        assertEquals(listOf("TIME_LIMIT"), s.metadataIncompleteReasons)
        assertMetadataAllowed(s)
    }
    @Test fun textLimitIsDiagnosticOnly() {
        val s = safety(listOf(IncompleteReason.TEXT_LIMIT))
        assertEquals(CaptureSafetyDecision.ALLOW_LOCAL_PERCEPTION, s.decision)
        assertEquals(listOf("TEXT_LIMIT"), s.metadataIncompleteReasons)
        assertMetadataAllowed(s)
    }
    @Test fun incompleteFlagAloneAndMetadataUnavailableAreDiagnosticOnly() {
        val s = safety().copy(metadataCaptureStatus = "NOT_CHECKED", metadataIncompleteReasons = emptyList(), inspectedNodeCount = 0)
        assertMetadataAllowed(s)
        val unavailable = s.copy(decision = CaptureSafetyDecision.BLOCK, reason = CaptureRejection.PRIVACY_STATE_UNAVAILABLE)
        assertMetadataAllowed(unavailable)
        for (blocked in listOf(unavailable.copy(passwordNodeCount = 1), unavailable.copy(otpBoundaryDetected = true),
            unavailable.copy(paymentBoundaryDetected = true), unavailable.copy(authenticationBoundaryDetected = true))) {
            assertTrue(PlannerUiProjection.create(result(blocked), 42, false) is PlannerProjectionResult.Unavailable)
        }
    }
    @Test fun mixedTruncationIsDiagnosticOnly() {
        for (reasons in listOf(listOf(IncompleteReason.SIBLING_LIMIT, IncompleteReason.TIME_LIMIT),
            listOf(IncompleteReason.SIBLING_LIMIT, IncompleteReason.TEXT_LIMIT))) assertMetadataAllowed(safety(reasons))
    }
    private inner class Startup : V2AgentPort {
        var current: AgentScreen? = null
        var initialCallback: ((AgentPerception) -> Unit)? = null
        var selected: String? = null; var captures = 0; var plans = 0; var executions = 0
        override fun screen() = current
        override fun initialPerceive(target: String, callback: (AgentPerception) -> Unit) { selected = target; initialCallback = callback }
        override fun available() = true
        override fun conflict() = false
        override fun targetSafe() = true
        override fun postActionSafety() = AgentWindowSafety(true, true)
        override fun now() = 0L
        override fun timeout(ms: Long, callback: () -> Unit): () -> Unit = {}
        override fun cancelWork() = Unit
        override fun plan(goal: String, callback: (ScreenPlannerResult) -> Unit) { plans++ }
        override fun execute(result: ScreenPlannerResult, callback: (ClickReport) -> Unit) { executions++ }
        override fun perceive(target: String, phase: (Boolean) -> Unit, callback: (AgentPerception) -> Unit) = error("No post-action capture yet")
        fun restoreTargetAndFinishFreshPerception() {
            captures++; current = AgentScreen(42, 2, pkg, 7)
            initialCallback!!(AgentPerception(screen = current))
        }
    }
    @Test fun boundedAgentArmsWithoutGraphAndPlansOnlyAfterFreshTargetPerception() {
        val port = Startup(); val controller = V2AgentController(port)
        assertNull(port.screen()); assertTrue(controller.start("Choose Option A", pkg))
        assertEquals(AgentState.ARMED, controller.status.state); assertEquals(pkg, port.selected)
        assertEquals(0, port.plans); assertEquals(0, port.executions); assertEquals(0, port.captures)
        port.restoreTargetAndFinishFreshPerception()
        assertEquals(1, port.captures); assertEquals(1, port.plans); assertEquals(0, port.executions)
        assertEquals(AgentState.PLANNING, controller.status.state)
    }
}
