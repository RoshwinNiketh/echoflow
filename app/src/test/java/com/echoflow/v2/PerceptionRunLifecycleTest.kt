package com.echoflow.v2

import com.echoflow.v2.model.*
import com.echoflow.v2.runtime.*
import com.echoflow.v2.spatial.*
import org.junit.Assert.*
import org.junit.Test

class PerceptionRunLifecycleTest {
    private class Port : VisualPerceptionPort {
        val ids = mutableListOf<Long>()
        val callbacks = mutableListOf<(VisualPerceptionResult) -> Unit>()
        override fun captureOnce(targetPackage: String, callback: (VisualPerceptionResult) -> Unit) = error("Run ID required")
        override fun captureOnce(targetPackage: String, runId: Long, callback: (VisualPerceptionResult) -> Unit) {
            ids.add(runId); callbacks.add(callback)
        }
        override fun cancel() = Unit
        fun success(index: Int) = SpatialGraphStage().build(SpatialGraphFixtures.observedMenu(), ids[index])
        fun failure(index: Int, reason: PerceptionFailure) = VisualPerceptionResult.Failure(reason, "Refused",
            run = PerceptionRunDiagnostics(ids[index]).terminal(reason))
    }
    private fun setup() = Port().let { it to VisualPerceptionRuntime().apply { port = it } }

