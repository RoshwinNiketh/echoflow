package com.echoflow.accessibility

import com.echoflow.recording.RecordingSessionController
import com.echoflow.recording.RecordingEvent
import com.echoflow.util.EchoFlowJson
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class ProxyAmbiguityDiagnosticsTest {
    private fun resolve(nodes: List<UiNodeDescriptor>, focus: Map<String, Boolean> = emptyMap()) =
        ProxyPointResolver.resolve(25.75f, 30.25f, "org.target", nodes, focus)
    private fun siblings() = listOf(proxyNode("b", listOf(0, 1)), proxyNode("a", listOf(0, 0)))
    private fun diagnostics(nodes: List<UiNodeDescriptor>) = resolve(nodes).also {
        assertEquals(ProxyResolution.AMBIGUOUS, it.outcome); assertNull(it.candidate)
    }.ambiguity!!

    @Test fun unrelatedClickableNodesRemainAmbiguousAndBothAreExplained() {
        val d = diagnostics(listOf(proxyNode("a", listOf(0, 0)), proxyNode("b", listOf(1, 0))))
        assertEquals(2, d.candidateCount); assertEquals(2, d.candidates.size); assertFalse(d.truncated)
        assertEquals(listOf("a", "b"), d.candidates.map { it.resourceId })
        assertTrue(d.candidates.all { it.relations.single().relation == ProxyStructuralRelation.UNRELATED })
    }
    @Test fun ambiguousAncestorWithNonContainingGeometryRetainsPolicyAndRelations() {
        val ancestor = proxyNode("parent", listOf(0)).copy(bounds = NodeBounds(0, 0, 50, 50))
        val descendant = proxyNode("child", listOf(0, 1))
        val d = diagnostics(listOf(descendant, ancestor))
        assertEquals(ProxyStructuralRelation.ANCESTOR, d.candidates[0].relations.single().relation)
        assertEquals(ProxyStructuralRelation.DESCENDANT, d.candidates[1].relations.single().relation)
    }
    @Test fun properlyContainingAncestorStillResolvesUniqueWithoutDiagnostics() {
        val result = resolve(listOf(proxyNode("parent", listOf(0)), proxyNode("child", listOf(0, 1))))
        assertEquals(ProxyResolution.UNIQUE, result.outcome); assertEquals("child", result.candidate!!.resourceId); assertNull(result.ambiguity)
    }
    @Test fun siblingsAreReportedStructurally() {
        val d = diagnostics(siblings())
        assertTrue(d.candidates.all { it.relations.single().relation == ProxyStructuralRelation.SIBLING })
        assertEquals(2, d.candidates[0].relations.single().otherOrdinal)
    }
    @Test fun duplicatePathsWithDistinctIdsAreUnknownNotSemanticEquivalence() {
        val d = diagnostics(listOf(proxyNode("a"), proxyNode("b")))
        assertTrue(d.candidates.all { it.relations.single().relation == ProxyStructuralRelation.UNKNOWN })
    }
    @Test fun duplicateReferenceReportsSameNodeWithoutExportingId() {
        val node = proxyNode("same")
        val d = diagnostics(listOf(node, node))
        assertEquals(ProxyStructuralRelation.SAME_NODE, d.candidates[0].relations.single().relation)
        assertFalse(d.display().contains(node.nodeId))
    }
    @Test fun deterministicOrderingUsesDepthThenLexicographicPathThenNullableIdentity() {
        val nodes = listOf(proxyNode("z", listOf(0, 0)), proxyNode("b", listOf(2)),
            proxyNode("a", listOf(2)), proxyNode("nullable", listOf(2)).copy(viewIdResourceName = null), proxyNode("first", listOf(1)))
        val d = diagnostics(nodes)
        assertEquals(listOf("first", null, "a", "b", "z"), d.candidates.map { it.resourceId })
        assertEquals(d.display(), diagnostics(nodes.reversed()).display())
        assertEquals(listOf(1, 2, 3, 4, 5), d.candidates.map { it.ordinal })
    }
    @Test fun moreThanFiveRetainsDeterministicFiveWithFullCount() {
        val nodes = (0..8).map { proxyNode("node$it", listOf(it)) }
        val d = diagnostics(nodes.reversed())
        assertEquals(9, d.candidateCount); assertEquals(5, d.candidates.size); assertTrue(d.truncated)
        assertEquals((0..4).map { "node$it" }, d.candidates.map { it.resourceId })
        assertTrue(d.candidates.all { it.relations.size == 4 })
    }
    @Test fun fiveExactlyDoesNotClaimTruncation() {
        assertFalse(diagnostics((0..4).map { proxyNode("item$it", listOf(it)) }).truncated)
    }
    @Test fun countUsesExistingPreferredCandidateSetNotAllContainingNodes() {
        val nodes = siblings() + proxyNode("scroll", listOf(2), clickable = false).copy(scrollable = true)
        assertEquals(2, diagnostics(nodes).candidateCount)
    }
    @Test fun actionFlagsAndSafeFocusAreProjectedWithoutSidecarRetention() {
        val nodes = listOf(proxyNode("edit", listOf(0), editable = true), proxyNode("click", listOf(1)))
        val focus = mutableMapOf(nodes[0].nodeId to true)
        val d = resolve(nodes, focus).ambiguity!!; focus.clear()
        assertEquals(ProxyActionCategory.EDITABLE, d.candidates[0].actionCategory)
        assertEquals(true, d.candidates[0].focused); assertNull(d.candidates[1].focused)
        assertEquals(ProxyActionCategory.CLICKABLE, d.candidates[1].actionCategory)
    }
    @Test fun scrollableFallbackCategoryIsDiagnosticOnly() {
        val d = diagnostics(siblings().map { it.copy(clickable = false, scrollable = true) })
        assertTrue(d.candidates.all { it.actionCategory == ProxyActionCategory.SCROLLABLE })
    }
    @Test fun sensitiveContainingNodeSuppressesEntireAmbiguityExplanation() {
        for (sensitive in listOf(proxyNode("SECRET_PASSWORD", listOf(9)).copy(password = true),
            proxyNode("SECRET_INPUT", listOf(9)).copy(inputType = 129))) {
            val result = resolve(siblings() + sensitive)
            assertEquals(ProxyResolution.SENSITIVE, result.outcome); assertNull(result.ambiguity); assertNull(result.candidate)
        }
    }
    @Test fun unresolvedAndUniqueDoNotCarryAmbiguityPayload() {
        assertNull(resolve(emptyList()).ambiguity)
        assertEquals(ProxyResolution.UNRESOLVED, resolve(emptyList()).outcome)
        assertNull(resolve(listOf(proxyNode())).ambiguity)
        assertEquals(ProxyResolution.UNIQUE, resolve(listOf(proxyNode())).outcome)
    }
    @Test fun diagnosticsAndUiExcludeSensitiveContentGeometryIdsAndForeignNodes() {
        val nodes = siblings().map { it.copy(nodeId = "SNAPSHOT_LOCAL_SECRET", text = "TYPED_VALUE", contentDescription = "PRIVATE_DESCRIPTION", siblingTexts = listOf("SIBLING_SECRET")) } +
            proxyNode("FOREIGN_RESOURCE", listOf(9)).copy(packageName = "foreign.package")
        val d = diagnostics(nodes)
        val ui = ProxyDiagnostics(false, false, ProxyStatus.COMPLETED, emptyMap(), null, null, null, null, d).display()
        for (value in listOf("25.75", "30.25", "NodeBounds", "TYPED_VALUE", "PRIVATE_DESCRIPTION", "SIBLING_SECRET", "SNAPSHOT_LOCAL_SECRET", "FOREIGN_RESOURCE", "foreign.package", "org.target"))
            assertFalse(value, ui.contains(value))
        assertEquals(2, d.candidateCount)
        val allowed = setOf("ordinal", "resourceId", "className", "clickable", "editable", "scrollable", "focusable", "focused", "childIndexPath", "depth", "actionCategory", "relations", "geometryAreaRank", "centerProximityRank", "structuralRole", "hasResourceId")
        assertTrue(ProxyAmbiguityCandidate::class.java.declaredFields.all { it.name in allowed })
        assertEquals(setOf("candidateCount", "candidates", "truncated"), ProxyAmbiguityDiagnostics::class.java.declaredFields.map { it.name }.toSet())
    }
    @Test fun pathsCandidatesAndRelationsAreImmutableCopies() {
        val path = mutableListOf(0, 0)
        val nodes = mutableListOf(proxyNode("a", path), proxyNode("b", listOf(0, 1)))
        val d = diagnostics(nodes); path[0] = 9; nodes.clear()
        assertEquals(listOf(0, 0), d.candidates[0].childIndexPath); assertEquals(2, d.candidates.size)
        assertThrows(UnsupportedOperationException::class.java) { (d.candidates as MutableList).clear() }
        assertThrows(UnsupportedOperationException::class.java) { (d.candidates[0].childIndexPath as MutableList).clear() }
        assertThrows(UnsupportedOperationException::class.java) { (d.candidates[0].relations as MutableList).clear() }
    }
    @Test fun ambiguityForwardingRetainsExplanationWithoutChangingTraceAndResetsOnNextArm() {
        val clock = ProxyClock(); val sessions = AccessibilitySessionController(); val active = sessions.start("org.target")
        val recorder = RecordingSessionController(sessions, "org.own"); recorder.start(); recorder.stop()
        val trace = EchoFlowJson.format.encodeToString(recorder.view().trace!!)
        var snapshot = proxySnapshot(session = active.sessionId, nodes = siblings())
        var attached = false; var dispatches = 0; var done: ((Boolean) -> Unit)? = null
        val port = object : OverlayProxyPort {
            override fun supported() = true
            override fun observation() = active
            override fun reserveRecorder() = recorder.reserveDiagnosticProxy()
            override fun releaseRecorder() = recorder.releaseDiagnosticProxy()
            override fun evidence(session: AccessibilitySessionState.Active) = ProxyTargetEvidence(TargetContext.CURRENT, snapshot)
            override fun addOverlay() { attached = true }
            override fun overlayAbsent() = !attached
            override fun removeOverlay(): Boolean { attached = false; return true }
            override fun emergencyCleanup() { attached = false }
            override fun safePoint(x: Float, y: Float) = true
            override fun prepareTap(x: Float, y: Float) = ProxyGesture { callback -> assertFalse(attached); dispatches++; done = callback; true }
            override fun requestCapture(session: AccessibilitySessionState.Active) {}
        }
        val proxy = OverlayTapProxy(port, clock, { clock.time }, 8f, {})
        proxy.arm(); clock.advance(400); proxy.touch(ProxyTouch.DOWN, 25.75f, 30.25f, 400, 1, 1)
        clock.advance(460); proxy.touch(ProxyTouch.UP, 25.75f, 30.25f, 460, 1, 1)
        assertEquals(0, dispatches); assertEquals(2, proxy.view().ambiguity!!.candidateCount)
        clock.advance(540); assertEquals(1, dispatches); done!!(true); clock.advance(740)
        snapshot = proxySnapshot("after", active.sessionId, siblings()); proxy.refresh()
        assertEquals(ProxyStatus.COMPLETED, proxy.view().status); assertNotNull(proxy.view().ambiguity)
        recorder.onEvent(RecordingEvent(active.sessionId, "org.target", SnapshotTrigger.VIEW_CLICKED, 100, 1_000, null))
        assertEquals(trace, EchoFlowJson.format.encodeToString(recorder.view().trace!!))
        proxy.arm(); assertNull(proxy.view().ambiguity); proxy.stop()
    }
}
