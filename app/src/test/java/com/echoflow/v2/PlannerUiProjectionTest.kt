package com.echoflow.v2

import com.echoflow.v2.model.*
import com.echoflow.v2.planner.*
import com.echoflow.v2.runtime.*
import com.echoflow.v2.spatial.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class PlannerUiProjectionTest {
    private fun menu() = SpatialGraphFixtures.graph(listOf(
        SpatialGraphFixtures.element(4, VisualRect(10, 100, 210, 130), "Margherita"),
        SpatialGraphFixtures.element(6, VisualRect(10, 150, 120, 180), "₹149"),
        SpatialGraphFixtures.element(9, VisualRect(10, 200, 120, 230), "ADD"),
        SpatialGraphFixtures.element(13, VisualRect(10, 1200, 260, 1230), "Margherita Ultimate"),
        SpatialGraphFixtures.element(16, VisualRect(10, 1250, 120, 1280), "₹228"),
        SpatialGraphFixtures.element(17, VisualRect(10, 1300, 120, 1330), "ADD")))
    private fun result(flat: VisualUiGraph = menu(), runId: Long = 42): VisualPerceptionResult.Success {
        val built = SpatialGraphStage().build(flat, runId)
        return built.copy(diagnostics = CaptureDiagnostics("org.example.target", 35, chosenWindowId = 7,
            foregroundOwnership = ForegroundOwnership.TARGET,
            captureSafety = CaptureSafetyDiagnostics(decision = CaptureSafetyDecision.ALLOW_LOCAL_PERCEPTION,
                metadataComplete = true, inspectedNodeCount = 10),
            startup = LaunchDiagnostics(startupState = StartupState.COMPLETED, targetWindowGeneration = 2,
                currentWindowId = 7, finalFrameWindowId = 7, finalFrameGeneration = 2)))
    }
    private fun project(value: VisualPerceptionResult? = result(), currentId: Long = 42, processing: Boolean = false,
        now: Long = 1) = PlannerUiProjection.create(value, currentId, processing, now)
    private fun ready(value: VisualPerceptionResult.Success = result()) = project(value) as PlannerProjectionResult.Ready
    private fun rejected(value: VisualPerceptionResult?, reason: PlannerProjectionFailure, currentId: Long = 42,
        processing: Boolean = false, now: Long = 1) = assertEquals(PlannerProjectionResult.Unavailable(reason), project(value, currentId, processing, now))
    private fun withSpatial(value: VisualPerceptionResult.Success, spatial: SpatialUiGraph): VisualPerceptionResult.Success {
        val replaced = value.copy(graph = spatial.visualGraph, spatialGraph = spatial)
        return replaced.copy(run = PerceptionRunDiagnostics.completed(value.run.runId, replaced))
    }

    @Test fun stableOrderingIgnoresSourceContainerOrdering() {
        val original = result()
        val spatial = original.spatialGraph!!
        val shuffled = spatial.copy(groups = spatial.groups.reversed().map { it.copy(memberIds = it.memberIds.reversed()) },
            contexts = spatial.contexts.reversed(), relations = spatial.relations.reversed())
        assertEquals(ready(original).view.compactJson(), ready(withSpatial(original, shuffled)).view.compactJson())
    }
    @Test fun distinctRegionsAndRepeatedAddLabelsRemainDistinctIds() {
        val groups = ready().view.groups
        assertEquals(2, groups.size)
        assertEquals(listOf(4, 6, 9), groups[0].elements.map { it.id })
        assertEquals(listOf(13, 16, 17), groups[1].elements.map { it.id })
        assertEquals(listOf(9, 17), groups.flatMap { it.elements }.filter { it.text == "ADD" }.map { it.id })
        assertEquals("Margherita", groups[0].elements.first().text)
        assertEquals("Margherita Ultimate", groups[1].elements.first().text)
    }
    @Test fun boundedNearbyAndAssociationContextUsesExistingEvidence() {
        val source = result(SpatialGraphFixtures.longGraph())
        val view = ready(source).view
        assertEquals(PlannerUiProjection.MAX_ELEMENTS, view.groups.sumOf { it.elements.size })
        assertEquals(168, view.omittedElements)
        val retainedIds = view.groups.flatMap { it.elements }.map { it.id }.toSet()
        for (element in view.groups.flatMap { it.elements }) {
            val context = source.spatialGraph!!.contexts.first { it.elementId == element.id }
            assertEquals(context.nearbyIds.filter { it in retainedIds }.distinct().take(4), element.near)
            assertEquals(context.associationCandidates.map { it.id }.filter { it in retainedIds }.distinct().take(4), element.associations)
            assertTrue(element.near.size <= 4); assertTrue(element.associations.size <= 4)
            assertTrue(listOfNotNull(element.left, element.right, element.above, element.below).all { it in retainedIds })
        }
    }
    @Test fun onlySafeSemanticFieldsAreSerialized() {
        val node = Json.parseToJsonElement(ready().view.compactJson())
        val keys = mutableSetOf<String>()
        fun collect(value: JsonElement) {
            when (value) {
                is JsonObject -> { keys.addAll(value.keys); value.values.forEach(::collect) }
                is JsonArray -> value.forEach(::collect)
                else -> Unit
            }
        }
        collect(node)
        assertTrue(keys.all { it in setOf("runId", "generation", "groups", "elements", "id", "text", "near",
            "associations", "left", "right", "above", "below", "omittedElements") })
        assertFalse(keys.any { it in setOf("x", "y", "bounds", "bbox", "normalizedBounds", "screenWidth",
            "windowId", "targetPackage", "score", "relations", "timings", "bitmap", "image") })
    }
    @Test fun privateTextsAreRemovedAndTheirReferencesArePruned() {
        for (text in listOf("Password", "OTP", "Verification code", "CVV", "CVC", "UPI PIN", "Card number",
            "Confirm payment", "Verify your identity", "alice@example.org", "123456")) {
            val flat = menu().let { it.copy(elements = it.elements.map { e -> if (e.id == 4) e.copy(text = text) else e }) }
            val projection = ready(result(flat))
            assertEquals(1, projection.filteredElements)
            val elements = projection.view.groups.flatMap { it.elements }
            assertFalse(elements.any { it.id == 4 }); assertFalse(projection.view.compactJson().contains(text))
            assertTrue(elements.all { 4 !in it.near && 4 !in it.associations &&
                4 !in listOfNotNull(it.left, it.right, it.above, it.below) })
        }
    }
    @Test fun allPrivateOrBlankTextCannotProduceInput() {
        val private = menu().let { it.copy(elements = it.elements.map { e -> e.copy(text = "password") }) }
        rejected(result(private), PlannerProjectionFailure.NO_SAFE_ELEMENTS)
    }
    @Test fun sensitiveCaptureBlocksEvenIfOcrTextLooksOrdinary() {
        val source = result()
        val diag = source.diagnostics!!
        for (safety in listOf(diag.captureSafety.copy(decision = CaptureSafetyDecision.BLOCK),
            diag.captureSafety.copy(metadataComplete = false), diag.captureSafety.copy(passwordNodeCount = 1),
            diag.captureSafety.copy(otpBoundaryDetected = true), diag.captureSafety.copy(paymentBoundaryDetected = true),
            diag.captureSafety.copy(authenticationBoundaryDetected = true), diag.captureSafety.copy(secureWindowDetected = true)))
            rejected(source.copy(diagnostics = diag.copy(captureSafety = safety)), PlannerProjectionFailure.SAFETY_REJECTED)
    }
    @Test fun editableAndSensitiveProvenanceMissingFailsClosed() {
        val source = result(); val diag = source.diagnostics!!
        for (safety in listOf(diag.captureSafety.copy(editableNodeCount = 1), diag.captureSafety.copy(focusedEditableCount = 1),
            diag.captureSafety.copy(sensitiveNodeCount = 1), diag.captureSafety.copy(dataSensitiveNodeCount = 1)))
            rejected(source.copy(diagnostics = diag.copy(captureSafety = safety)), PlannerProjectionFailure.PRIVACY_PROVENANCE_UNAVAILABLE)
    }
    @Test fun unavailableFailedOrInProgressRunHasNoProjection() {
        rejected(null, PlannerProjectionFailure.NO_CURRENT_GRAPH)
        assertEquals(PlannerProjectionResult.Unavailable(PlannerProjectionFailure.NO_CURRENT_GRAPH, PerceptionFailure.SAFETY_REJECTED),
            project(VisualPerceptionResult.Failure(PerceptionFailure.SAFETY_REJECTED, "Private")))
        rejected(result(), PlannerProjectionFailure.NO_CURRENT_GRAPH, processing = true)
        assertFalse(project(null).describe().contains("Private"))
    }
    @Test fun mismatchedOrMissingRunIdentityFailsClosed() {
        rejected(result(), PlannerProjectionFailure.STALE_RUN, currentId = 43)
        rejected(result(runId = 0), PlannerProjectionFailure.STALE_RUN, currentId = 0)
    }
    @Test fun incompleteStageOrTruncatedFlatGraphFailsClosed() {
        val value = result()
        rejected(value.copy(run = value.run.copy(spatialGraph = value.run.spatialGraph.copy(status = PerceptionStageStatus.NOT_RUN))),
            PlannerProjectionFailure.INCOMPLETE_RUN)
        rejected(result(menu().copy(truncatedElements = 1)), PlannerProjectionFailure.INCOMPLETE_RUN)
        rejected(value.copy(spatialGraph = null), PlannerProjectionFailure.INCOMPLETE_RUN)
    }
    @Test fun finalAndCurrentGenerationAndWindowMustMatch() {
        val value = result(); val diag = value.diagnostics!!
        for (startup in listOf(diag.startup.copy(finalFrameGeneration = 1), diag.startup.copy(targetWindowGeneration = 0),
            diag.startup.copy(finalFrameWindowId = 8), diag.startup.copy(startupState = StartupState.FINALIZING)))
            rejected(value.copy(diagnostics = diag.copy(startup = startup)), PlannerProjectionFailure.STALE_RUN)
    }
    @Test fun freshnessBoundaryAndFutureTimestampsFailClosed() {
        assertTrue(project(now = 1 + PlannerUiProjection.MAX_CAPTURE_AGE_MS) is PlannerProjectionResult.Ready)
        rejected(result(), PlannerProjectionFailure.STALE_RUN, now = 2 + PlannerUiProjection.MAX_CAPTURE_AGE_MS)
        rejected(result(), PlannerProjectionFailure.STALE_RUN, now = 0)
    }
    @Test fun exactRunAndGenerationAreCarriedWithoutWindowIdentity() {
        val view = ready().view
        assertEquals(42L, view.runId); assertEquals(2L, view.generation)
        assertFalse(view.compactJson().contains("Window"))
    }
    @Test fun largePairwiseRelationSetsAreNotSerializedOrTraversedForProjection() {
        val value = result(SpatialGraphFixtures.longGraph())
        val spatial = value.spatialGraph!!
        assertTrue(spatial.relations.size > 200)
        val huge = spatial.copy(relations = List(100) { spatial.relations }.flatten())
        val expected = ready(value).view.compactJson()
        val projected = ready(withSpatial(value, huge)).view.compactJson()
        assertEquals(expected, projected); assertTrue(projected.length <= PlannerUiProjection.MAX_JSON_CHARS)
        assertFalse(projected.contains("relations"))
    }
    @Test fun brokenMembershipAndUnknownReferencesAreRejected() {
        val source = result(); val spatial = source.spatialGraph!!
        rejected(withSpatial(source, spatial.copy(groups = spatial.groups.map { it.copy(memberIds = it.memberIds + 999) })),
            PlannerProjectionFailure.INCONSISTENT_GRAPH)
        rejected(withSpatial(source, spatial.copy(contexts = spatial.contexts.map { it.copy(nearestLeftId = 999) })),
            PlannerProjectionFailure.INCONSISTENT_GRAPH)
    }
    @Test fun mismatchedFlatGraphOrMissingSafetyCannotBypassBoundary() {
        val source = result()
        rejected(source.copy(diagnostics = null), PlannerProjectionFailure.SAFETY_REJECTED)
        rejected(source.copy(spatialGraph = source.spatialGraph!!.copy(visualGraph = source.graph.copy(targetPackage = "other"))),
            PlannerProjectionFailure.INCONSISTENT_GRAPH)
    }
    @Test fun runtimeAtomicallyRejectsOldGraphAtNewRunStartAndNeverCallsPortForInspection() {
        val callbacks = mutableListOf<(VisualPerceptionResult) -> Unit>()
        val ids = mutableListOf<Long>()
        var captures = 0
        val runtime = VisualPerceptionRuntime().apply { port = object : VisualPerceptionPort {
            override fun captureOnce(targetPackage: String, callback: (VisualPerceptionResult) -> Unit) = error("Run ID required")
            override fun captureOnce(targetPackage: String, runId: Long, callback: (VisualPerceptionResult) -> Unit) {
                captures++; ids.add(runId); callbacks.add(callback)
            }
            override fun cancel() = Unit
        } }
        assertTrue(runtime.plannerProjection() is PlannerProjectionResult.Unavailable)
        assertEquals(0, captures)
        runtime.captureOnce("org.example.target")
        val current = menu().copy(capturedAtEpochMs = System.currentTimeMillis())
        callbacks[0](result(current, ids[0]))
        assertTrue(runtime.plannerProjection() is PlannerProjectionResult.Ready)
        assertEquals(1, captures)
        runtime.captureOnce("org.example.target")
        assertTrue(runtime.plannerProjection() is PlannerProjectionResult.Unavailable)
        callbacks[0](result(current, ids[0]))
        assertTrue(runtime.plannerProjection() is PlannerProjectionResult.Unavailable)
        runtime.close(); assertTrue(runtime.plannerProjection() is PlannerProjectionResult.Unavailable)
    }
    @Test fun displayIsLocalOnlyNotExecutedAndDoesNotEchoRejectedContent() {
        assertTrue(ready().describe().startsWith("LOCAL ONLY — NOT SENT TO GEMINI\nNOT EXECUTED"))
        val failed = PlannerProjectionResult.Unavailable(PlannerProjectionFailure.SAFETY_REJECTED).describe()
        assertTrue(failed.contains("No current valid V2 spatial graph")); assertTrue(failed.contains("NOT EXECUTED"))
        assertFalse(failed.contains("password"))
    }
}
