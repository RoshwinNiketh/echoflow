package com.echoflow.v2

import com.echoflow.v2.model.*
import com.echoflow.v2.planner.*
import com.echoflow.v2.spatial.SpatialGraphStage
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class CurrentScreenPlannerTest {
    private fun source(runId: Long = 42, generation: Long = 2, text: String? = null): VisualPerceptionResult.Success {
        val original = SpatialGraphFixtures.observedMenu().copy(capturedAtEpochMs = 1000)
        val flat = if (text == null) original else original.copy(elements = original.elements.map {
            if (it.id == 4) it.copy(text = text) else it })
        return SpatialGraphStage().build(flat, runId).copy(diagnostics = CaptureDiagnostics("org.example.target", 35,
            chosenWindowId = 7, foregroundOwnership = ForegroundOwnership.TARGET,
            captureSafety = CaptureSafetyDiagnostics(decision = CaptureSafetyDecision.ALLOW_LOCAL_PERCEPTION,
                metadataComplete = true, inspectedNodeCount = 10),
            startup = LaunchDiagnostics(startupState = StartupState.COMPLETED, targetWindowGeneration = generation,
                currentWindowId = 7, finalFrameWindowId = 7, finalFrameGeneration = generation)))
    }
    private class Backend : V2Planner {
        val requests = mutableListOf<PlannerScreenRequest>()
        var response: String? = """{"action":"CLICK","elementId":9}"""
        var beforeReply: suspend () -> Unit = {}
        override suspend fun testV2Planner(): PlannerResult = PlannerParser.parse(response, PlannerTestFixture.validIds)
        override suspend fun planCurrentScreen(request: PlannerScreenRequest): PlannerResult {
            requests.add(request); beforeReply()
            return PlannerParser.parse(response, request.elementIds)
        }
    }
    private class Harness(private val initial: VisualPerceptionResult.Success) {
        var current: VisualPerceptionResult? = initial
        var now = 1000L
        var processing = false
        val backend = Backend()
        val planner = CurrentScreenPlanner(backend) {
            PlannerUiProjection.create(current, current?.run?.runId ?: 0, processing, now)
        }
        suspend fun plan(goal: String = "Add an ordinary item") = planner.plan(goal)
    }
    private fun failure(result: ScreenPlannerResult, reason: PlannerFailure) = assertEquals(PlannerResult.Failed(reason), result.result)

    @Test fun realProjectionGoalAndOnlySafeFieldsReachBackend() = runBlocking {
        val h = Harness(source()); val result = h.plan("Add a menu item")
        assertEquals(PlannerResult.Validated(PlannerProposal.Click(9)), result.result)
        val request = h.backend.requests.single()
        val payload = Json.parseToJsonElement(request.payload).jsonObject
        assertEquals(setOf("goal", "projection"), payload.keys)
        assertEquals("Add a menu item", payload.getValue("goal").jsonPrimitive.content)
        assertEquals(request.projectionJson, payload.getValue("projection").toString())
        assertEquals(42L, request.runId); assertEquals(2L, request.generation)
        val projection = payload.getValue("projection").jsonObject
        assertEquals(42L, projection.getValue("runId").jsonPrimitive.long)
        assertFalse(request.payload.contains("bounds")); assertFalse(request.payload.contains("windowId"))
        assertFalse(request.payload.contains("screenshot")); assertFalse(request.payload.contains("normalizedBounds"))
        assertFalse(request.payload.contains("timings")); assertFalse(request.payload.contains("targetPackage"))
        assertTrue(result.describe().contains("NOT EXECUTED")); assertTrue(result.describe().contains("runId=42"))
    }
    @Test fun inventedIdIsRejected() = runBlocking {
        val h = Harness(source()); h.backend.response = """{"action":"CLICK","elementId":999}"""
        failure(h.plan(), PlannerFailure.INVALID_ELEMENT_ID)
    }
    @Test fun runReplacedDuringSuspendedBackendCallCannotPublishOldId() = runBlocking {
        val h = Harness(source())
        val entered = CompletableDeferred<Unit>(); val resume = CompletableDeferred<Unit>()
        h.backend.beforeReply = { entered.complete(Unit); resume.await() }
        val pending = async { h.plan() }
        entered.await(); h.current = source(runId = 43); resume.complete(Unit)
        failure(pending.await(), PlannerFailure.STALE_RUN)
        assertEquals(1, h.backend.requests.size)
    }
    @Test fun changedGenerationRejectsEvenWhenRunIdAndElementIdsAreSame() = runBlocking {
        val h = Harness(source()); h.backend.beforeReply = { h.current = source(generation = 3) }
        failure(h.plan(), PlannerFailure.STALE_RUN)
    }
    @Test fun changedGraphContentWithSameIdentityIsRejected() = runBlocking {
        val h = Harness(source()); h.backend.beforeReply = { h.current = source(text = "Different ordinary item") }
        failure(h.plan(), PlannerFailure.STALE_RUN)
    }
    @Test fun graphExpiringDuringCallIsRejectedWithoutChangingAgeRule() = runBlocking {
        val h = Harness(source()); h.backend.beforeReply = { h.now += PlannerUiProjection.MAX_CAPTURE_AGE_MS + 1 }
        failure(h.plan(), PlannerFailure.STALE_RUN)
    }
    @Test fun newCaptureInProgressRejectsResponse() = runBlocking {
        val h = Harness(source()); h.backend.beforeReply = { h.processing = true }
        failure(h.plan(), PlannerFailure.STALE_RUN)
    }
    @Test fun malformedJsonCoordinatesAndExtraModelRunFieldsAreRejected() = runBlocking {
        for ((raw, reason) in listOf("invalid" to PlannerFailure.MALFORMED_RESPONSE,
            """{"action":"CLICK","elementId":9,"x":1,"y":2}""" to PlannerFailure.INVALID_FIELDS,
            """{"action":"CLICK","elementId":9,"runId":43}""" to PlannerFailure.INVALID_FIELDS)) {
            val h = Harness(source()); h.backend.response = raw
            failure(h.plan(), reason)
        }
    }
    @Test fun askUserAndScrollRemainValidProposalsOnly() = runBlocking {
        for ((raw, expected) in listOf("""{"action":"ASK_USER","message":"Which item?"}""" to PlannerProposal.AskUser("Which item?"),
            """{"action":"SCROLL","direction":"DOWN"}""" to PlannerProposal.Scroll(ScrollDirection.DOWN))) {
            val h = Harness(source()); h.backend.response = raw
            assertEquals(PlannerResult.Validated(expected), h.plan().result)
        }
    }
    @Test fun privacyBlockedProjectionPreventsBackendCall() = runBlocking {
        val h = Harness(source()); val value = h.current as VisualPerceptionResult.Success
        h.current = value.copy(diagnostics = value.diagnostics!!.copy(captureSafety = value.diagnostics!!.captureSafety.copy(
            decision = CaptureSafetyDecision.BLOCK)))
        failure(h.plan(), PlannerFailure.PRIVACY_REJECTED); assertTrue(h.backend.requests.isEmpty())
    }
    @Test fun absentGraphAndIncompleteGraphPreventBackendCall() = runBlocking {
        val h = Harness(source()); h.current = null
        failure(h.plan(), PlannerFailure.NO_CURRENT_GRAPH); assertTrue(h.backend.requests.isEmpty())
        val value = source()
        h.current = value.copy(run = value.run.copy(spatialGraph = value.run.spatialGraph.copy(status = PerceptionStageStatus.NOT_RUN)))
        failure(h.plan(), PlannerFailure.PROJECTION_REJECTED); assertTrue(h.backend.requests.isEmpty())
    }
    @Test fun privateOrBlankOrControlContainingGoalNeverLeavesDevice() = runBlocking {
        for (goal in listOf("", " ", "alice@example.org", "Password secret", "a".repeat(161), "line\nline")) {
            val h = Harness(source()); val result = h.plan(goal)
            assertTrue(result.result is PlannerResult.Failed); assertTrue(h.backend.requests.isEmpty())
            assertFalse(result.describe().contains(goal.takeIf { it.isNotBlank() } ?: "private payload"))
        }
    }
    @Test fun filteredAndOmittedIdsAreNotAcceptedAsClickTargets() = runBlocking {
        val h = Harness(source(text = "Password")); h.backend.response = """{"action":"CLICK","elementId":4}"""
        failure(h.plan(), PlannerFailure.INVALID_ELEMENT_ID)
        assertFalse(4 in h.backend.requests.single().elementIds)
    }
    @Test fun finalUiPublicationRechecksAfterWorkerValidation() = runBlocking {
        val h = Harness(source()); val completed = h.plan()
        assertTrue(completed.result is PlannerResult.Validated)
        h.current = source(runId = 43)
        failure(h.planner.revalidate(completed), PlannerFailure.STALE_RUN)
    }
    @Test fun backendExceptionIsBoundedAndCancellationIsPropagated() = runBlocking {
        val h = Harness(source()); h.backend.beforeReply = { throw IllegalStateException("PRIVATE RESPONSE") }
        val failed = h.plan(); failure(failed, PlannerFailure.BACKEND_UNAVAILABLE)
        assertFalse(failed.describe().contains("PRIVATE RESPONSE"))
        h.backend.beforeReply = { throw CancellationException("cancel") }
        try { h.plan(); fail("Cancellation must propagate") } catch (_: CancellationException) { }
    }
    @Test fun requestBytesAndIdSetStayImmutableAfterSourceChanges() = runBlocking {
        val h = Harness(source()); h.plan()
        val request = h.backend.requests.single(); val payload = request.payload
        h.current = source(runId = 43, text = "Different item")
        assertEquals(payload, request.payload); assertEquals(42L, request.runId)
        try { (request.elementIds as MutableSet<Int>).add(999); fail("IDs must be frozen") }
        catch (_: UnsupportedOperationException) { }
    }
    @Test fun deterministicFixtureStillHasOriginalIndependentGoalAndIds() = runBlocking {
        val json = Json.parseToJsonElement(PlannerTestFixture.privacyFilteredJson()!!).jsonObject
        assertEquals("Add Margherita", json.getValue("goal").jsonPrimitive.content)
        assertEquals(setOf(4, 6, 9, 13, 16, 17), PlannerTestFixture.validIds)
        val h = Harness(source())
        assertEquals(PlannerResult.Validated(PlannerProposal.Click(9)), h.backend.testV2Planner())
        assertTrue(h.backend.requests.isEmpty())
    }
}
