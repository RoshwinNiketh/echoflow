package com.echoflow.v2.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
enum class SpatialRelationType { LEFT_OF, RIGHT_OF, ABOVE, BELOW, SAME_ROW, SAME_COLUMN, NEAR }

enum class SpatialGraphFailure { INVALID_INPUT, BUILD_FAILED, RESOURCE_LIMIT }

@Serializable
data class SpatialRelation(val fromId: Int, val toId: Int, val type: SpatialRelationType, val score: Float? = null)

/** A coarse geometric hypothesis, never a semantic owner, label, parent or action target. */
@Serializable
data class SpatialGroup(val id: Int, val bounds: VisualRect, val memberIds: List<Int>)

@Serializable
data class SpatialAssociationCandidate(val id: Int, val score: Float)

@Serializable
data class SpatialElementContext(val elementId: Int, val groupId: Int,
    val nearestLeftId: Int? = null, val nearestRightId: Int? = null,
    val nearestAboveId: Int? = null, val nearestBelowId: Int? = null,
    val nearbyIds: List<Int> = emptyList(),
    val associationCandidates: List<SpatialAssociationCandidate> = emptyList())

@Serializable
data class SpatialGraphDiagnostics(val inputElementCount: Int, val spatialElementCount: Int,
    val invalidBoundsCount: Int, val medianElementHeight: Double,
    val rowTolerancePx: Double, val columnTolerancePx: Double,
    val groupingGapThresholdPx: Double, val nearDistanceThreshold: Double,
    val groupCount: Int, val relationCount: Int, val contextCount: Int,
    val splitComponentCount: Int, val spatialGraphMs: Long = 0)

/** One copy of the flat graph in JSON; all geometric evidence references its existing IDs.
 * Local memory only. This is not an outbound privacy projection or authorization to act.
 */
@Serializable
data class SpatialUiGraph(val schemaVersion: Int, val visualGraph: VisualUiGraph,
    val groups: List<SpatialGroup>, val relations: List<SpatialRelation>,
    val contexts: List<SpatialElementContext>, val diagnostics: SpatialGraphDiagnostics) {
    fun compactJson(): String = JSON.encodeToString(this)
    companion object { private val JSON = Json { encodeDefaults = false } }
}
