package com.echoflow.v2.spatial

import com.echoflow.v2.model.*
import java.util.Collections
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.round

/** Pure post-OCR geometry. Never reads text, package names, bitmap/Android handles or selectors. */
object SpatialGraphBuilder {
    const val MAX_ELEMENTS = 200
    const val MAX_GROUP_MEMBERS = 32
    const val MAX_GROUPS = MAX_ELEMENTS // No forced merging of distant singleton regions.
    const val MAX_NEAR_NEIGHBORS = 6
    const val MAX_ASSOCIATION_CANDIDATES = 6
    const val MAX_RELATION_EMISSIONS_PER_ELEMENT = 3 * MAX_NEAR_NEIGHBORS + 2 * 4
    const val MAX_RELATIONS = MAX_ELEMENTS * MAX_RELATION_EMISSIONS_PER_ELEMENT
    const val ALIGNMENT_OVERLAP_RATIO = .45
    const val ROW_TOLERANCE_HEIGHT_FACTOR = .35
    const val GROUP_GAP_HEIGHT_FACTOR = 2.5
    const val LOCAL_HORIZONTAL_GAP_FRACTION = .12
    const val ROW_BRIDGE_GAP_FRACTION = .35
    const val CONNECTED_COLUMN_OVERLAP_RATIO = .15
    const val NEAR_HEIGHT_FACTOR = 20.0
    const val HORIZONTAL_DISTANCE_WEIGHT = .25
    const val VERTICAL_DISTANCE_WEIGHT = 4.0
    const val ASSOCIATION_PROXIMITY_WEIGHT = .55
    const val ASSOCIATION_GROUP_WEIGHT = .20
    const val ASSOCIATION_ROW_WEIGHT = .15
    const val ASSOCIATION_OVERLAP_WEIGHT = .10
    private val horizontalDistanceScale = kotlin.math.sqrt(HORIZONTAL_DISTANCE_WEIGHT)
    private val verticalDistanceScale = kotlin.math.sqrt(VERTICAL_DISTANCE_WEIGHT)
    private val readingOrder = compareBy<VisualElement>({ it.bounds.top }, { it.bounds.left }, { it.id })
    private fun <T> frozen(values: Collection<T>): List<T> = Collections.unmodifiableList(ArrayList(values))
    private fun score(value: Double): Float = (round(value.coerceIn(0.0, 1.0) * 10_000) / 10_000).toFloat()

    fun sameRow(a: VisualRect, b: VisualRect, tolerancePx: Double): Boolean = !a.isEmpty && !b.isEmpty &&
        (RectGeometry.verticalOverlapRatio(a, b) >= ALIGNMENT_OVERLAP_RATIO ||
            abs(RectGeometry.centerY(a) - RectGeometry.centerY(b)) <= tolerancePx)
    fun sameColumn(a: VisualRect, b: VisualRect, tolerancePx: Double): Boolean = !a.isEmpty && !b.isEmpty &&
        (RectGeometry.horizontalOverlapRatio(a, b) >= ALIGNMENT_OVERLAP_RATIO ||
            abs(RectGeometry.centerX(a) - RectGeometry.centerX(b)) <= tolerancePx)
    fun weightedDistance(a: VisualRect, b: VisualRect, screenWidth: Int, screenHeight: Int): Double {
        require(screenWidth > 0 && screenHeight > 0)
        return hypot(horizontalDistanceScale * (RectGeometry.centerX(a) - RectGeometry.centerX(b)) / screenWidth,
            verticalDistanceScale * (RectGeometry.centerY(a) - RectGeometry.centerY(b)) / screenHeight)
    }

