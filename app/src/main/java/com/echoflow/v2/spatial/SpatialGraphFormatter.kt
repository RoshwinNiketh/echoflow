package com.echoflow.v2.spatial

import com.echoflow.v2.model.SpatialUiGraph

/** Bounded benchmark display only; full local graph remains available independently of this summary. */
object SpatialGraphFormatter {
    const val MAX_DISPLAY_GROUPS = 20
    const val MAX_DISPLAY_CONTEXTS = 40
    fun describe(graph: SpatialUiGraph): String = with(graph.diagnostics) {
        "Spatial graph (physical screen coordinates; geometric hypotheses):" +
            "\ngroups=$groupCount relations=$relationCount contexts=$contextCount spatialGraphMs=${spatialGraphMs}ms" +
            "\nmedianElementHeight=$medianElementHeight rowTolerancePx=$rowTolerancePx columnTolerancePx=$columnTolerancePx" +
            "\ngroupingGapThresholdPx=$groupingGapThresholdPx nearDistanceThreshold=$nearDistanceThreshold" +
            "\ninvalidBoundsCount=$invalidBoundsCount splitComponentCount=$splitComponentCount" +
            "\n\nGroups (first $MAX_DISPLAY_GROUPS):\n" + graph.groups.take(MAX_DISPLAY_GROUPS).joinToString("\n") {
                "Group #${it.id} bounds=${it.bounds} members=${it.memberIds.joinToString(",") { id -> "#$id" }}"
            } + "\nGroups omitted=${(graph.groups.size - MAX_DISPLAY_GROUPS).coerceAtLeast(0)}" +
            "\n\nContexts (first $MAX_DISPLAY_CONTEXTS; candidates do not establish semantic ownership):\n" +
            graph.contexts.take(MAX_DISPLAY_CONTEXTS).joinToString("\n") {
                "#${it.elementId} group=#${it.groupId} left=${it.nearestLeftId} right=${it.nearestRightId}" +
                    " above=${it.nearestAboveId} below=${it.nearestBelowId} near=${it.nearbyIds.joinToString(",")}" +
                    " candidates=${it.associationCandidates.joinToString(",") { candidate -> "#${candidate.id}:${candidate.score}" }}"
            } + "\nContexts omitted=${(graph.contexts.size - MAX_DISPLAY_CONTEXTS).coerceAtLeast(0)}"
    }
}
