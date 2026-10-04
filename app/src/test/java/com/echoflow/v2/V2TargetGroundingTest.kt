package com.echoflow.v2

import com.echoflow.accessibility.*
import com.echoflow.v2.execution.*
import com.echoflow.v2.model.*
import com.echoflow.v2.planner.*
import com.echoflow.v2.perception.CaptureImageGeometry
import com.echoflow.v2.perception.CapturePermission
import org.junit.Assert.*
import org.junit.Test

/** Neutral synthetic rows; IDs have no relationship to a physical app or live planner ID. */
class V2TargetGroundingTest {
    private val pkg = "org.example.target"
    private val ready = PlannerProjectionResult.Ready(PlannerUiView(42, 2, listOf(
        PlannerUiGroup(1, listOf(PlannerUiElement(101, "Ordinary alpha item"), PlannerUiElement(102, "ADD"))),
        PlannerUiGroup(2, listOf(PlannerUiElement(201, "Ordinary beta item"), PlannerUiElement(202, "ADD"))))), 0)
    private val graph = SpatialGraphFixtures.graph(listOf(
        SpatialGraphFixtures.element(101, VisualRect(20, 40, 180, 70), "Ordinary alpha item"),
        SpatialGraphFixtures.element(102, VisualRect(250, 80, 300, 120), "ADD"),
        SpatialGraphFixtures.element(201, VisualRect(20, 240, 180, 270), "Ordinary beta item"),
        SpatialGraphFixtures.element(202, VisualRect(250, 280, 300, 320), "ADD")), 1000, 1000)
    private val request = PlannerScreenRequest.create("Add ordinary alpha item", ready)!!
    private val ticket = ClickTicket(request, 102, graph, CaptureDiagnostics(pkg, 35))

    private fun node(path: List<Int>, bounds: NodeBounds, text: String? = null, clickable: Boolean = false,
        description: String? = null) = UiNodeDescriptor(path.joinToString("."), pkg, "View", null, text, description,
        bounds, clickable, true, false, false, false, true, path, supportedActions = if (clickable) listOf(16) else emptyList())
    private fun rows(offset: Int = 0, ownLabels: Boolean = false): List<UiNodeDescriptor> {
        val result = mutableListOf(node(emptyList(), NodeBounds(0, 0, 1000, 1000)))
        for ((row, name) in listOf(0 to "Ordinary alpha item", 1 to "Ordinary beta item")) {
            val top = 20 + row * 200 + offset
            result += node(listOf(row), NodeBounds(10, top, 400, top + 140))
            result += node(listOf(row, 0), NodeBounds(20, top + 20, 180, top + 50), name)
            result += node(listOf(row, 1), NodeBounds(240, top + 50, 320, top + 110),
                if (ownLabels) "ADD" else null, clickable = true)
            result += node(listOf(row, 1, 0), NodeBounds(250, top + 60, 300, top + 100), "ADD")
        }
        return result
    }
    private fun snapshot(nodes: List<UiNodeDescriptor>) = AccessibilitySnapshot("snapshot", "session", 1000, pkg, pkg, null,
        SnapshotTrigger.MANUAL_REQUEST, nodes, nodes, ScreenSignature(pkg, null, emptyList(), emptyList()),
        SnapshotMetrics(0, nodes.size, nodes.size, nodes.size, 3, true, false, emptyList(),
            SnapshotTrigger.MANUAL_REQUEST, 1000, 0, nodes.size, 0, 2, 0))
    private fun resolve(nodes: List<UiNodeDescriptor>, selected: ClickTicket = ticket) = V2TargetGrounding.resolve(selected, snapshot(nodes))

