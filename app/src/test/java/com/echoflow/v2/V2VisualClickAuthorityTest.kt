package com.echoflow.v2

import com.echoflow.v2.execution.*
import com.echoflow.v2.model.*
import com.echoflow.v2.perception.CaptureImageGeometry
import com.echoflow.v2.perception.CapturePermission
import com.echoflow.v2.planner.*
import org.junit.Assert.*
import org.junit.Test

class V2VisualClickAuthorityTest {
    private val graph = SpatialGraphFixtures.graph(listOf(SpatialGraphFixtures.element(2, VisualRect(210, 80, 290, 120), "ADD")))
    private val request = PlannerScreenRequest.create("Ordinary goal", PlannerProjectionResult.Ready(
        PlannerUiView(42, 2, listOf(PlannerUiGroup(1, listOf(PlannerUiElement(2, "ADD"))))), 0))!!
    private val permission = CapturePermission(7, graph.captureBounds, graph.captureBounds, CaptureMode.WINDOW_API_34_PLUS)
    private val diagnostics = CaptureDiagnostics("org.example.target", 35, chosenWindowId = 7,
        chosenWindowBounds = graph.captureBounds, displayBounds = graph.captureBounds,
        foregroundOwnership = ForegroundOwnership.TARGET,
        geometry = CaptureImageGeometry.classify(graph.capturedImageWidth, graph.capturedImageHeight, permission))
    private fun ticket(flat: VisualUiGraph = graph, d: CaptureDiagnostics = diagnostics, id: Int = 2) = ClickTicket(request, id, flat, d)

    @Test fun validVisualBoxHasNoCanonicalNodeAuthorizationDependency() {
        val result = V2VisualClickAuthority.locate(ticket())
        assertNull(result.failure); assertTrue(result.bboxValid); assertTrue(result.centerValid)
        assertEquals(LocalClickPoint(250f, 100f), result.point)
    }
    @Test fun missingSelectedElementAndUnknownRequestIdRefuse() {
        assertEquals(ClickFailure.TARGET_MISSING, V2VisualClickAuthority.locate(ticket(graph.copy(elements = emptyList()))).failure)
        assertEquals(ClickFailure.TARGET_MISSING, V2VisualClickAuthority.locate(ticket(id = 99)).failure)
    }
    @Test fun invalidOutOfScreenAndOverflowSizedBoxesNeverProduceACenter() {
        for (bbox in listOf(VisualRect(10, 10, 10, 20), VisualRect(20, 20, 10, 10),
            VisualRect(-1, 0, 10, 10), VisualRect(0, 0, 1001, 20), VisualRect(0, 0, 10, 2001),
            VisualRect(Int.MIN_VALUE, Int.MIN_VALUE, Int.MAX_VALUE, Int.MAX_VALUE))) {
            val invalid = graph.copy(elements = listOf(graph.elements.single().copy(bounds = bbox)))
            val result = V2VisualClickAuthority.locate(ticket(invalid))
            assertEquals(ClickFailure.INVALID_BOUNDS, result.failure); assertNull(result.point); assertFalse(result.centerValid)
        }
    }
    @Test fun unverifiedScaleAndCoordinateSpaceRefuse() {
        for (flat in listOf(graph.copy(scaleX = .75), graph.copy(capturedImageWidth = 777)))
            assertEquals(ClickFailure.INVALID_BOUNDS, V2VisualClickAuthority.locate(ticket(flat)).failure)
        assertEquals(ClickFailure.INVALID_BOUNDS,
            V2VisualClickAuthority.locate(ticket(d = diagnostics.copy(geometry = null))).failure)
    }
    @Test fun changedDisplayAndMissingWindowRefuse() {
        assertEquals(ClickFailure.SAFETY_BLOCKED, V2VisualClickAuthority.locate(ticket(d = diagnostics.copy(
            displayBounds = VisualRect(0, 0, 999, 2000)))).failure)
        assertEquals(ClickFailure.STALE_WINDOW, V2VisualClickAuthority.locate(ticket(d = diagnostics.copy(chosenWindowId = null))).failure)
    }
    @Test fun maskedCaptureOrForeignCaptureOwnershipStillRefuses() {
        for (d in listOf(diagnostics.copy(maskedWindowCount = 1), diagnostics.copy(foregroundOwnership = ForegroundOwnership.FOREIGN)))
            assertEquals(ClickFailure.SAFETY_BLOCKED, V2VisualClickAuthority.locate(ticket(d = d)).failure)
    }
    @Test fun verifiedWindowCropUsesTheMappedVisualCenterDirectly() {
        val crop = VisualRect(100, 30, 900, 1830)
        val flat = graph.copy(captureBounds = crop, capturedImageWidth = 800, capturedImageHeight = 1800,
            processedWidth = 400, processedHeight = 900)
        val p = permission.copy(bounds = crop)
        val d = diagnostics.copy(chosenWindowBounds = crop,
            geometry = CaptureImageGeometry.classify(800, 1800, p))
        assertEquals(LocalClickPoint(250f, 100f), V2VisualClickAuthority.locate(ticket(flat, d)).point)
        val outside = flat.copy(elements = listOf(flat.elements.single().copy(bounds = VisualRect(10, 80, 90, 120))))
        assertEquals(ClickFailure.INVALID_BOUNDS, V2VisualClickAuthority.locate(ticket(outside, d)).failure)
    }
    @Test fun visualMetadataDoesNotExposeCoordinatesOrContent() {
        val state = VisualClickState(true, true, true, true, true, true, true, true, ClickGesture.COMPLETED)
        val log = V2ClickDiagnostics.text("TERMINAL", null, ticket(), 5000, visual = state)
        for (field in listOf("visualBboxValid", "visualCenterValid", "runCurrent", "generationCurrent", "windowSafe", "privacySafe", "serviceReady", "gestureDispatchAttempted"))
            assertTrue(log.contains("$field=true"))
        assertTrue(log.contains("gestureCallbackOutcome=COMPLETED")); assertTrue(log.contains("diagnosticOnly=false"))
        for (privateValue in listOf("ADD", "Ordinary goal", "250", "210", "290", "bounds", "LocalClickPoint", request.payload))
            assertFalse(log.contains(privateValue))
    }
}
