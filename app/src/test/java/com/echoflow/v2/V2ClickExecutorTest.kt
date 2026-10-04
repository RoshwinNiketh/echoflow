package com.echoflow.v2

import com.echoflow.accessibility.*
import com.echoflow.v2.execution.*
import com.echoflow.v2.model.*
import com.echoflow.v2.planner.*
import com.echoflow.v2.spatial.SpatialGraphStage
import org.junit.Assert.*
import org.junit.Test

class V2ClickExecutorTest {
    private fun source(run: Long = 42, generation: Long = 2, changed: Boolean = false): VisualPerceptionResult.Success {
        val graph = SpatialGraphFixtures.graph(listOf(
            SpatialGraphFixtures.element(1, VisualRect(20, 80, 180, 120), if (changed) "Different item" else "Ordinary item"),
            SpatialGraphFixtures.element(2, VisualRect(210, 80, 290, 120), "ADD"))).copy(capturedAtEpochMs = 1000)
        return SpatialGraphStage().build(graph, run).copy(diagnostics = CaptureDiagnostics("org.example.target", 35,
            chosenWindowId = 7, chosenWindowBounds = graph.captureBounds, displayBounds = graph.captureBounds,
            foregroundOwnership = ForegroundOwnership.TARGET,
            geometry = com.echoflow.v2.perception.CaptureImageGeometry.classify(graph.capturedImageWidth, graph.capturedImageHeight,
                com.echoflow.v2.perception.CapturePermission(7, graph.captureBounds, graph.captureBounds, CaptureMode.WINDOW_API_34_PLUS)),
            captureSafety = CaptureSafetyDiagnostics(decision = CaptureSafetyDecision.ALLOW_LOCAL_PERCEPTION,
                metadataComplete = true, inspectedNodeCount = 2),
            startup = LaunchDiagnostics(startupState = StartupState.COMPLETED, targetWindowGeneration = generation,
                currentWindowId = 7, finalFrameWindowId = 7, finalFrameGeneration = generation)))
    }
    private class Harness(val original: VisualPerceptionResult.Success) {
        var current: VisualPerceptionResult.Success? = original
        var now = 1000L
        var processing = false
        var conflict = false
        fun projection() = PlannerUiProjection.create(current, current?.run?.runId ?: 0, processing, now)
        val executor = V2ClickExecutor({ current }, ::projection, { conflict })
        val request = PlannerScreenRequest.create("Add ordinary item", projection() as PlannerProjectionResult.Ready)!!
        fun proposal(action: PlannerProposal = PlannerProposal.Click(2)) = ScreenPlannerResult(PlannerResult.Validated(action), request)
        var calls = 0
        var dispatches = 0
        var ticket: ClickTicket? = null
        var callback: ((ClickReport) -> Unit)? = null
        val fake = object : V2ClickPort {
            override fun arm(ticket: ClickTicket, report: (ClickReport) -> Unit) {
                calls++; this@Harness.ticket = ticket; callback = report
            }
            override fun cancel() { }
        }
        init { executor.port = fake }
        fun fire(snapshot: AccessibilitySnapshot = snapshot(original.graph)) {
            val t = ticket!!
            val session = AccessibilitySessionState.Active("session", "org.example.target", 1000)
            val failure = executor.check(t) ?: V2ClickGuard.visual(t, snapshot, session, now).failure
            if (failure != null) callback!!(executor.result(t, failure = failure))
            else {
                dispatches++
                callback!!(executor.result(t, gesture = ClickGesture.DISPATCHED))
                callback!!(executor.result(t, gesture = ClickGesture.COMPLETED))
            }
        }
    }
    private companion object {
        fun snapshot(graph: VisualUiGraph, sensitive: Boolean = false, missing: Boolean = false,
            moved: Boolean = false, actionable: Boolean = true, ambiguous: Boolean = false,
            session: String = "session", at: Long = 1000, incomplete: Boolean = false): AccessibilitySnapshot {
            var nodes = graph.elements.filterNot { missing && it.id == 2 }.map { element ->
                val b = element.bounds
                UiNodeDescriptor(element.id.toString(), "org.example.target", "TextView", null, element.text, null,
                    NodeBounds(b.left + if (moved) 500 else 0, b.top, b.right + if (moved) 500 else 0, b.bottom),
                    element.id == 2 && actionable, true, false, false, sensitive, true, listOf(0, element.id),
                    supportedActions = if (element.id == 2 && actionable) listOf(16) else emptyList())
            }
            if (ambiguous) nodes = nodes + nodes.last().copy(nodeId = "duplicate", childIndexPath = listOf(3))
            nodes = nodes + UiNodeDescriptor("row", "org.example.target", "View", null, null, null,
                NodeBounds(0, 60, 320, 140), false, true, false, false, false, true, listOf(0), supportedActions = emptyList())
            return AccessibilitySnapshot("snapshot", session, at, "org.example.target", "org.example.target", null,
                SnapshotTrigger.MANUAL_REQUEST, nodes, nodes, ScreenSignature("org.example.target", null, emptyList(), emptyList()),
                SnapshotMetrics(0, nodes.size, nodes.size, nodes.size, 1, true, incomplete,
                    if (incomplete) listOf(IncompleteReason.NODE_UNAVAILABLE) else emptyList(),
                    SnapshotTrigger.MANUAL_REQUEST, at, 0, nodes.size, 0, 1, 0))
        }
    }
    private fun reject(h: Harness, failure: ClickFailure) {
        h.executor.execute(); assertEquals(failure, h.executor.report?.failure); assertEquals(0, h.calls)
    }
    @Test fun validatedClickOnlyArmsAfterExplicitConsentAndResolvesLocalCenter() {
        val h = Harness(source()); h.executor.offer(h.proposal())
        assertTrue(h.executor.canExecute()); assertEquals(0, h.calls); assertEquals(0, h.dispatches)
        h.executor.execute(); assertEquals(ClickGesture.ARMED, h.executor.report?.gesture)
        val t = h.ticket!!
        assertEquals(LocalClickPoint(250f, 100f), V2ClickGuard.point(t.graph.elements.last().bounds, t.graph))
        h.fire(); assertEquals(ClickGesture.COMPLETED, h.executor.report?.gesture); assertEquals(1, h.dispatches)
        assertTrue(h.executor.report!!.describe().contains("App effect NOT VERIFIED"))
    }
    @Test fun staleRunRejects() {
        val h = Harness(source()); h.executor.offer(h.proposal()); h.current = source(run = 43)
        reject(h, ClickFailure.STALE_RUN_ID)
    }
    @Test fun changedGenerationRejects() {
        val h = Harness(source()); h.executor.offer(h.proposal()); h.current = source(generation = 3)
        reject(h, ClickFailure.STALE_GENERATION)
    }
    @Test fun changedCapturedWindowHasItsOwnFailureCode() {
        val h = Harness(source()); h.executor.offer(h.proposal()); val value = h.current!!
        h.current = value.copy(diagnostics = value.diagnostics!!.copy(chosenWindowId = 8))
        reject(h, ClickFailure.STALE_WINDOW)
    }
    @Test fun humanHandoffAndVerificationBudgetsRemainFinite() {
        assertEquals(5_000L, V2ClickTiming.RETURN_DELAY_MS); assertEquals(10_000L, V2ClickTiming.MAX_ARM_AGE_MS)
        assertNull(V2ClickTiming.scheduledFailure(5000)); assertNull(V2ClickTiming.scheduledFailure(10000))
        assertEquals(ClickFailure.DEADLINE_EXPIRED, V2ClickTiming.scheduledFailure(10001))
        assertEquals(ClickFailure.DEADLINE_EXPIRED, V2ClickTiming.scheduledFailure(4999))
    }
    @Test fun changedGraphRejects() {
        val h = Harness(source()); h.executor.offer(h.proposal()); h.current = source(changed = true)
        reject(h, ClickFailure.STALE_RUN)
    }
    @Test fun boundsChangedEvenWithIdenticalProjectionRejects() {
        val h = Harness(source()); h.executor.offer(h.proposal())
        val old = h.current!!; val flat = old.graph.copy(elements = old.graph.elements.map {
            if (it.id == 2) it.copy(bounds = VisualRect(200, 80, 300, 120)) else it })
        h.current = old.copy(graph = flat, spatialGraph = old.spatialGraph!!.copy(visualGraph = flat))
        assertEquals(h.request.projectionJson, (h.projection() as PlannerProjectionResult.Ready).view.compactJson())
        reject(h, ClickFailure.STALE_RUN)
    }
    @Test fun invalidAndOutOfScreenBoundsNeverProducePoint() {
        val graph = source().graph
        for (bounds in listOf(VisualRect(1, 1, 1, 5), VisualRect(4, 4, 2, 2), VisualRect(-1, 0, 10, 10),
            VisualRect(0, 0, 1001, 10), VisualRect(0, 1999, 10, 2001))) assertNull(V2ClickGuard.point(bounds, graph))
    }
    @Test fun resolverExplicitlyRejectsMissingTargetAndInvalidBbox() {
        val h = Harness(source()); val ready = h.projection()
        for ((graph, failure) in listOf(h.original.graph.copy(elements = h.original.graph.elements.take(1)) to ClickFailure.TARGET_MISSING,
            h.original.graph.copy(elements = h.original.graph.elements.map {
                if (it.id == 2) it.copy(bounds = VisualRect(0, 0, 0, 0)) else it }) to ClickFailure.INVALID_BOUNDS)) {
            val ticket = ClickTicket(h.request, 2, graph, h.original.diagnostics!!)
            assertEquals(failure, V2ClickGuard.resolve(ticket, h.original.copy(graph = graph), ready))
        }
    }
    @Test fun inventedIdAndNoGraphCannotBecomePending() {
        val h = Harness(source()); h.executor.offer(h.proposal(PlannerProposal.Click(999)))
        reject(h, ClickFailure.NO_PROPOSAL)
        h.current = null; h.executor.offer(h.proposal()); reject(h, ClickFailure.NO_PROPOSAL)
    }
    @Test fun askUserAndScrollCannotExecute() {
        for (action in listOf(PlannerProposal.AskUser("Which item?"), PlannerProposal.Scroll(ScrollDirection.DOWN))) {
            val h = Harness(source()); h.executor.offer(h.proposal(action)); assertFalse(h.executor.canExecute())
            reject(h, ClickFailure.NO_PROPOSAL)
        }
    }
    @Test fun deterministicFixtureHasNoRealRequestAuthority() {
        val h = Harness(source()); h.executor.offer(ScreenPlannerResult(PlannerResult.Validated(PlannerProposal.Click(2))))
        reject(h, ClickFailure.NO_PROPOSAL)
    }
    @Test fun consumedProposalCannotExecuteTwiceOrBeReoffered() {
        val h = Harness(source()); val proposal = h.proposal(); h.executor.offer(proposal); h.executor.execute()
        h.executor.execute(); assertEquals(1, h.calls); h.fire(); h.executor.execute()
        assertEquals(ClickFailure.NO_PROPOSAL, h.executor.report?.failure); assertEquals(1, h.dispatches)
        h.executor.offer(proposal); assertFalse(h.executor.canExecute())
        h.executor.execute(); assertEquals(1, h.calls)
    }
    @Test fun missingServiceConsumesAttempt() {
        val h = Harness(source()); h.executor.offer(h.proposal()); h.executor.port = null
        reject(h, ClickFailure.SERVICE_UNAVAILABLE); h.executor.port = h.fake
        reject(h, ClickFailure.NO_PROPOSAL)
    }
    @Test fun v1ConflictRejectsAndConsumes() {
        val h = Harness(source()); h.executor.offer(h.proposal()); h.conflict = true
        reject(h, ClickFailure.EXECUTION_CONFLICT)
    }
    @Test fun expiryAndProcessingReject() {
        for (processing in listOf(false, true)) {
            val h = Harness(source()); h.executor.offer(h.proposal()); h.processing = processing
            if (!processing) h.now += PlannerUiProjection.MAX_CAPTURE_AGE_MS + 1
            reject(h, ClickFailure.STALE_RUN)
        }
    }
    @Test fun graphReplacementDuringArmedDelayPreventsGesture() {
        val h = Harness(source()); h.executor.offer(h.proposal()); h.executor.execute(); h.current = source(run = 43)
        h.fire(); assertEquals(ClickFailure.STALE_RUN_ID, h.executor.report?.failure); assertEquals(0, h.dispatches)
    }
    @Test fun freshPrivacyBlockedStatePreventsGesture() {
        val h = Harness(source()); h.executor.offer(h.proposal()); h.executor.execute()
        h.fire(snapshot(h.original.graph, sensitive = true))
        assertEquals(ClickFailure.SAFETY_BLOCKED, h.executor.report?.failure); assertEquals(0, h.dispatches)
    }
    @Test fun missingMovedAmbiguousOrNonActionableCanonicalLabelsDoNotBlockVisualClick() {
        val graph = source().graph
        for (snapshot in listOf(snapshot(graph, missing = true), snapshot(graph, moved = true),
            snapshot(graph, ambiguous = true), snapshot(graph, actionable = false))) {
            val h = Harness(source()); h.executor.offer(h.proposal()); h.executor.execute(); h.fire(snapshot)
            assertNull(h.executor.report?.failure); assertEquals(1, h.dispatches)
        }
    }
    @Test fun inaccessibleOrChangedOrdinaryCanonicalTextIsNotVisualLocationAuthority() {
        val h = Harness(source()); h.executor.offer(h.proposal()); h.executor.execute()
        h.fire(snapshot(source(changed = true).graph))
        assertNull(h.executor.report?.failure); assertEquals(1, h.dispatches)
    }
    @Test fun singleCurrentActionableAncestorCanGroundNonActionableLabel() {
        val h = Harness(source()); h.executor.offer(h.proposal()); h.executor.execute()
        val plain = snapshot(h.original.graph, actionable = false)
        val parent = plain.nodes.last().copy(nodeId = "parent", clickable = true, supportedActions = listOf(16))
        val nodes = plain.nodes.dropLast(1) + parent
        val fresh = AccessibilitySnapshot(plain.snapshotId, plain.sessionId, plain.capturedAtEpochMs,
            plain.targetPackage, plain.foregroundPackage, null, plain.trigger, nodes, nodes, plain.screenSignature, plain.metrics)
        h.fire(fresh); assertEquals(1, h.dispatches); assertEquals(ClickGesture.COMPLETED, h.executor.report?.gesture)
    }
    @Test fun cancelledTransportDoesNotRetryOrClaimEffectSuccess() {
        val h = Harness(source()); h.executor.offer(h.proposal()); h.executor.execute()
        h.callback!!(h.executor.result(h.ticket!!, gesture = ClickGesture.CANCELLED))
        assertFalse(h.executor.busy); assertEquals(ClickGesture.CANCELLED, h.executor.report?.gesture)
        h.executor.execute(); assertEquals(1, h.calls); assertEquals(0, h.dispatches)
    }
    @Test fun staleWrongSessionOrIncompleteCanonicalSnapshotFailsSafety() {
        val graph = source().graph
        for (snapshot in listOf(snapshot(graph, session = "other"), snapshot(graph, at = 3000), snapshot(graph, incomplete = true))) {
            val h = Harness(source()); h.executor.offer(h.proposal()); h.executor.execute(); h.fire(snapshot)
            assertEquals(ClickFailure.SAFETY_BLOCKED, h.executor.report?.failure); assertEquals(0, h.dispatches)
        }
    }
    @Test fun invalidationRevokesArmedTokenAndLateCallbacksCannotPublishSuccess() {
        val h = Harness(source()); h.executor.offer(h.proposal()); h.executor.execute(); val ticket = h.ticket!!
        h.executor.invalidate(); assertFalse(h.executor.authorized(ticket)); h.fire()
        assertEquals(ClickFailure.CANCELLED, h.executor.report?.failure); assertEquals(0, h.dispatches)
    }
    @Test fun localCoordinatesDoNotChangePlannerPayloadOrParser() {
        val h = Harness(source()); h.executor.offer(h.proposal()); h.executor.execute()
        val payload = h.request.payload; h.fire(); assertEquals(payload, h.request.payload)
        for (field in listOf("x", "y", "bbox", "tapPoint", "normalizedBounds")) {
            assertFalse(payload.contains("\"$field\""))
            assertEquals(PlannerResult.Failed(PlannerFailure.INVALID_FIELDS),
                PlannerParser.parse("""{"action":"CLICK","elementId":2,"$field":1}""", h.request.elementIds))
        }
    }
    @Test fun dispatcherExceptionIsBoundedAndConsumesWithoutRetry() {
        val h = Harness(source()); h.executor.port = object : V2ClickPort {
            override fun arm(ticket: ClickTicket, report: (ClickReport) -> Unit) { throw IllegalStateException("private text") }
            override fun cancel() { }
        }
        h.executor.offer(h.proposal()); h.executor.execute()
        assertEquals(ClickFailure.DISPATCH_FAILED, h.executor.report?.failure)
        assertFalse(h.executor.report!!.describe().contains("private text"))
        h.executor.execute(); assertEquals(ClickFailure.NO_PROPOSAL, h.executor.report?.failure)
    }
    private fun geometrySource(): VisualPerceptionResult.Success {
        val value = source(); val graph = value.graph
        val permission = com.echoflow.v2.perception.CapturePermission(7, graph.captureBounds,
            graph.captureBounds, CaptureMode.WINDOW_API_34_PLUS)
        return value.copy(diagnostics = value.diagnostics!!.copy(geometry =
            com.echoflow.v2.perception.CaptureImageGeometry.classify(graph.capturedImageWidth, graph.capturedImageHeight, permission)))
    }
    private fun unanchoredSnapshot(value: VisualPerceptionResult.Success): AccessibilitySnapshot {
        val original = snapshot(value.graph)
        val nodes = original.nodes.filterNot { it.nodeId == "1" }
        return AccessibilitySnapshot(original.snapshotId, original.sessionId, original.capturedAtEpochMs,
            original.targetPackage, original.foregroundPackage, original.windowClassName, original.trigger,
            nodes, nodes, original.screenSignature, original.metrics)
    }
    @Test fun visualBboxStillConsumesOneProposalAndCannotDispatchTwice() {
        val h = Harness(geometrySource()); h.executor.offer(h.proposal()); h.executor.execute()
        h.fire(unanchoredSnapshot(h.original)); assertEquals(1, h.dispatches)
        assertEquals(ClickGesture.COMPLETED, h.executor.report?.gesture)
        h.executor.execute(); assertEquals(ClickFailure.NO_PROPOSAL, h.executor.report?.failure)
        assertEquals(1, h.dispatches)
    }
    @Test fun staleIdentityDuringArmingRejectsBeforeAnOtherwiseValidVisualClick() {
        for (failure in listOf(ClickFailure.STALE_RUN_ID, ClickFailure.STALE_GENERATION, ClickFailure.STALE_WINDOW)) {
            val h = Harness(geometrySource()); h.executor.offer(h.proposal()); h.executor.execute()
            val value = h.original
            h.current = when (failure) {
                ClickFailure.STALE_RUN_ID -> value.copy(run = value.run.copy(runId = 43))
                ClickFailure.STALE_GENERATION -> value.copy(diagnostics = value.diagnostics!!.copy(
                    startup = value.diagnostics.startup.copy(targetWindowGeneration = 3)))
                else -> value.copy(diagnostics = value.diagnostics!!.copy(chosenWindowId = 8))
            }
            h.fire(unanchoredSnapshot(value)); assertEquals(failure, h.executor.report?.failure)
            assertEquals(0, h.dispatches)
        }
    }
    @Test fun independentClickableWrappersAndOverlappingActionsDoNotAuthorizeOrBlockVisualLocation() {
        val h = Harness(source()); h.executor.offer(h.proposal()); h.executor.execute()
        val original = snapshot(h.original.graph, ambiguous = true)
        val wrappers = listOf(original.nodes.last().copy(nodeId = "clickable parent", clickable = true, supportedActions = listOf(16)),
            original.nodes.last().copy(nodeId = "other action", childIndexPath = listOf(8), clickable = true, supportedActions = listOf(16)))
        val nodes = original.nodes + wrappers
        val fresh = AccessibilitySnapshot(original.snapshotId, original.sessionId, original.capturedAtEpochMs,
            original.targetPackage, original.foregroundPackage, null, original.trigger, nodes, nodes, original.screenSignature, original.metrics)
        h.fire(fresh); assertEquals(1, h.dispatches); assertNull(h.executor.report?.failure)
    }
    @Test fun visualPointStaysAtRetainedOcrCenterDespiteMovedCanonicalNodes() {
        val h = Harness(source()); h.executor.offer(h.proposal()); h.executor.execute()
        val session = AccessibilitySessionState.Active("session", "org.example.target", 1000)
        val result = V2ClickGuard.visual(h.ticket!!, snapshot(h.original.graph, moved = true), session, 1000)
        assertNull(result.failure); assertEquals(LocalClickPoint(250f, 100f), result.point)
    }
}