    fun build(graph: VisualUiGraph): SpatialUiGraph {
        require(graph.screenWidth > 0 && graph.screenHeight > 0)
        require(graph.elements.size <= MAX_ELEMENTS) { "Flat graph exceeds bounded OCR contract" }
        require(graph.elements.map { it.id }.distinct().size == graph.elements.size && graph.elements.all { it.id >= 0 }) {
            "Flat element IDs must be unique and nonnegative"
        }
        val width = graph.screenWidth; val height = graph.screenHeight
        val elements = graph.elements.filter { !it.bounds.isEmpty && it.bounds == it.bounds.clamp(width, height) }.sortedWith(readingOrder)
        val heights = elements.map { it.bounds.height.toDouble() }.sorted()
        val median = when {
            heights.isEmpty() -> 0.0
            heights.size % 2 == 1 -> heights[heights.size / 2]
            else -> (heights[heights.size / 2 - 1] + heights[heights.size / 2]) / 2
        }
        val scale = if (median > 0) median else height * .015
        val rowTolerance = (scale * ROW_TOLERANCE_HEIGHT_FACTOR).coerceIn(height * .0025, height * .0125)
        val columnTolerance = (scale * ROW_TOLERANCE_HEIGHT_FACTOR).coerceIn(width * .0025, width * .0125)
        val groupGap = (scale * GROUP_GAP_HEIGHT_FACTOR).coerceIn(height * .025, height * .08)
        val nearLimit = (scale / height * NEAR_HEIGHT_FACTOR).coerceIn(.22, .40)
        val directionLimit = maxOf(nearLimit, .35)

        // Adaptive section sweep uses the union's bottom, not just the last narrow OCR line.
        val sections = mutableListOf<MutableList<VisualElement>>()
        var sectionBounds: VisualRect? = null
        for (element in elements) {
            if (sectionBounds == null || element.bounds.top - sectionBounds.bottom.toDouble() > groupGap) {
                sections.add(mutableListOf(element)); sectionBounds = element.bounds
            } else {
                sections.last().add(element); sectionBounds = RectGeometry.union(sectionBounds, element.bounds)
            }
        }
        val groupMembers = mutableListOf<List<VisualElement>>()
        var splitComponents = 0
        for (section in sections) {
            val parent = IntArray(section.size) { it }
            fun root(index: Int): Int { var value = index; while (parent[value] != value) value = parent[value]; return value }
            for (i in section.indices) for (j in i + 1 until section.size) {
                val a = section[i].bounds; val b = section[j].bounds
                val horizontalGap = RectGeometry.horizontalGap(a, b)
                val connected = RectGeometry.verticalGap(a, b) <= groupGap &&
                    (RectGeometry.horizontalOverlapRatio(a, b) >= CONNECTED_COLUMN_OVERLAP_RATIO ||
                        horizontalGap <= width * LOCAL_HORIZONTAL_GAP_FRACTION ||
                        (sameRow(a, b, rowTolerance) && horizontalGap <= width * ROW_BRIDGE_GAP_FRACTION))
                if (connected) { val first = root(i); val second = root(j); parent[maxOf(first, second)] = minOf(first, second) }
            }
            val components = section.indices.groupBy(::root).values
            for (component in components) {
                val members = component.map { section[it] }.sortedWith(readingOrder)
                if (members.size > MAX_GROUP_MEMBERS) splitComponents++
                groupMembers.addAll(members.chunked(MAX_GROUP_MEMBERS))
            }
        }
        fun bounds(members: List<VisualElement>) = members.map { it.bounds }.reduce(RectGeometry::union)
        val groups = groupMembers.sortedWith(compareBy({ bounds(it).top }, { bounds(it).left }, { it.first().id }))
            .mapIndexed { id, members -> SpatialGroup(id, bounds(members), frozen(members.map { it.id })) }
        val groupByElement = groups.flatMap { group -> group.memberIds.map { it to group.id } }.toMap()
        val relations = linkedSetOf<SpatialRelation>()
        val contexts = elements.map { element ->
            data class Neighbor(val element: VisualElement, val distance: Double)
            val neighbors = elements.filter { it.id != element.id }.map { Neighbor(it, weightedDistance(element.bounds, it.bounds, width, height)) }
                .sortedWith(compareBy({ it.distance }, { it.element.bounds.top }, { it.element.bounds.left }, { it.element.id }))
            val nearby = neighbors.filter { it.distance <= nearLimit }.take(MAX_NEAR_NEIGHBORS)
            val directional = neighbors.filter { it.distance <= directionLimit }
            val a = element.bounds
            val left = directional.firstOrNull { RectGeometry.centerX(it.element.bounds) < RectGeometry.centerX(a) &&
                (sameRow(a, it.element.bounds, rowTolerance) || it.distance <= nearLimit) }?.element?.id
            val right = directional.firstOrNull { RectGeometry.centerX(it.element.bounds) > RectGeometry.centerX(a) &&
                (sameRow(a, it.element.bounds, rowTolerance) || it.distance <= nearLimit) }?.element?.id
            val above = directional.firstOrNull { RectGeometry.centerY(it.element.bounds) < RectGeometry.centerY(a) - rowTolerance &&
                (sameColumn(a, it.element.bounds, columnTolerance) || it.distance <= nearLimit) }?.element?.id
            val below = directional.firstOrNull { RectGeometry.centerY(it.element.bounds) > RectGeometry.centerY(a) + rowTolerance &&
                (sameColumn(a, it.element.bounds, columnTolerance) || it.distance <= nearLimit) }?.element?.id
            fun direction(id: Int?, forward: SpatialRelationType, reverse: SpatialRelationType) {
                if (id != null) { relations.add(SpatialRelation(element.id, id, forward)); relations.add(SpatialRelation(id, element.id, reverse)) }
            }
            direction(left, SpatialRelationType.RIGHT_OF, SpatialRelationType.LEFT_OF)
            direction(right, SpatialRelationType.LEFT_OF, SpatialRelationType.RIGHT_OF)
            direction(above, SpatialRelationType.BELOW, SpatialRelationType.ABOVE)
            direction(below, SpatialRelationType.ABOVE, SpatialRelationType.BELOW)
            for (neighbor in nearby) {
                val b = neighbor.element.bounds; val id = neighbor.element.id
                relations.add(SpatialRelation(element.id, id, SpatialRelationType.NEAR, score(1 - neighbor.distance / nearLimit)))
                if (sameRow(a, b, rowTolerance)) relations.add(SpatialRelation(element.id, id, SpatialRelationType.SAME_ROW))
                if (sameColumn(a, b, columnTolerance)) relations.add(SpatialRelation(element.id, id, SpatialRelationType.SAME_COLUMN))
            }
            val groupId = groupByElement.getValue(element.id)
            val localIds = (nearby.map { it.element.id } + listOfNotNull(left, right, above, below)).toSet()
            val candidates = neighbors.filter { groupByElement.getValue(it.element.id) == groupId || it.element.id in localIds }
                .map { neighbor ->
                    val b = neighbor.element.bounds
                    val value = ASSOCIATION_PROXIMITY_WEIGHT * (1 - neighbor.distance / nearLimit).coerceIn(0.0, 1.0) +
                        (if (groupByElement.getValue(neighbor.element.id) == groupId) ASSOCIATION_GROUP_WEIGHT else 0.0) +
                        (if (sameRow(a, b, rowTolerance)) ASSOCIATION_ROW_WEIGHT else 0.0) +
                        ASSOCIATION_OVERLAP_WEIGHT * RectGeometry.horizontalOverlapRatio(a, b)
                    neighbor to value
                }.sortedWith(compareByDescending<Pair<Neighbor, Double>> { it.second }.thenBy { it.first.distance }
                    .thenBy { it.first.element.bounds.top }.thenBy { it.first.element.bounds.left }.thenBy { it.first.element.id })
                .take(MAX_ASSOCIATION_CANDIDATES).map { SpatialAssociationCandidate(it.first.element.id, score(it.second)) }
            SpatialElementContext(element.id, groupId, left, right, above, below, frozen(nearby.map { it.element.id }), frozen(candidates))
        }
        val sortedRelations = relations.sortedWith(compareBy({ it.fromId }, { it.toId }, { it.type.ordinal }))
        check(groups.size <= MAX_GROUPS && sortedRelations.size <= elements.size * MAX_RELATION_EMISSIONS_PER_ELEMENT)
        return SpatialUiGraph(schemaVersion = 1, visualGraph = graph, groups = frozen(groups), relations = frozen(sortedRelations), contexts = frozen(contexts),
            diagnostics = SpatialGraphDiagnostics(graph.elements.size, elements.size, graph.elements.size - elements.size, median,
                rowTolerance, columnTolerance, groupGap, nearLimit, groups.size, sortedRelations.size, contexts.size, splitComponents))
    }
}