    @Test fun descendantLabelsAndUniqueRowAnchorDisambiguateRepeatedControls() {
        val result = resolve(rows())
        assertNull(result.failure); assertEquals(listOf(0, 1), result.target!!.childIndexPath)
        assertEquals(2, result.candidateCount); assertEquals(1, result.anchorCount); assertEquals(1, result.matchedAnchorCount)
    }
    @Test fun groupBResolvesItsOwnControlSeparately() {
        val selected = ClickTicket(request, 202, graph, ticket.diagnostics)
        val result = resolve(rows(), selected)
        assertNull(result.failure); assertEquals(listOf(1, 1), result.target!!.childIndexPath)
        assertEquals(2, result.groupId); assertEquals(1, result.remainingCandidateCount)
    }
    @Test fun unrelatedSameGroupCaptionDoesNotVetoAProvenProductRow() {
        val extra = PlannerUiElement(103, "Unrelated caption")
        val view = ready.view.copy(groups = ready.view.groups.map { if (it.id == 1) it.copy(elements = it.elements + extra) else it })
        val extended = PlannerScreenRequest.create("Add ordinary alpha item", PlannerProjectionResult.Ready(view, 0))!!
        val flat = graph.copy(elements = graph.elements + SpatialGraphFixtures.element(103, VisualRect(700, 700, 900, 730), extra.text))
        val result = resolve(rows(), ClickTicket(extended, 102, flat, ticket.diagnostics))
        assertNull(result.failure); assertEquals(2, result.anchorCount); assertEquals(1, result.usableAnchorCount)
        assertEquals(1, result.remainingCandidateCount)
    }
    @Test fun selectedSameGroupLinksExcludeAnUnrelatedButActionableRegionInTheSameCoarseGroup() {
        val elements = ready.view.groups.flatMap { it.elements }.map {
            if (it.id == 102) it.copy(associations = listOf(101), near = listOf(101), above = 101) else it }
        val view = ready.view.copy(groups = listOf(PlannerUiGroup(1, elements)))
        val contextual = PlannerScreenRequest.create("Add ordinary alpha item", PlannerProjectionResult.Ready(view, 0))!!
        val result = resolve(rows(), ClickTicket(contextual, 102, graph, ticket.diagnostics))
        assertNull(result.failure); assertEquals(listOf(0, 1), result.target!!.childIndexPath)
        assertEquals(1, result.anchorCount); assertEquals(1, result.usableAnchorCount)
    }
    @Test fun contextLinksToOtherGroupsNeverAuthorizeTheSelectedControl() {
        val view = ready.view.copy(groups = ready.view.groups.map { group -> if (group.id == 1)
            group.copy(elements = listOf(group.elements.last().copy(associations = listOf(201), near = listOf(201)))) else group })
        val crossGroup = PlannerScreenRequest.create("Add ordinary item", PlannerProjectionResult.Ready(view, 0))!!
        val result = resolve(rows(), ClickTicket(crossGroup, 102, graph, ticket.diagnostics))
        assertEquals(ClickFailure.TARGET_UNVERIFIED_AMBIGUOUS, result.failure)
        assertEquals(GroundingRefusal.GEOMETRY_SPACE_MISMATCH, result.refusal); assertEquals(0, result.usableAnchorCount)
    }
    @Test fun genericSingleControlWithoutAnchorAlsoFailsClosed() {
        val view = ready.view.copy(groups = listOf(PlannerUiGroup(1, listOf(PlannerUiElement(102, "ADD")))))
        val generic = PlannerScreenRequest.create("Add ordinary item", PlannerProjectionResult.Ready(view, 0))!!
        val nodes = rows().filter { it.childIndexPath.firstOrNull() != 1 }
        val result = resolve(nodes, ClickTicket(generic, 102, graph, ticket.diagnostics))
        assertEquals(ClickFailure.TARGET_UNVERIFIED_NO_MATCH, result.failure)
        assertEquals(GroundingRefusal.GEOMETRY_SPACE_MISMATCH, result.refusal)
    }
    @Test fun duplicateDescriptorsAtTheSameFreshActionPathCoalesce() {
        val nodes = rows(); val duplicate = nodes.single { it.childIndexPath == listOf(0, 1) }.copy(nodeId = "duplicate action")
        val result = resolve(nodes + duplicate)
        assertNull(result.failure); assertEquals(2, result.candidateCount); assertTrue(result.duplicatesCoalesced)
    }
    @Test fun conflictingUsableAnchorsRemainAmbiguousWithNoFirstMatchSelection() {
        val elements = ready.view.groups.flatMap { it.elements }.map { if (it.id == 102)
            it.copy(associations = listOf(101, 201)) else it }
        val view = ready.view.copy(groups = listOf(PlannerUiGroup(1, elements)))
        val conflicted = PlannerScreenRequest.create("Add ordinary item", PlannerProjectionResult.Ready(view, 0))!!
        val result = resolve(rows(), ClickTicket(conflicted, 102, graph, ticket.diagnostics))
        assertEquals(ClickFailure.TARGET_UNVERIFIED_AMBIGUOUS, result.failure)
        assertEquals(GroundingRefusal.CONFLICTING_ANCHORS, result.refusal); assertEquals(2, result.remainingCandidateCount)
    }
    @Test fun exactOldBoundsCannotChooseBetweenContextuallyAmbiguousActions() {
        val nodes = rows().map { if (it.childIndexPath == listOf(1, 0)) it.copy(text = "Ordinary alpha item") else it }
        val result = resolve(nodes)
        assertEquals(ClickFailure.TARGET_UNVERIFIED_AMBIGUOUS, result.failure)
        assertEquals(GroundingRefusal.GEOMETRY_SPACE_MISMATCH, result.refusal)
    }
    @Test fun parentAndChildLabelCopiesCoalesceToOneClickableTarget() {
        val result = resolve(rows(ownLabels = true))
        assertNull(result.failure); assertEquals(2, result.labelCount); assertEquals(2, result.candidateCount)
    }
    @Test fun parentAndChildWithDistinctClickActionsAreNotCoalescedAsDuplicateLabels() {
        val nodes = rows(ownLabels = true).map { if (it.childIndexPath == listOf(0, 1, 0))
            it.copy(clickable = true, supportedActions = listOf(16)) else it }
        assertEquals(ClickFailure.TARGET_UNVERIFIED_AMBIGUOUS, resolve(nodes).failure)
    }
    @Test fun independentlyClickableAncestorStillBlocksTheNearestGroundedAction() {
        val nodes = rows().map { if (it.childIndexPath == listOf(0)) it.copy(clickable = true, supportedActions = listOf(16)) else it }
        val result = resolve(nodes)
        assertEquals(GroundingRefusal.OVERLAPPING_ACTION, result.refusal)
        assertEquals(1, result.overlap!!.distinctAncestorActionCount)
    }
    @Test fun currentGeometryMayMoveOnlyWithTheSameUniquelyGroundedRowEvidence() {
        val result = resolve(rows(offset = 120))
        assertNull(result.failure); assertEquals(LocalClickPoint(280f, 220f), result.point)
        assertNotEquals(LocalClickPoint(graph.elements[1].bounds.centerX, graph.elements[1].bounds.centerY), result.point)
    }
    @Test fun partialMergedAnchorLinesAreExplicitLabelsNotSubstringMatches() {
        val nodes = rows().map { if (it.childIndexPath == listOf(0, 0)) it.copy(text = "Ordinary alpha item\nOrdinary details") else it }
        assertNull(resolve(nodes).failure)
        val incorrect = nodes.map { if (it.childIndexPath == listOf(0, 0)) it.copy(text = "Ordinary alpha item deluxe") else it }
        assertEquals(ClickFailure.TARGET_UNVERIFIED_AMBIGUOUS, resolve(incorrect).failure)
    }
    @Test fun repeatedControlsWithoutAnAnchorFailClosed() {
        val view = ready.view.copy(groups = ready.view.groups.map { group ->
            group.copy(elements = group.elements.filter { it.text == "ADD" }) })
        val reduced = PlannerScreenRequest.create("Add ordinary item", PlannerProjectionResult.Ready(view, 0))!!
        assertEquals(ClickFailure.TARGET_UNVERIFIED_AMBIGUOUS, resolve(rows(), ClickTicket(reduced, 102, graph, ticket.diagnostics)).failure)
    }
    @Test fun sourceGroupSpanningBothProductsDoesNotInventOwnership() {
        val view = ready.view.copy(groups = listOf(PlannerUiGroup(1, ready.view.groups.flatMap { it.elements })))
        val merged = PlannerScreenRequest.create("Add ordinary item", PlannerProjectionResult.Ready(view, 0))!!
        assertEquals(ClickFailure.TARGET_UNVERIFIED_AMBIGUOUS, resolve(rows(), ClickTicket(merged, 102, graph, ticket.diagnostics)).failure)
    }
    @Test fun duplicatedCanonicalProductAnchorsAcrossRowsAreNotUniqueEvidence() {
        val nodes = rows().map { if (it.childIndexPath == listOf(1, 0)) it.copy(text = "Ordinary alpha item") else it }
        assertEquals(ClickFailure.TARGET_UNVERIFIED_AMBIGUOUS, resolve(nodes).failure)
    }
    @Test fun absentControlAndAbsentProductHaveDistinctCounts() {
        val noLabels = rows().filterNot { it.text == "ADD" }
        val result = resolve(noLabels); assertEquals(ClickFailure.TARGET_UNVERIFIED_NO_MATCH, result.failure); assertEquals(0, result.labelCount)
        val noAnchor = rows().filterNot { it.text == "Ordinary alpha item" }
        val ambiguous = resolve(noAnchor); assertEquals(ClickFailure.TARGET_UNVERIFIED_AMBIGUOUS, ambiguous.failure)
        assertEquals(2, ambiguous.candidateCount); assertEquals(0, ambiguous.matchedAnchorCount)
    }
    @Test fun labelPresentButNoClickableAncestorIsNotClickable() {
        val nodes = rows().map { it.copy(clickable = false, supportedActions = emptyList()) }
        val result = resolve(nodes); assertEquals(ClickFailure.TARGET_NOT_CLICKABLE, result.failure); assertEquals(2, result.labelCount)
    }
    @Test fun broadRootClickDoesNotAuthorizeEveryDescendantLabel() {
        val nodes = rows().map { if (it.childIndexPath.isEmpty()) it.copy(clickable = true, supportedActions = listOf(16))
            else it.copy(clickable = false, supportedActions = emptyList()) }
        assertEquals(ClickFailure.TARGET_NOT_CLICKABLE, resolve(nodes).failure)
    }
    @Test fun mergedClickableRowProseDoesNotBecomeAnAddControl() {
        val nodes = rows().filterNot { it.text == "ADD" }.map {
            if (it.childIndexPath == listOf(0, 1) || it.childIndexPath == listOf(1, 1)) it.copy(text = "Ordinary product\nADD") else it }
        assertEquals(ClickFailure.TARGET_UNVERIFIED_NO_MATCH, resolve(nodes).failure)
    }
    @Test fun normalizationHandlesCaseAndWhitespaceWithoutFuzzyNames() {
        val nodes = rows().map { when (it.text) {
            "ADD" -> it.copy(text = " add ")
            "Ordinary alpha item" -> it.copy(text = "ORDINARY   ALPHA ITEM")
            else -> it } }
        assertNull(resolve(nodes).failure)
    }
    @Test fun unrelatedInaccessibleOcrRegionDoesNotBlockTheVerifiedRow() {
        val extra = PlannerUiGroup(3, listOf(PlannerUiElement(301, "Unrelated unavailable label")))
        val view = ready.view.copy(groups = ready.view.groups + extra)
        val extended = PlannerScreenRequest.create("Add ordinary alpha item", PlannerProjectionResult.Ready(view, 0))!!
        val flat = graph.copy(elements = graph.elements + SpatialGraphFixtures.element(301, VisualRect(700, 700, 900, 730), extra.elements[0].text))
        assertNull(resolve(rows(), ClickTicket(extended, 102, flat, ticket.diagnostics)).failure)
    }
    @Test fun secondClickableAtResolvedCenterRejectsInsteadOfHittingTheWrongAction() {
        val extra = node(listOf(0, 1, 9), NodeBounds(260, 90, 300, 110), "Other action", clickable = true)
        assertEquals(ClickFailure.TARGET_UNVERIFIED_AMBIGUOUS, resolve(rows() + extra).failure)
    }
    @Test fun invalidCurrentClickableBoundsReject() {
        val nodes = rows().map { if (it.childIndexPath == listOf(0, 1)) it.copy(bounds = NodeBounds(240, 50, 1001, 150)) else it }
        assertEquals(ClickFailure.INVALID_BOUNDS, resolve(nodes).failure)
    }
    @Test fun differentCurrentNameWithOneRemainingAddDoesNotAuthorizeIt() {
        val nodes = rows().filter { it.childIndexPath.firstOrNull() != 1 }.map {
            if (it.text == "Ordinary alpha item") it.copy(text = "Other product") else it }
        assertEquals(ClickFailure.TARGET_UNVERIFIED_NO_MATCH, resolve(nodes).failure)
    }
    @Test fun sensitiveOrIncompleteStateStillFailsBeforeGrounding() {
        val session = AccessibilitySessionState.Active("session", pkg, 1000)
        val nodes = rows().map { if (it.text == "Ordinary alpha item") it.copy(password = true, text = null) else it }
        assertEquals(ClickFailure.SAFETY_BLOCKED, V2ClickGuard.ground(ticket, snapshot(nodes), session, 1000))
        assertEquals(ClickFailure.SAFETY_BLOCKED, V2ClickGuard.ground(ticket, null, session, 1000))
    }
    @Test fun requestCoordinatesRemainAbsentAfterLocalGrounding() {
        val payload = request.payload; val result = resolve(rows(offset = 100)); assertNull(result.failure)
        assertEquals(payload, request.payload)
        for (field in listOf("bounds", "x", "y", "tapPoint", "childIndexPath")) assertFalse(payload.contains("\"$field\""))
    }
    @Test fun diagnosticsExposeOnlyFixedMetadataAndNeverTargetOrRequestContent() {
        val result = resolve(rows())
        val diagnostic = V2ClickDiagnostics.text("grounding", result.failure, ticket, 5000, result)
        assertTrue(diagnostic.contains("selectedGroupId=1 rawMatchingCount=2 remainingCandidateCount=1 usableAnchorCount=1"))
        assertTrue(diagnostic.contains("refusal=NONE"))
        for (privateValue in listOf("Ordinary alpha item", "Ordinary beta item", "ADD", request.payload,
            request.projectionJson, "childIndexPath", "bounds", "LocalClickPoint")) assertFalse(diagnostic.contains(privateValue))
        val refused = resolve(rows().filterNot { it.text == "Ordinary alpha item" })
        val failureText = V2ClickDiagnostics.text("grounding", refused.failure, ticket, 5000, refused)
        assertTrue(failureText.contains("failure=TARGET_UNVERIFIED_AMBIGUOUS"))
        assertTrue(failureText.contains("refusal=GEOMETRY_SPACE_MISMATCH"))
    }

