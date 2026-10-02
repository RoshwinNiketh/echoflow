package com.echoflow.v2

import com.echoflow.v2.model.*
import com.echoflow.v2.spatial.SpatialGraphBuilder as B
import com.echoflow.v2.spatial.RectGeometry
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class SpatialGraphBuilderTest {
    private fun e(id: Int, left: Int, top: Int, right: Int, bottom: Int) = SpatialGraphFixtures.element(id, VisualRect(left, top, right, bottom))
    private fun build(vararg elements: VisualElement) = B.build(SpatialGraphFixtures.graph(elements.toList()))
    private fun SpatialUiGraph.context(id: Int) = contexts.single { it.elementId == id }
    @Test fun alignedHorizontalNeighborsHaveSameRowAndReciprocalDirections() {
        val graph = build(e(0, 50, 100, 150, 140), e(1, 300, 100, 400, 140))
        assertTrue(graph.relations.contains(SpatialRelation(0, 1, SpatialRelationType.SAME_ROW)))
        assertTrue(graph.relations.contains(SpatialRelation(0, 1, SpatialRelationType.LEFT_OF)))
        assertTrue(graph.relations.contains(SpatialRelation(1, 0, SpatialRelationType.RIGHT_OF)))
    }
    @Test fun substantiallySeparatedRowsAreNotSameRow() {
        val graph = build(e(0, 50, 100, 150, 140), e(1, 50, 600, 150, 640))
        assertFalse(graph.relations.any { it.type == SpatialRelationType.SAME_ROW })
    }
    @Test fun sameColumnUsesHorizontalAlignmentAndInclusiveOverlapBoundary() {
        val a = VisualRect(0, 0, 100, 100)
        assertTrue(B.sameColumn(a, VisualRect(55, 200, 155, 300), 0.0))
        assertFalse(B.sameColumn(a, VisualRect(56, 200, 156, 300), 0.0))
        val graph = build(e(0, 100, 100, 200, 140), e(1, 100, 200, 200, 240))
        assertTrue(graph.relations.contains(SpatialRelation(0, 1, SpatialRelationType.SAME_COLUMN)))
    }
    @Test fun overlapThresholdAndCenterToleranceHaveDeterministicInclusiveBoundaries() {
        val a = VisualRect(0, 0, 100, 100)
        assertTrue(B.sameRow(a, VisualRect(200, 55, 300, 155), 0.0))
        assertFalse(B.sameRow(a, VisualRect(200, 56, 300, 156), 0.0))
        assertTrue(B.sameRow(VisualRect(0, 0, 10, 10), VisualRect(20, 12, 30, 22), 12.0))
        assertFalse(B.sameRow(VisualRect(0, 0, 10, 10), VisualRect(20, 12, 30, 22), 11.9))
    }
    @Test fun nearestDirectionsPreferLocalCandidatesInEachDirection() {
        val graph = build(e(10, 400, 400, 500, 450), e(11, 300, 400, 380, 450), e(12, 100, 400, 200, 450),
            e(13, 600, 400, 680, 450), e(14, 850, 400, 950, 450), e(15, 400, 300, 500, 350),
            e(16, 400, 100, 500, 150), e(17, 400, 500, 500, 550), e(18, 400, 800, 500, 850))
        val context = graph.context(10)
        assertEquals(11, context.nearestLeftId); assertEquals(13, context.nearestRightId)
        assertEquals(15, context.nearestAboveId); assertEquals(17, context.nearestBelowId)
        assertTrue(graph.relations.contains(SpatialRelation(10, 15, SpatialRelationType.BELOW)))
        assertTrue(graph.relations.contains(SpatialRelation(15, 10, SpatialRelationType.ABOVE)))
    }
    @Test fun identicalDistanceAndBoundsBreakTiesByExistingId() {
        val graph = build(e(9, 400, 100, 500, 150), e(7, 200, 100, 300, 150), e(3, 200, 100, 300, 150))
        assertEquals(3, graph.context(9).nearestLeftId)
        assertEquals(listOf(3, 7), graph.context(9).nearbyIds)
    }
    @Test fun farAwayElementsDoNotGetAllPairsDirectionsOrNearRelations() {
        val graph = build(e(0, 10, 10, 100, 50), e(1, 800, 1700, 900, 1740))
        assertTrue(graph.relations.isEmpty()); assertTrue(graph.contexts.all { it.nearbyIds.isEmpty() })
    }
    @Test fun headerAndTwoRegionsSplitAtLargeVerticalGaps() {
        val graph = build(e(0, 50, 50, 300, 100), e(1, 50, 400, 350, 450), e(2, 400, 480, 500, 530),
            e(3, 50, 1200, 350, 1250), e(4, 400, 1280, 500, 1330))
        assertEquals(listOf(listOf(0), listOf(1, 2), listOf(3, 4)), graph.groups.map { it.memberIds })
    }
    @Test fun continuousParagraphDoesNotSplitEveryLine() {
        val graph = B.build(SpatialGraphFixtures.graph((0 until 12).map { e(it, 50, 100 + it * 60, 400, 140 + it * 60) }))
        assertEquals(1, graph.groups.size); assertEquals(12, graph.groups.single().memberIds.size)
    }
    @Test fun distantColumnsDoNotMergeMerelyBecauseVerticalBandsAlign() {
        val graph = build(e(0, 10, 100, 100, 140), e(1, 10, 160, 100, 200),
            e(2, 900, 100, 990, 140), e(3, 900, 160, 990, 200))
        assertEquals(listOf(listOf(0, 1), listOf(2, 3)), graph.groups.map { it.memberIds })
    }
    @Test fun overlappingBandUsesUnionBottomInsteadOfLastNarrowLine() {
        val graph = build(e(0, 50, 100, 200, 220), e(1, 220, 150, 300, 170), e(2, 50, 300, 200, 340))
        assertEquals(1, graph.groups.size)
    }
    @Test fun medianIgnoresInvalidAndZeroBoundsWithoutChangingFlatGraph() {
        val flat = SpatialGraphFixtures.graph(listOf(e(0, 10, 10, 100, 50), e(1, 10, 100, 100, 180),
            e(2, 10, 200, 100, 200), e(3, -20, 250, 100, 300)))
        val graph = B.build(flat)
        assertEquals(60.0, graph.diagnostics.medianElementHeight, 0.0)
        assertEquals(2, graph.diagnostics.invalidBoundsCount); assertEquals(flat, graph.visualGraph)
        assertEquals(listOf(0, 1), graph.contexts.map { it.elementId })
    }
    @Test fun medianResistsOneTallOutlierAndThresholdsAreClamped() {
        val graph = build(e(0, 10, 0, 100, 40), e(1, 10, 100, 100, 150), e(2, 10, 200, 100, 260), e(3, 400, 0, 500, 600))
        assertEquals(55.0, graph.diagnostics.medianElementHeight, 0.0)
        assertEquals(137.5, graph.diagnostics.groupingGapThresholdPx, 0.0)
        val tiny = build(e(0, 10, 10, 20, 11))
        assertEquals(50.0, tiny.diagnostics.groupingGapThresholdPx, 0.0)
        val tall = build(e(0, 10, 0, 20, 1800))
        assertEquals(160.0, tall.diagnostics.groupingGapThresholdPx, 0.0)
    }
    @Test fun usesFinalPhysicalBoundsAndIgnoresProcessedOrNormalizedCoordinates() {
        val flat = SpatialGraphFixtures.observedMenu()
        val changed = flat.copy(processedWidth = 77, processedHeight = 123, scaleX = .01, scaleY = .02,
            elements = flat.elements.map { it.copy(normalizedBounds = NormalizedRect(1f, 1f, 1f, 1f)) })
        val a = B.build(flat); val b = B.build(changed)
        assertEquals(a.groups, b.groups); assertEquals(a.contexts, b.contexts); assertEquals(a.relations, b.relations)
    }
    @Test fun observedZomatoMenuGeometryKeepsTheTwoRegionsSeparate() {
        val graph = B.build(SpatialGraphFixtures.observedMenu())
        assertEquals(listOf(listOf(0), listOf(2), (3..12).toList(), (14..22).toList()), graph.groups.map { it.memberIds })
        assertNotEquals(graph.context(9).groupId, graph.context(20).groupId)
        assertEquals(graph.context(4).groupId, graph.context(9).groupId)
        assertEquals(graph.context(15).groupId, graph.context(20).groupId)
        assertTrue(graph.context(20).associationCandidates.any { it.id in 14..22 })
        assertTrue(graph.context(20).associationCandidates.none { it.id in 3..12 })
        assertTrue(graph.context(9).associationCandidates.none { it.id in 14..22 })
    }
    @Test fun repeatedIdenticalLabelsKeepDistinctIdsAndLocalContexts() {
        val elements = listOf(e(0, 50, 400, 350, 450).copy(text = "Alpha"), e(1, 400, 480, 500, 530).copy(text = "ACTION"),
            e(2, 50, 1200, 350, 1250).copy(text = "Beta"), e(3, 400, 1280, 500, 1330).copy(text = "ACTION"))
        val graph = B.build(SpatialGraphFixtures.graph(elements))
        assertEquals(graph.context(0).groupId, graph.context(1).groupId)
        assertEquals(graph.context(2).groupId, graph.context(3).groupId)
        assertNotEquals(graph.context(1).groupId, graph.context(3).groupId)
        assertEquals(listOf(0), graph.context(1).associationCandidates.map { it.id })
        assertEquals(listOf(2), graph.context(3).associationCandidates.map { it.id })
    }
    @Test fun changingTextOrPackageCannotChangeGeometricEvidence() {
        val flat = SpatialGraphFixtures.observedMenu(); val graph = B.build(flat)
        val altered = B.build(flat.copy(targetPackage = "org.example.other", elements = flat.elements.map { it.copy(text = "identical") }))
        assertEquals(graph.groups, altered.groups); assertEquals(graph.contexts, altered.contexts); assertEquals(graph.relations, altered.relations)
    }
    @Test fun proportionalScreensHaveEquivalentGroupsAndNeighborOrder() {
        fun at(width: Int, height: Int): SpatialUiGraph {
            fun box(id: Int, l: Double, t: Double, r: Double, b: Double) = e(id, (l * width).toInt(), (t * height).toInt(), (r * width).toInt(), (b * height).toInt())
            return B.build(SpatialGraphFixtures.graph(listOf(box(0, .05, .15, .3, .17), box(1, .4, .18, .5, .2),
                box(2, .05, .6, .3, .62), box(3, .4, .63, .5, .65)), width, height))
        }
        val base = at(720, 1600)
        for ((width, height) in listOf(1080 to 2400, 1272 to 2800)) {
            val graph = at(width, height)
            assertEquals(base.groups.map { it.memberIds }, graph.groups.map { it.memberIds })
            assertEquals(base.contexts.map { it.nearbyIds }, graph.contexts.map { it.nearbyIds })
            assertEquals(base.contexts.map { it.associationCandidates.map { candidate -> candidate.id } }, graph.contexts.map { it.associationCandidates.map { candidate -> candidate.id } })
        }
    }
    @Test fun boundsAreUnionOfMembersAndGroupsContainOnlyOriginalIds() {
        val graph = B.build(SpatialGraphFixtures.observedMenu()); val byId = graph.visualGraph.elements.associateBy { it.id }
        for (group in graph.groups) {
            assertEquals(group.memberIds.map { byId.getValue(it).bounds }.reduce(RectGeometry::union), group.bounds)
            assertTrue(group.memberIds.all { RectGeometry.contains(group.bounds, byId.getValue(it).bounds) })
        }
        assertEquals(byId.keys, graph.contexts.map { it.elementId }.toSet())
    }
    @Test fun emptyOneAndTwoElementGraphsAreValid() {
        val empty = build(); assertTrue(empty.groups.isEmpty()); assertTrue(empty.contexts.isEmpty()); assertTrue(empty.relations.isEmpty())
        assertEquals(0.0, empty.diagnostics.medianElementHeight, 0.0)
        val one = build(e(42, 10, 10, 100, 50)); assertEquals(listOf(42), one.groups.single().memberIds)
        assertTrue(one.contexts.single().associationCandidates.isEmpty())
        val two = build(e(10, 10, 10, 100, 50), e(20, 120, 10, 200, 50)); assertEquals(2, two.contexts.size)
    }
    @Test(timeout = 5000) fun twoHundredElementsStayBoundedDeterministicAndSerializable() {
        val flat = SpatialGraphFixtures.longGraph(); val graph = B.build(flat)
        assertEquals(graph, B.build(flat)); assertEquals(graph.compactJson(), B.build(flat).compactJson())
        assertEquals(200, graph.contexts.size)
        assertTrue(graph.groups.size <= B.MAX_GROUPS); assertTrue(graph.groups.all { it.memberIds.size <= B.MAX_GROUP_MEMBERS })
        assertTrue(graph.relations.size <= B.MAX_RELATIONS)
        assertTrue(graph.contexts.all { it.nearbyIds.size <= B.MAX_NEAR_NEIGHBORS && it.associationCandidates.size <= B.MAX_ASSOCIATION_CANDIDATES })
        assertEquals(graph.relations.size, graph.relations.distinct().size)
        assertTrue(graph.compactJson().length < 1_000_000)
    }
    @Test fun oversizeContinuousComponentSplitsByReadingOrderAtNamedMemberCap() {
        val graph = B.build(SpatialGraphFixtures.longGraph())
        assertEquals(7, graph.groups.size); assertEquals(1, graph.diagnostics.splitComponentCount)
        assertEquals((0 until 32).toList(), graph.groups.first().memberIds)
    }
    @Test fun nearbyEvidenceSurvivesAnArtificialGroupSizeBoundary() {
        val graph = B.build(SpatialGraphFixtures.longGraph())
        assertNotEquals(graph.context(31).groupId, graph.context(32).groupId)
        assertTrue(graph.context(32).nearbyIds.contains(31))
    }
    @Test fun inputListPermutationDoesNotRenumberIdsOrChangeEvidence() {
        val flat = SpatialGraphFixtures.observedMenu(); val a = B.build(flat); val b = B.build(flat.copy(elements = flat.elements.reversed()))
        assertEquals(a.groups, b.groups); assertEquals(a.contexts, b.contexts); assertEquals(a.relations, b.relations)
    }
    @Test fun roundTripSerializationHasNoSemanticOwnershipFieldsOrDuplicateText() {
        val graph = B.build(SpatialGraphFixtures.observedMenu()); val json = graph.compactJson()
        assertEquals(graph, Json.decodeFromString<SpatialUiGraph>(json))
        for (field in listOf("ownerId", "parentProductId", "primaryLabelId", "targetLabelId", "associatedItemId", "semanticParentId")) assertFalse(json.contains(field))
        assertEquals(graph.visualGraph.elements.size, Regex("\"text\":").findAll(json).count())
        assertTrue(graph.contexts.flatMap { it.associationCandidates }.all { it.score.isFinite() && it.score in 0f..1f })
    }
    @Test fun duplicateIdsOversizeInputAndInvalidDisplayRejectExplicitly() {
        for (flat in listOf(SpatialGraphFixtures.graph(listOf(e(1, 0, 0, 10, 10), e(1, 20, 0, 30, 10))),
            SpatialGraphFixtures.graph((0..200).map { e(it, 0, it, 10, it + 1) }), SpatialGraphFixtures.graph(emptyList(), width = 0))) {
            assertThrows(IllegalArgumentException::class.java) { B.build(flat) }
        }
    }
    @Test fun weightedDistanceFormulaAndAssociationFormulaMatchDocumentedGeometry() {
        val a = e(0, 100, 100, 200, 140); val b = e(1, 300, 100, 400, 140)
        assertEquals(.1, B.weightedDistance(a.bounds, b.bounds, 1000, 2000), .000001)
        val graph = build(a, b); val limit = graph.diagnostics.nearDistanceThreshold
        val expected = kotlin.math.round((.55 * (1 - .1 / limit) + .20 + .15) * 10000) / 10000
        assertEquals(expected.toFloat(), graph.context(0).associationCandidates.single().score, .000001f)
    }
}
