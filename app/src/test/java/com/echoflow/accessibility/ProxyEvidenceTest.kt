package com.echoflow.accessibility

import com.echoflow.util.EchoFlowJson
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class ProxyEvidenceTest {
    private fun resolve(vararg nodes: UiNodeDescriptor) = ProxyPointResolver.resolve(25.75f, 30.25f, "org.target", nodes.toList())
    @Test fun clickableResolvesUnique() { assertEquals(ProxyResolution.UNIQUE, resolve(proxyNode()).outcome) }
    @Test fun editableResolvesUnique() { assertTrue(resolve(proxyNode(clickable = false, editable = true)).candidate!!.editable) }
    @Test fun genericParentGivesWayToClickableChild() {
        val parent = proxyNode("parent", emptyList(), clickable = false).copy(scrollable = true)
        assertEquals("child", resolve(parent, proxyNode("child")).candidate!!.resourceId)
    }
    @Test fun actionableParentGivesWayToDeterministicEditableDescendant() {
        assertEquals("child", resolve(proxyNode("parent", emptyList()), proxyNode("child", editable = true)).candidate!!.resourceId)
    }
    @Test fun unrelatedOverlapsAmbiguous() {
        assertEquals(ProxyResolution.AMBIGUOUS, resolve(proxyNode("a", listOf(0)), proxyNode("b", listOf(1))).outcome)
    }
    @Test fun unrelatedSmallerNodeDoesNotWinByAreaAlone() {
        assertEquals(ProxyResolution.AMBIGUOUS, resolve(proxyNode("a"), proxyNode("b", listOf(1)).copy(bounds = NodeBounds(20, 20, 40, 40))).outcome)
    }
    @Test fun duplicatePathFailsAmbiguous() { val node = proxyNode(); assertEquals(ProxyResolution.AMBIGUOUS, resolve(node, node).outcome) }
    @Test fun inconsistentAncestryAndBoundsFailsAmbiguous() {
        val parent = proxyNode("parent", emptyList()).copy(bounds = NodeBounds(0, 0, 50, 50))
        assertEquals(ProxyResolution.AMBIGUOUS, resolve(parent, proxyNode()).outcome)
    }
    @Test fun invisibleDisabledForeignIgnored() {
        assertEquals(ProxyResolution.UNRESOLVED, resolve(proxyNode().copy(visibleToUser = false), proxyNode().copy(enabled = false),
            proxyNode().copy(packageName = "foreign")).outcome)
    }
    @Test fun outsideAndEmptyBoundsUnresolved() {
        assertEquals(ProxyResolution.UNRESOLVED, resolve(proxyNode().copy(bounds = NodeBounds(60, 60, 90, 90))).outcome)
        assertEquals(ProxyResolution.UNRESOLVED, resolve(proxyNode().copy(bounds = NodeBounds(0, 0, 0, 0))).outcome)
    }
    @Test fun rightBottomEdgesAreExcluded() {
        assertEquals(ProxyResolution.UNRESOLVED, ProxyPointResolver.resolve(100f, 100f, "org.target", listOf(proxyNode())).outcome)
    }
    @Test fun sensitiveNodeBlocksParentCandidateRetention() {
        assertEquals(ProxyPointResult(ProxyResolution.SENSITIVE), resolve(proxyNode("parent", emptyList()), proxyNode().copy(password = true)))
    }
    @Test fun passwordInputTypeIsAlsoSensitive() { assertEquals(ProxyResolution.SENSITIVE, resolve(proxyNode().copy(inputType = 129)).outcome) }
    @Test fun nonActionableIsUnresolvedButScrollableIsWeakEvidence() {
        assertEquals(ProxyResolution.UNRESOLVED, resolve(proxyNode(clickable = false)).outcome)
        assertEquals(ProxyResolution.UNIQUE, resolve(proxyNode(clickable = false).copy(scrollable = true)).outcome)
    }
    @Test fun textAndDescriptionsNeverAffectResolution() {
        val normal = resolve(proxyNode())
        val changed = resolve(proxyNode().copy(text = "OTHER", contentDescription = "OTHER", siblingTexts = listOf("OTHER")))
        assertEquals(normal, changed); assertFalse(normal.toString().contains("PRIVATE"))
    }
    @Test fun nodeBoundAndNonFinitePointAreRejected() {
        assertEquals(ProxyResolution.UNRESOLVED, ProxyPointResolver.resolve(1f, 1f, "org.target", List(5_001) { proxyNode() }).outcome)
        assertEquals(ProxyResolution.UNRESOLVED, ProxyPointResolver.resolve(Float.POSITIVE_INFINITY, 1f, "org.target", listOf(proxyNode())).outcome)
    }
    @Test fun identityCopiesPathAndHasNoBoundsOrLocalId() {
        val path = mutableListOf(0); val result = resolve(proxyNode(path = path)).candidate!!; path.add(1)
        assertEquals(listOf(0), result.path)
        assertFalse(result.toString().contains("NodeBounds")); assertFalse(result.toString().contains("node-target"))
    }
    @Test fun afterFocusedEditableAndNewNodeAreDiagnosed() {
        val before = ProxyScreen.from(proxySnapshot(nodes = listOf(proxyNode("old"))))
        val node = proxyNode("new", editable = true)
        val after = ProxyScreen.from(proxySnapshot("after", nodes = listOf(node), focus = mapOf(node.nodeId to true)))
        val diff = compareProxyScreens(before, after)
        assertTrue(diff.uniqueFocusedAfter); assertTrue(diff.uniqueEditableFocusedAfter); assertTrue(diff.newEditableAfter); assertTrue(diff.treeChanged)
    }
    @Test fun multipleFocusedNodesAreNotUnique() {
        val nodes = listOf(proxyNode("a", editable = true), proxyNode("b", editable = true))
        val before = ProxyScreen.from(proxySnapshot())
        val after = ProxyScreen.from(proxySnapshot("after", nodes = nodes, focus = nodes.associate { it.nodeId to true }))
        val diff = compareProxyScreens(before, after); assertFalse(diff.uniqueFocusedAfter); assertFalse(diff.uniqueEditableFocusedAfter)
    }
    @Test fun missingFocusIsNotInventedFromFocusable() {
        val s = ProxyScreen.from(proxySnapshot(nodes = listOf(proxyNode().copy(focusable = true))))
        assertFalse(compareProxyScreens(s, s).uniqueFocusedAfter)
    }
    @Test fun signatureComparisonOmitsLiteralLabels() {
        val first = ProxyScreen.from(proxySnapshot())
        assertTrue(first.signature.anchorLabels.isEmpty()); assertFalse(first.toString().contains("PRIVATE"))
        assertTrue(compareProxyScreens(first, first.copy(signature = first.signature.copy(windowClassName = "NewWindow"))).screenChanged)
    }
    @Test fun sensitiveNodesAreAbsentFromStructuralBeforeAndAfter() {
        val node = proxyNode(editable = true).copy(password = true)
        val s = ProxyScreen.from(proxySnapshot(nodes = listOf(node), focus = mapOf(node.nodeId to true)))
        assertTrue(s.nodes.isEmpty()); assertTrue(s.focused.isEmpty()); assertFalse(s.toString().contains("PRIVATE"))
    }
    @Test fun focusSidecarDoesNotModifySerializedNodeSchema() {
        val encoded = EchoFlowJson.format.encodeToString(proxyNode())
        assertFalse(encoded.contains("inputFocus")); assertFalse(encoded.contains("focused"))
    }
    @Test fun canonicalWalkerCollectsFocusOutsideSerializedModelsAndClosesHandle() {
        val sessions = AccessibilitySessionController(); sessions.start("org.target")
        var closed = false
        val root = object : SnapshotNode {
            override val packageName = "org.target"
            override val windowId = 1
            override val childCount = 0
            override fun child(index: Int): SnapshotNode? = null
            override fun read(limits: SnapshotLimits) = NodeRead(proxyNode(), inputFocused = true)
            override fun close() { closed = true }
        }
        val result = AccessibilitySnapshotEngine(sessions).capture("org.target", SnapshotTrigger.MANUAL_REQUEST) { root }
        assertEquals(CaptureStatus.SUCCESS, result.status); assertEquals(mapOf("n0" to true), result.snapshot!!.inputFocus); assertTrue(closed)
        try { (result.snapshot.inputFocus as MutableMap)["bad"] = false; fail() } catch (_: UnsupportedOperationException) { }
    }
    @Test fun canonicalWalkerDoesNotRetainSensitiveFocus() {
        val sessions = AccessibilitySessionController(); sessions.start("org.target")
        val root = object : SnapshotNode {
            override val packageName = "org.target"; override val windowId = 1; override val childCount = 0
            override fun child(index: Int): SnapshotNode? = null
            override fun read(limits: SnapshotLimits) = NodeRead(proxyNode().copy(password = true), inputFocused = true)
            override fun close() = Unit
        }
        val result = AccessibilitySnapshotEngine(sessions).capture("org.target", SnapshotTrigger.MANUAL_REQUEST) { root }
        assertTrue(result.snapshot!!.inputFocus.isEmpty())
    }
    @Test fun unchangedEditableFocusIsNotAnAppearedNodeOrEffect() {
        val node = proxyNode(editable = true)
        val before = ProxyScreen.from(proxySnapshot(nodes = listOf(node), focus = mapOf(node.nodeId to true)))
        val diff = compareProxyScreens(before, before.copy(id = "after"))
        assertFalse(diff.uniqueFocusedAfter); assertFalse(diff.uniqueEditableFocusedAfter); assertFalse(diff.observedEffect)
    }
    @Test fun editableFocusTransitionIsObservedEffect() {
        val node = proxyNode(editable = true)
        val before = ProxyScreen.from(proxySnapshot(nodes = listOf(node)))
        val after = ProxyScreen.from(proxySnapshot("after", nodes = listOf(node), focus = mapOf(node.nodeId to true)))
        val diff = compareProxyScreens(before, after)
        assertTrue(diff.uniqueEditableFocusedAfter); assertTrue(diff.observedEffect); assertFalse(diff.treeChanged)
    }
    @Test fun signatureOnlyChangeIsObservedEffect() {
        val before = ProxyScreen.from(proxySnapshot())
        val diff = compareProxyScreens(before, before.copy(signature = before.signature.copy(windowClassName = "Changed")))
        assertTrue(diff.screenChanged); assertTrue(diff.observedEffect); assertFalse(diff.treeChanged)
    }
    @Test fun newlyAppearedEditableNodeIsObservedEffect() {
        val before = ProxyScreen.from(proxySnapshot(nodes = emptyList()))
        val after = ProxyScreen.from(proxySnapshot("after", nodes = listOf(proxyNode(editable = true))))
        val diff = compareProxyScreens(before, after)
        assertTrue(diff.newEditableAfter); assertTrue(diff.observedEffect)
    }

}
