package com.echoflow.accessibility

import org.junit.Assert.*
import org.junit.Test

class ProxyGeometryDiagnosticsTest {
    private fun node(id: String, path: Int, bounds: NodeBounds = NodeBounds(0, 0, 100, 100)) =
        proxyNode(id, listOf(path)).copy(bounds = bounds)
    private fun result(nodes: List<UiNodeDescriptor>, x: Float = 25f, y: Float = 25f) =
        ProxyPointResolver.resolve(x, y, "org.target", nodes)
    private fun diagnostics(nodes: List<UiNodeDescriptor>, x: Float = 25f, y: Float = 25f): ProxyAmbiguityDiagnostics {
        val r = result(nodes, x, y); assertEquals(ProxyResolution.AMBIGUOUS, r.outcome); assertNull(r.candidate)
        return r.ambiguity!!
    }
    private fun role(className: String, id: String? = "arbitrary", editable: Boolean = false): ProxyAmbiguityCandidate =
        diagnostics(listOf(node("one", 0).copy(className = className, viewIdResourceName = id, editable = editable), node("two", 1))).candidates[0]

    @Test fun smallerContainingRegionRanksStrongerWithoutResolving() {
        val d = diagnostics(listOf(node("broad", 0), node("tight", 1, NodeBounds(20, 20, 30, 30))))
        assertEquals(2, d.candidates[0].geometryAreaRank); assertEquals(1, d.candidates[1].geometryAreaRank)
        assertEquals("broad", d.candidates[0].resourceId) // Ranks do not reorder candidates.
    }
    @Test fun equalAreaTiesUseDenseRanks() {
        val d = diagnostics(listOf(node("a", 0, NodeBounds(0, 0, 50, 50)),
            node("b", 1, NodeBounds(10, 10, 60, 60)), node("c", 2)))
        assertEquals(listOf(1, 1, 2), d.candidates.map { it.geometryAreaRank })
    }
    @Test fun closerCenterRanksStronger() {
        val d = diagnostics(listOf(node("far", 0), node("near", 1, NodeBounds(0, 0, 50, 50))))
        assertEquals(listOf(2, 1), d.candidates.map { it.centerProximityRank })
    }
    @Test fun equalCenterDistancesTie() {
        val d = diagnostics(listOf(node("a", 0, NodeBounds(0, 0, 40, 40)), node("b", 1, NodeBounds(10, 10, 50, 50))))
        assertEquals(listOf(1, 1), d.candidates.map { it.centerProximityRank })
    }
    @Test fun rankingIsIndependentOfInputOrder() {
        val nodes = listOf(node("broad", 2), node("tight", 1, NodeBounds(20, 20, 30, 30)), node("middle", 0, NodeBounds(0, 0, 50, 50)))
        assertEquals(diagnostics(nodes).display(), diagnostics(nodes.reversed()).display())
    }
    @Test fun ranksIncludeCandidatesBeyondRetainedFive() {
        val nodes = (0..4).map { node("broad$it", it) } + node("tight", 5, NodeBounds(20, 20, 30, 30))
        val d = diagnostics(nodes); assertTrue(d.truncated); assertEquals(6, d.candidateCount)
        assertTrue(d.candidates.all { it.geometryAreaRank == 2 && it.centerProximityRank == 2 })
    }
    @Test fun geometryCalculationsDoNotOverflowIntegerExtremes() {
        val d = diagnostics(listOf(node("huge", 0, NodeBounds(Int.MIN_VALUE, Int.MIN_VALUE, Int.MAX_VALUE, Int.MAX_VALUE)), node("small", 1)))
        assertEquals(listOf(2, 1), d.candidates.map { it.geometryAreaRank })
        assertEquals(listOf(2, 1), d.candidates.map { it.centerProximityRank })
    }
    @Test fun gridViewIsCollectionDespiteClickableAndResourceId() {
        assertEquals(ProxyStructuralRole.COLLECTION_CONTAINER, role("android.widget.GridView").structuralRole)
    }
    @Test fun recyclerViewIsCollection() {
        assertEquals(ProxyStructuralRole.COLLECTION_CONTAINER, role("androidx.recyclerview.widget.RecyclerView").structuralRole)
    }
    @Test fun listViewIsCollection() {
        assertEquals(ProxyStructuralRole.COLLECTION_CONTAINER, role("android.widget.ListView").structuralRole)
    }
    @Test fun knownPagersAndAdapterViewsAreCollections() {
        for (name in listOf("androidx.viewpager.widget.ViewPager", "androidx.viewpager2.widget.ViewPager2", "android.widget.AdapterView", "android.widget.ExpandableListView"))
            assertEquals(ProxyStructuralRole.COLLECTION_CONTAINER, role(name).structuralRole)
    }
    @Test fun anonymousClickableViewGroupIsGenericContainer() {
        assertEquals(ProxyStructuralRole.GENERIC_CONTAINER, role("android.view.ViewGroup", null).structuralRole)
    }
    @Test fun resourceBearingClickableLinearLayoutRemainsClickableControl() {
        val d = role("android.widget.LinearLayout")
        assertEquals(ProxyStructuralRole.CLICKABLE_CONTROL, d.structuralRole); assertTrue(d.hasResourceId)
    }
    @Test fun editableTakesPrecedenceOverClassCategory() {
        assertEquals(ProxyStructuralRole.EDITABLE_CONTROL, role("android.widget.GridView", editable = true).structuralRole)
    }
    @Test fun resourcePresenceDoesNotParseWordsOrTreatBlankAsId() {
        for (id in listOf("alpha", "search", "banner", "random"))
            assertEquals(ProxyStructuralRole.CLICKABLE_CONTROL, role("android.widget.LinearLayout", id).structuralRole)
        assertFalse(role("android.view.ViewGroup", null).hasResourceId)
        assertFalse(role("android.view.ViewGroup", " ").hasResourceId)
        assertEquals(ProxyStructuralRole.CLICKABLE_CONTROL, role("custom.GridView").structuralRole)
    }
    @Test fun geometryExportsOnlyRanksAndRoleNeverRawValues() {
        val nodes = listOf(node("a", 0, NodeBounds(1100, 2200, 1900, 2900)), node("b", 1, NodeBounds(1200, 2300, 1600, 2700)))
        val d = diagnostics(nodes, 1347.25f, 2459.75f)
        val ui = ProxyDiagnostics(false, false, ProxyStatus.COMPLETED, emptyMap(), null, null, null, null, d).display()
        for (raw in listOf("1347.25", "2459.75", "1100", "2200", "1900", "2900", "1200", "2300", "1600", "2700", "560000", "NodeBounds"))
            assertFalse(raw, ui.contains(raw))
        val forbidden = setOf("x", "y", "left", "top", "right", "bottom", "width", "height", "area", "distance", "bounds")
        assertFalse(ProxyAmbiguityCandidate::class.java.declaredFields.any { it.name in forbidden || it.type == Float::class.javaPrimitiveType || it.type == Double::class.javaPrimitiveType })
        assertTrue(ui.contains("areaRank=")); assertTrue(ui.contains("centerRank=")); assertTrue(ui.contains("role=")); assertTrue(ui.contains("hasResourceId=true"))
    }
    @Test fun geometryDoesNotAlterUniqueUnresolvedOrSensitiveOutcomes() {
        assertEquals(ProxyResolution.UNIQUE, result(listOf(node("one", 0))).outcome)
        assertNull(result(listOf(node("one", 0))).ambiguity)
        assertEquals(ProxyResolution.UNRESOLVED, result(emptyList()).outcome)
        val sensitive = result(listOf(node("one", 0), node("secret", 1).copy(password = true)))
        assertEquals(ProxyResolution.SENSITIVE, sensitive.outcome); assertNull(sensitive.ambiguity)
    }
}