    @Test fun sameWindowContentChangeAndModalBothRebuildOnlyFreshCurrentGraph() {
        for (nextWindow in listOf(7, 9)) {
            val (port, runtime) = setup()
            fun completed(index: Int, window: Int, label: String): VisualPerceptionResult.Success {
                val flat = SpatialGraphFixtures.graph(listOf(SpatialGraphFixtures.element(12,
                    VisualRect(20, 100, 220, 140), label))).copy(capturedAtEpochMs = System.currentTimeMillis())
                return SpatialGraphStage().build(flat, port.ids[index]).copy(diagnostics = CaptureDiagnostics(
                    "org.example.target", 35, chosenWindowId = window, foregroundOwnership = ForegroundOwnership.TARGET,
                    captureSafety = CaptureSafetyDiagnostics(decision = CaptureSafetyDecision.ALLOW_LOCAL_PERCEPTION,
                        metadataComplete = true, inspectedNodeCount = 2),
                    startup = LaunchDiagnostics(startupState = StartupState.COMPLETED, targetWindowGeneration = 2,
                        currentWindowId = window, finalFrameWindowId = window, finalFrameGeneration = 2)))
            }
            runtime.captureOnce("org.example.target"); port.callbacks[0](completed(0, 7, "Open options"))
            val oldRun = runtime.currentRunId()
            runtime.captureOnce("org.example.target")
            assertNull(runtime.lastSpatialGraph())
            assertEquals(com.echoflow.v2.planner.PlannerProjectionResult.Unavailable(
                com.echoflow.v2.planner.PlannerProjectionFailure.NO_CURRENT_GRAPH), runtime.plannerProjection())
            port.callbacks[1](completed(1, nextWindow, "Choose option"))
            assertTrue(runtime.currentRunId() > oldRun)
            val fresh = runtime.plannerProjection() as com.echoflow.v2.planner.PlannerProjectionResult.Ready
            assertEquals(runtime.currentRunId(), fresh.view.runId)
            assertEquals("Choose option", fresh.view.groups.single().elements.single().text)
            port.callbacks[0](completed(0, 7, "Open options"))
            assertEquals(fresh, runtime.plannerProjection())
        }
    }
    @Test fun secureCaptureAndMissingRootLeaveNoReusableGraphAndExposeFailure() {
        for (failure in listOf(PerceptionFailure.SCREENSHOT_SECURE_WINDOW, PerceptionFailure.TARGET_NOT_READY)) {
            val (port, runtime) = setup()
            runtime.captureOnce("org.example.target"); port.callbacks[0](port.success(0))
            runtime.captureOnce("org.example.target"); port.callbacks[1](port.failure(1, failure))
            assertNull(runtime.lastSpatialGraph()); assertTrue(runtime.describe().contains(failure.name))
            assertEquals(com.echoflow.v2.planner.PlannerProjectionResult.Unavailable(
                com.echoflow.v2.planner.PlannerProjectionFailure.NO_CURRENT_GRAPH, failure), runtime.plannerProjection())
        }
    }
    @Test fun everyNewRequestIncrementsProcessLocalId() {
        val (port, runtime) = setup()
        runtime.captureOnce("org.example.target"); port.callbacks[0](port.success(0))
        runtime.captureOnce("org.example.target")
        assertTrue(port.ids[1] > port.ids[0]); assertEquals(port.ids[1], runtime.currentRunId())
    }
    @Test fun idsIncreaseAcrossRuntimeInstancesAndDisconnectedRequests() {
        val first = VisualPerceptionRuntime(); assertFalse(first.captureOnce("org.example.target"))
        val second = VisualPerceptionRuntime(); assertFalse(second.captureOnce("org.example.target"))
        assertTrue(second.currentRunId() > first.currentRunId())
        assertEquals(first.currentRunId(), first.lastResult()!!.run.runId)
    }
    @Test fun newRequestAtomicallyClearsOcrSpatialAndTimingsBeforeListeners() {
        val (port, runtime) = setup()
        runtime.captureOnce("org.example.target"); port.callbacks[0](port.success(0))
        var observed = ""
        runtime.addPreviewListener { observed = runtime.describe() }
        runtime.captureOnce("org.example.target")
        assertNull(runtime.lastResult()); assertNull(runtime.lastSpatialGraph())
        assertTrue(observed.contains("CURRENT RUN IN PROGRESS"))
        assertTrue(observed.contains("runId=${runtime.currentRunId()}"))
        assertFalse(observed.contains("Elements (first 40)")); assertFalse(observed.contains("Group #"))
        assertFalse(observed.contains("Timings:"))
    }
    @Test fun staleOcrCompletionCannotReplaceNewRun() {
        val (port, runtime) = setup()
        runtime.captureOnce("org.example.target"); runtime.cancelLaunch(); runtime.captureOnce("org.example.target")
        port.callbacks[0](port.failure(0, PerceptionFailure.OCR_FAILED))
        assertNull(runtime.lastResult()); assertTrue(runtime.isProcessing())
        port.callbacks[1](port.success(1)); assertEquals(port.ids[1], runtime.lastResult()!!.run.runId)
    }
    @Test fun staleSpatialCompletionCannotReplaceNewRun() {
        val (port, runtime) = setup()
        runtime.captureOnce("org.example.target"); runtime.cancelLaunch(); runtime.captureOnce("org.example.target")
        val current = port.success(1); port.callbacks[1](current); port.callbacks[0](port.success(0))
        assertSame(current, runtime.lastResult())
    }
    @Test fun mismatchedRunIdFromCurrentCallbackCannotPublish() {
        val (port, runtime) = setup(); runtime.captureOnce("org.example.target")
        port.callbacks[0](port.success(0).copy(run = port.success(0).run.copy(runId = port.ids[0] - 1)))
        assertNull(runtime.lastResult()); assertTrue(runtime.isProcessing())
    }
    @Test fun duplicateCompletionCannotReplaceTerminalResult() {
        val (port, runtime) = setup(); runtime.captureOnce("org.example.target")
        val first = port.success(0); port.callbacks[0](first); port.callbacks[0](port.failure(0, PerceptionFailure.OCR_FAILED))
        assertSame(first, runtime.lastResult())
    }
    @Test fun callbackAfterCloseCannotPublish() {
        val (port, runtime) = setup(); runtime.captureOnce("org.example.target"); runtime.close()
        port.callbacks[0](port.success(0)); assertNull(runtime.lastResult())
    }
    @Test fun previewMustBelongToCurrentRun() {
        assertTrue(BenchmarkPreviewPolicy.belongsToRun(42, 42))
        assertFalse(BenchmarkPreviewPolicy.belongsToRun(42, 41))
        assertFalse(BenchmarkPreviewPolicy.belongsToRun(42, null))
        assertFalse(BenchmarkPreviewPolicy.belongsToRun(0, 0))
    }
    @Test fun earlySafetyRejectionHasCurrentRunOcrAndSpatialNotRun() {
        val (port, runtime) = setup(); runtime.captureOnce("org.example.target")
        port.callbacks[0](port.failure(0, PerceptionFailure.SAFETY_REJECTED))
        val run = runtime.lastResult()!!.run
        assertEquals(port.ids[0], run.runId)
        assertEquals(PerceptionStageStatus.NOT_RUN, run.ocr.status)
        assertEquals(PerceptionStageStatus.NOT_RUN, run.spatialGraph.status)
        assertEquals("SAFETY_REJECTED", run.spatialGraph.reason)
    }
    @Test fun ocrFailureMakesSpatialNotRunWithOcrFailedReason() {
        val run = PerceptionRunDiagnostics(1).terminal(PerceptionFailure.OCR_FAILED)
        assertEquals(PerceptionStageStatus.NOT_RUN, run.spatialGraph.status)
        assertEquals("OCR_FAILED", run.spatialGraph.reason)
    }
    @Test fun cancelledStartedStageIsFailedWhileDownstreamStagesRemainNotRun() {
        val run = PerceptionRunDiagnostics(42, ocr = PerceptionStageDiagnostics(reason = "IN_PROGRESS"))
            .terminal(PerceptionFailure.CANCELLED)
        assertEquals(PerceptionStageStatus.FAILED, run.ocr.status)
        assertEquals("RUN_CANCELLED", run.ocr.reason)
        assertEquals(PerceptionStageStatus.NOT_RUN, run.spatialGraph.status)
        assertEquals("RUN_CANCELLED", run.spatialGraph.reason)
    }
    @Test fun spatialSuccessIncludesCountsAndSameRun() {
        val result = SpatialGraphStage().build(SpatialGraphFixtures.observedMenu(), 42)
        assertEquals(42L, result.run.runId)
        assertEquals(PerceptionStageStatus.SUCCESS, result.run.flatGraph.status)
        assertEquals(PerceptionStageStatus.SUCCESS, result.run.spatialGraph.status)
        assertEquals(result.spatialGraph!!.groups.size, result.run.spatialGraph.count)
        assertEquals(result.graph.elements.size, result.run.flatGraph.count)
        assertEquals(result.spatialGraph!!.contexts.size, result.run.spatialGraph.contextCount)
    }
    @Test fun spatialFailurePreservesFlatGraphAndReportsFailed() {
        val flat = SpatialGraphFixtures.observedMenu()
        val result = SpatialGraphStage(builder = { throw IllegalStateException("PRIVATE_FIELD_VALUE") }).build(flat, 42)
        assertEquals(flat.elements, result.graph.elements)
        assertEquals(PerceptionStageStatus.SUCCESS, result.run.flatGraph.status)
        assertEquals(PerceptionStageStatus.FAILED, result.run.spatialGraph.status)
        assertEquals("BUILD_FAILED", result.run.spatialGraph.reason)
        assertNull(result.spatialGraph); assertFalse(result.toString().contains("PRIVATE_FIELD_VALUE"))
    }
    @Test fun currentNotRunCannotDisplayPreviousRunGroups() {
        val (port, runtime) = setup(); runtime.captureOnce("org.example.target"); port.callbacks[0](port.success(0))
        runtime.captureOnce("org.example.target"); port.callbacks[1](port.failure(1, PerceptionFailure.SAFETY_REJECTED))
        val text = runtime.describe()
        assertTrue(text.contains("spatialStageStatus=NOT_RUN")); assertFalse(text.contains("Group #"))
        assertFalse(text.contains("Contexts (")); assertFalse(text.contains("Elements (first 40)"))
    }
    @Test fun formatterAlwaysPrintsRunAndStageStatusesEvenBeforeCapture() {
        val text = VisualPerceptionRuntime().describe()
        assertTrue(text.contains("runId=0")); assertTrue(text.contains("spatialStageStatus=NOT_RUN"))
        assertTrue(text.contains("Flat graph:\nstatus=NOT_RUN")); assertTrue(text.contains("Post-capture content safety:"))
        assertTrue(text.contains("safetyMetadataRetryCount=0"))
    }
    @Test fun formatterDisplaysSameIdForEveryStage() {
        val (port, runtime) = setup(); runtime.captureOnce("org.example.target"); port.callbacks[0](port.success(0))
        val text = runtime.describe()
        for (label in listOf("captureSafety", "startup", "stability", "screenshot", "ocr", "flatGraph", "spatialGraph", "preview"))
            assertTrue(text.contains("${label}RunId=${port.ids[0]}"))
        assertTrue(text.contains("spatialStageStatus=SUCCESS"))
    }
    @Test fun finalPublicationRejectionCanHonestlyRetainCurrentRunStageCounts() {
        val succeeded = SpatialGraphStage().build(SpatialGraphFixtures.observedMenu(), 42).run
        val rejected = succeeded.terminal(PerceptionFailure.SAFETY_REJECTED)
        assertEquals(PerceptionStageStatus.SUCCESS, rejected.ocr.status)
        assertEquals(PerceptionStageStatus.SUCCESS, rejected.spatialGraph.status)
        assertEquals(42L, rejected.runId)
        // Graph payloads and preview are not published by the terminal Failure.
    }
    @Test fun retryFormatterContainsOnlyStructuralDiagnostics() {
        val text = CaptureSafetyDiagnostics(metadataCaptureStatus = "ROOT_UNAVAILABLE").describe()
        assertTrue(text.contains("metadataCaptureStatus=ROOT_UNAVAILABLE"))
        assertFalse(text.contains("PRIVATE_FIELD_VALUE")); assertFalse(text.contains("data:image"))
        assertFalse(text.contains("base64")); assertFalse(text.contains("Bitmap@"))
    }
}
