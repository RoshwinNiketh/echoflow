package com.echoflow.recording

import com.echoflow.accessibility.*
import org.junit.Assert.*
import org.junit.Test

class TouchPointResolverTest {
    private val pkg = "org.example.target"
    private fun node(id: String = "view", path: List<Int> = listOf(0), clickable: Boolean = true, editable: Boolean = false,
        bounds: NodeBounds = NodeBounds(0, 0, 100, 100)) = UiNodeDescriptor("local", pkg, "Widget", id,
        "private literal", "private description", bounds, clickable, true, false, editable, false, true, path,
        siblingTexts = listOf("private sibling"))
    private fun resolve(vararg nodes: UiNodeDescriptor) = TouchPointResolver.resolve(25.75f, 30.25f, pkg, nodes.toList())
    private fun unique(result: TouchPointResult) = (result as TouchPointResult.Unique).candidate

    @Test fun uniqueClickableResolves() { assertEquals("view", unique(resolve(node())).resourceId) }
    @Test fun uniqueEditableResolves() { assertTrue(unique(resolve(node(clickable = false, editable = true))).editable) }
    @Test fun genericParentAndClickableChildChoosesChild() {
        val parent = node("parent", emptyList(), false).copy(scrollable = true)
        assertEquals("child", unique(resolve(parent, node("child"))).resourceId)
    }
    @Test fun genericParentAndEditableChildChoosesEditableChild() {
        val parent = node("parent", emptyList(), false).copy(scrollable = true)
        assertEquals("child", unique(resolve(parent, node("child", editable = true))).resourceId)
    }
    @Test fun actionableDescendantWithSmallerBoundsBeatsActionableParent() {
        val parent = node("parent", emptyList())
        val child = node("child", listOf(0), bounds = NodeBounds(10, 10, 50, 50))
        assertEquals("child", unique(resolve(parent, child)).resourceId)
    }
    @Test fun unrelatedEquallyPlausibleCandidatesAreAmbiguous() {
        assertEquals(TouchPointResult.Ambiguous, resolve(node("a", listOf(0)), node("b", listOf(1))))
    }
    @Test fun unrelatedSmallerOverlapDoesNotWinByAreaAlone() {
        assertEquals(TouchPointResult.Ambiguous, resolve(node("a", listOf(0)), node("b", listOf(1), bounds = NodeBounds(20, 20, 40, 40))))
    }
    @Test fun inconsistentDescendantGeometryIsAmbiguous() {
        assertEquals(TouchPointResult.Ambiguous, resolve(node("parent", emptyList(), bounds = NodeBounds(0, 0, 50, 50)), node("child")))
    }
    @Test fun duplicateIdentitiesFailAmbiguous() { assertEquals(TouchPointResult.Ambiguous, resolve(node(), node())) }
    @Test fun noContainingNodeIsUnresolved() {
        assertEquals(TouchPointResult.Unresolved, resolve(node(bounds = NodeBounds(40, 40, 60, 60))))
    }
    @Test fun invisibleAndDisabledAreIgnored() {
        assertEquals(TouchPointResult.Unresolved, resolve(node().copy(visibleToUser = false), node().copy(enabled = false)))
    }
    @Test fun foreignPackageNodesAreIgnored() {
        assertEquals(TouchPointResult.Unresolved, resolve(node().copy(packageName = "foreign")))
    }
    @Test fun sensitiveNodeBlocksCandidateAndGenericAncestorFallback() {
        val parent = node("parent", emptyList())
        assertEquals(TouchPointResult.Unresolved, resolve(parent, node().copy(password = true)))
    }
    @Test fun sensitiveInputTypeBlocksCandidateWithoutPasswordFlag() {
        assertEquals(TouchPointResult.Unresolved, resolve(node().copy(inputType = 129)))
    }
    @Test fun textDoesNotParticipateAndIsNeverRetained() {
        val first = unique(resolve(node()))
        val second = unique(resolve(node().copy(text = "changed literal", contentDescription = "changed", siblingTexts = listOf("changed"))))
        assertEquals(first, second)
        assertFalse(first.toString().contains("private")); assertFalse(first.toString().contains("25.75"))
        assertFalse(first.toString().contains("30.25"))
    }
    @Test fun scrollableIsWeakerButUsefulIfAlone() {
        assertEquals("view", unique(resolve(node(clickable = false).copy(scrollable = true))).resourceId)
    }
    @Test fun nonActionableContainerIsNotCandidate() {
        assertEquals(TouchPointResult.Unresolved, resolve(node(clickable = false)))
    }
    @Test fun supportedActionsCanSupplyOnlyWeakEvidence() {
        val weak = node("weak", emptyList(), clickable = false).copy(supportedActions = listOf(4096))
        assertEquals("weak", unique(resolve(weak)).resourceId)
        assertEquals("strong", unique(resolve(weak, node("strong"))).resourceId)
    }
    @Test fun nanAndInfinitePointsFailClosed() {
        assertEquals(TouchPointResult.Unresolved, TouchPointResolver.resolve(Float.NaN, 1f, pkg, listOf(node())))
        assertEquals(TouchPointResult.Unresolved, TouchPointResolver.resolve(1f, Float.POSITIVE_INFINITY, pkg, listOf(node())))
    }
    @Test fun halfOpenBoundsAndEmptyBoundsAreHandled() {
        assertEquals(TouchPointResult.Unresolved, TouchPointResolver.resolve(100f, 50f, pkg, listOf(node())))
        assertEquals(TouchPointResult.Unresolved, resolve(node(bounds = NodeBounds(20, 20, 20, 40))))
    }
    @Test fun nodeBudgetIsHardBound() {
        assertEquals(TouchPointResult.Unresolved, TouchPointResolver.resolve(1f, 1f, pkg, List(5_001) { node() }))
    }
    @Test fun snapshotLocalIdIsNotRetainedAndPathIsCopied() {
        val path = mutableListOf(0); val result = unique(resolve(node(path = path).copy(nodeId = "ephemeral-node-id")))
        path.add(1); assertEquals(listOf(0), result.path); assertFalse(result.toString().contains("ephemeral-node-id"))
    }
}