    private fun geometryTicket(id: Int = 102, flat: VisualUiGraph = graph): ClickTicket {
        val display = VisualRect(0, 0, flat.screenWidth, flat.screenHeight)
        val permission = CapturePermission(7, display, display, CaptureMode.WINDOW_API_34_PLUS)
        val diagnostics = CaptureDiagnostics(pkg, 35, chosenWindowId = 7, chosenWindowBounds = display,
            displayBounds = display, foregroundOwnership = ForegroundOwnership.TARGET,
            geometry = CaptureImageGeometry.classify(flat.capturedImageWidth, flat.capturedImageHeight, permission))
        return ClickTicket(request, id, flat, diagnostics)
    }
    private fun unanchoredRows() = rows().filterNot { it.text?.startsWith("Ordinary") == true }

    @Test fun geometryWithoutUsableAnchorsResolvesOnlyTheFirstOverlappingControl() {
        val result = resolve(unanchoredRows(), geometryTicket())
        assertNull(result.failure); assertEquals(listOf(0, 1), result.target!!.childIndexPath)
        assertEquals(0, result.usableAnchorCount); assertEquals(GroundingRefusal.GEOMETRY_UNIQUE_MATCH, result.refusal)
        assertEquals(1, result.geometry!!.centerCount); assertEquals(1, result.geometry.overlapCount)
        assertEquals(1, result.geometry.finalCount); assertTrue(result.geometry.uniqueWinner)
    }
    @Test fun geometryResolvesTheSecondControlIndependently() {
        val result = resolve(unanchoredRows(), geometryTicket(202))
        assertNull(result.failure); assertEquals(listOf(1, 1), result.target!!.childIndexPath)
    }
    @Test fun reliableSemanticAnchorWinsEvenWhenTheOldOcrBoxWouldSuggestAnotherControl() {
        val changed = graph.copy(elements = graph.elements.map { if (it.id == 102)
            it.copy(bounds = graph.elements.last().bounds) else it })
        val result = resolve(rows(), geometryTicket(flat = changed))
        assertNull(result.failure); assertEquals(listOf(0, 1), result.target!!.childIndexPath); assertNull(result.geometry)
    }
    @Test fun geometryNeverOverridesConflictingSemanticAnchors() {
        val elements = ready.view.groups.flatMap { it.elements }.map { if (it.id == 102)
            it.copy(associations = listOf(101, 201)) else it }
        val projection = ready.view.copy(groups = listOf(PlannerUiGroup(1, elements)))
        val conflicted = PlannerScreenRequest.create("Add ordinary item", PlannerProjectionResult.Ready(projection, 0))!!
        val t = geometryTicket()
        val result = resolve(rows(), ClickTicket(conflicted, 102, graph, t.diagnostics))
        assertEquals(GroundingRefusal.CONFLICTING_ANCHORS, result.refusal); assertNull(result.geometry)
    }
    @Test fun equalGeometricOverlapOfDistinctActionsRemainsAmbiguous() {
        val nodes = unanchoredRows().map { if (it.childIndexPath.firstOrNull() == 1)
            it.copy(bounds = when (it.childIndexPath.size) {
                1 -> NodeBounds(10, 20, 400, 160)
                2 -> NodeBounds(240, 70, 320, 130)
                else -> NodeBounds(250, 80, 300, 120) }) else it }
        val result = resolve(nodes, geometryTicket())
        assertEquals(ClickFailure.TARGET_UNVERIFIED_AMBIGUOUS, result.failure)
        assertEquals(GroundingRefusal.GEOMETRY_AMBIGUOUS, result.refusal); assertEquals(2, result.geometry!!.finalCount)
        assertFalse(result.geometry.uniqueWinner); assertFalse(result.geometry.groupRegionContributed)
    }
    @Test fun missingGeometricOverlapRejectsRatherThanChoosingTheNearestControl() {
        val nodes = rows(offset = 120).filterNot { it.text?.startsWith("Ordinary") == true }
        val result = resolve(nodes, geometryTicket())
        assertEquals(ClickFailure.TARGET_UNVERIFIED_NO_MATCH, result.failure)
        assertEquals(GroundingRefusal.GEOMETRY_NO_MATCH, result.refusal); assertEquals(0, result.geometry!!.finalCount)
    }
    @Test fun centerContainmentWithoutSubstantialCoverageCannotAuthorizeGeometry() {
        val nodes = unanchoredRows().map { if (it.childIndexPath == listOf(0, 1))
            it.copy(bounds = NodeBounds(270, 90, 280, 110)) else it }
        val result = resolve(nodes, geometryTicket())
        assertEquals(GroundingRefusal.GEOMETRY_NO_MATCH, result.refusal)
    }
    @Test fun broadContainingRowDoesNotBecomeAGeometricWinner() {
        val nodes = unanchoredRows().map { if (it.childIndexPath == listOf(0, 1))
            it.copy(bounds = NodeBounds(0, 0, 600, 200)) else it }
        assertEquals(GroundingRefusal.GEOMETRY_NO_MATCH, resolve(nodes, geometryTicket()).refusal)
    }
    @Test fun weakerOverlappingRivalBlocksAnOtherwiseStrongWinner() {
        val nodes = unanchoredRows() + node(listOf(3), NodeBounds(285, 70, 330, 130), "ADD", true)
        val result = resolve(nodes, geometryTicket())
        assertEquals(GroundingRefusal.GEOMETRY_AMBIGUOUS, result.refusal)
        assertEquals(1, result.geometry!!.finalCount); assertFalse(result.geometry.uniqueWinner)
    }
    @Test fun invalidOcrBoxRefusesGeometry() {
        val invalid = graph.copy(elements = graph.elements.map { if (it.id == 102)
            it.copy(bounds = VisualRect(250, 80, 250, 120)) else it })
        assertEquals(GroundingRefusal.GEOMETRY_INVALID_TARGET,
            resolve(unanchoredRows(), geometryTicket(flat = invalid)).refusal)
    }
    @Test fun mismatchedDisplayAndUnresolvedCaptureMappingRefuseGeometry() {
        val t = geometryTicket()
        val displayMismatch = ClickTicket(request, 102, graph,
            t.diagnostics.copy(displayBounds = VisualRect(0, 0, 900, 1000)))
        assertEquals(GroundingRefusal.GEOMETRY_SPACE_MISMATCH, resolve(unanchoredRows(), displayMismatch).refusal)
        val unresolved = graph.copy(capturedImageWidth = 800)
        assertEquals(GroundingRefusal.GEOMETRY_SPACE_MISMATCH,
            resolve(unanchoredRows(), geometryTicket(flat = unresolved)).refusal)
    }
    @Test fun geometryDiagnosticsDoNotIncludeCoordinatesOrPrivateContent() {
        val t = geometryTicket(); val result = resolve(unanchoredRows(), t)
        val diagnostic = V2ClickDiagnostics.text("GROUNDING", result.failure, t, 5000, result)
        assertTrue(diagnostic.contains("groundingMode=GEOMETRIC")); assertTrue(diagnostic.contains("geometryUniqueWinner=true"))
        assertTrue(diagnostic.contains("geometryReason=GEOMETRY_UNIQUE_MATCH"))
        for (privateValue in listOf("ADD", "Ordinary", "250", "280", "bounds", "LocalClickPoint", request.payload))
            assertFalse(diagnostic.contains(privateValue))
        assertEquals(request.payload, t.request.payload)
    }
    @Test fun verifiedWindowLocalCropCoordinatesAreComparedInDisplaySpace() {
        val crop = VisualRect(100, 30, 900, 930)
        val flat = graph.copy(capturedImageWidth = crop.width, capturedImageHeight = crop.height,
            processedWidth = 400, processedHeight = 450, captureBounds = crop)
        val permission = CapturePermission(7, crop, VisualRect(0, 0, 1000, 1000), CaptureMode.WINDOW_API_34_PLUS)
        val d = geometryTicket(flat = flat).diagnostics.copy(chosenWindowBounds = crop,
            geometry = CaptureImageGeometry.classify(crop.width, crop.height, permission))
        val result = resolve(unanchoredRows(), ClickTicket(request, 102, flat, d))
        assertNull(result.failure); assertEquals(listOf(0, 1), result.target!!.childIndexPath)
        val mapping = CaptureImageGeometry.forImage(crop.width, crop.height, permission)!!.copy(processedWidth = 400, processedHeight = 450)
        assertEquals(graph.elements[1].bounds, mapping.toOriginal(VisualRect(75, 25, 100, 45)))
    }
    @Test fun uniqueGeometryAndNonActionableTextChildShareOneProvenOwner() {
        val result = resolve(unanchoredRows(), geometryTicket())
        assertNull(result.failure); assertEquals(OverlapReason.OVERLAP_SAME_ACTION_COALESCED, result.overlap!!.reason)
        assertEquals(1, result.overlap.sameOwnerOverlapCount); assertEquals(1, result.overlap.ancestorDescendantCoalescedCount)
        assertEquals(0, result.overlap.finalDistinctActionableOverlapCount)
    }
    @Test fun duplicateCanonicalOwnerWithReorderedActionSetCoalescesBeforeAndAfterGeometry() {
        val nodes = unanchoredRows().map { if (it.childIndexPath == listOf(0, 1))
            it.copy(supportedActions = listOf(16, 32)) else it }
        val action = nodes.single { it.childIndexPath == listOf(0, 1) }
        val duplicate = action.copy(nodeId = "different snapshot id", supportedActions = listOf(32, 16, 16))
        val result = resolve(nodes + duplicate, geometryTicket())
        assertNull(result.failure); assertEquals(1, result.overlap!!.duplicateDescriptorPathCoalescedCount)
        assertEquals(0, result.overlap.finalDistinctActionableOverlapCount)
    }
    @Test fun duplicateNonActionableDescendantWrappersCoalesceThroughTheSameClickableOwner() {
        val wrapper = node(listOf(0, 1, 1), NodeBounds(240, 70, 320, 130))
        val result = resolve(unanchoredRows() + wrapper + wrapper.copy(nodeId = "duplicate wrapper"), geometryTicket())
        assertNull(result.failure); assertEquals(1, result.overlap!!.duplicateDescriptorPathCoalescedCount)
        assertEquals(OverlapReason.OVERLAP_SAME_ACTION_COALESCED, result.overlap.reason)
    }
    @Test fun geometricWinnerPlusDistinctInfoActionAtItsCenterStillRefuses() {
        val info = node(listOf(0, 2), NodeBounds(260, 90, 300, 110), "Other action", true)
        val result = resolve(unanchoredRows() + info, geometryTicket())
        assertTrue(result.geometry!!.uniqueWinner); assertEquals(GroundingRefusal.OVERLAPPING_ACTION, result.refusal)
        assertEquals(OverlapReason.OVERLAP_DISTINCT_ACTION, result.overlap!!.reason)
        assertEquals(1, result.overlap.finalDistinctActionableOverlapCount); assertEquals(1, result.overlap.distinctOtherActionCount)
    }
    @Test fun independentlyClickableNestedDescendantIsNeverOwnerAliased() {
        val nested = node(listOf(0, 1, 2), NodeBounds(260, 90, 300, 110), "Other action", true)
        val result = resolve(unanchoredRows() + nested, geometryTicket())
        assertEquals(GroundingRefusal.OVERLAPPING_ACTION, result.refusal)
        assertEquals(1, result.overlap!!.distinctDescendantActionCount)
    }
    @Test fun identicalBoundsResourceAndActionSetAtDistinctPathsCannotProveSameAction() {
        val rival = node(listOf(0, 2), NodeBounds(240, 70, 320, 130), "Other action", true)
        val result = resolve(unanchoredRows() + rival, geometryTicket())
        assertEquals(GroundingRefusal.OVERLAPPING_ACTION, result.refusal)
        assertEquals(OverlapReason.OVERLAP_DISTINCT_ACTION, result.overlap!!.reason)
    }
    @Test fun inconsistentDescriptorsAtAnOwnerPathFailClosedInsteadOfUsingPathEquality() {
        val nodes = unanchoredRows(); val action = nodes.single { it.childIndexPath == listOf(0, 1) }
        val changed = action.copy(nodeId = "inconsistent", supportedActions = listOf(16, 32))
        val overlap = V2ActionOverlap.evaluate(action, LocalClickPoint(280f, 100f), nodes + changed)
        assertTrue(overlap.blocked); assertEquals(OverlapReason.OVERLAP_UNRESOLVED_IDENTITY, overlap.reason)
    }
    @Test fun overlapDiagnosticCodesNeverExposeLabelsPathsResourceNamesOrBounds() {
        val rival = node(listOf(0, 2), NodeBounds(260, 90, 300, 110), "Private rival", true).copy(viewIdResourceName = "private:id/control")
        val t = geometryTicket(); val result = resolve(unanchoredRows() + rival, t)
        val diagnostic = V2ClickDiagnostics.text("GROUNDING", result.failure, t, 5000, result)
        assertTrue(diagnostic.contains("overlapReason=OVERLAP_DISTINCT_ACTION"))
        assertTrue(diagnostic.contains("finalDistinctActionableOverlapCount=1"))
        for (privateValue in listOf("Private rival", "private:id/control", "260", "300", "childIndexPath", "NodeBounds", request.payload))
            assertFalse(diagnostic.contains(privateValue))
    }
}
