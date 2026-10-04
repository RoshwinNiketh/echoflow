package com.echoflow.v2.execution

import com.echoflow.accessibility.ClickTransportResolver
import com.echoflow.accessibility.UiNodeDescriptor

internal enum class OverlapReason { OVERLAP_SAME_ACTION_COALESCED, OVERLAP_DISTINCT_ACTION, OVERLAP_UNRESOLVED_IDENTITY, OVERLAP_CLEAR }

/** Counts and fixed reasons only. Canonical paths/labels/bounds never enter diagnostics. */
internal data class ActionOverlap(val overlappingNodeCount: Int, val canonicalOverlappingActionCount: Int,
    val sameOwnerOverlapCount: Int, val distinctOwnerOverlapCount: Int,
    val ancestorDescendantCoalescedCount: Int, val duplicateDescriptorPathCoalescedCount: Int,
    val finalDistinctActionableOverlapCount: Int, val reason: OverlapReason,
    val distinctAncestorActionCount: Int = 0, val distinctDescendantActionCount: Int = 0,
    val distinctOtherActionCount: Int = 0) {
    val blocked: Boolean get() = reason == OverlapReason.OVERLAP_DISTINCT_ACTION || reason == OverlapReason.OVERLAP_UNRESOLVED_IDENTITY
}

/** Optional V2 diagnostic/fixture evidence, not visual CLICK authority. Clickable nodes own themselves. */
internal object V2ActionOverlap {
    fun identity(node: UiNodeDescriptor) = node.copy(nodeId = "", parentNodeId = null, siblingTexts = emptyList(),
        supportedActions = node.supportedActions?.distinct()?.sorted())

    fun evaluate(target: UiNodeDescriptor, point: LocalClickPoint, nodes: List<UiNodeDescriptor>): ActionOverlap {
        fun hits(n: UiNodeDescriptor) = n.bounds.left <= point.x && point.x < n.bounds.right &&
            n.bounds.top <= point.y && point.y < n.bounds.bottom
        val canonical = nodes.map(::identity).distinct()
        val actions = canonical.filter(ClickTransportResolver::supported)
        val targetKey = identity(target)
        val rawHits = nodes.filter(::hits).toMutableList()
        // Remove exactly the grounded descriptor representation, not every node at that location.
        val ownIndex = rawHits.indexOfFirst { identity(it) == targetKey }
        if (ownIndex >= 0) rawHits.removeAt(ownIndex)
        val pathCounts = canonical.groupingBy { it.packageName to it.childIndexPath }.eachCount()
        val actionsByPath = actions.groupBy { it.packageName to it.childIndexPath }
        fun consistentPath(n: UiNodeDescriptor) = pathCounts[n.packageName to n.childIndexPath] == 1
        var unresolved = ownIndex < 0 || !consistentPath(target)
        val owners = mutableListOf<UiNodeDescriptor>()
        var same = 0; var distinct = 0; var ancestry = 0
        for (node in rawHits) {
            val key = identity(node)
            val owner = if (ClickTransportResolver.supported(node)) {
                val path = actionsByPath[node.packageName to node.childIndexPath].orEmpty()
                if (path.size != 1 || !consistentPath(node)) { unresolved = true; null } else path.single()
            } else {
                // Non-actionable descendant evidence may share the nearest current clickable owner.
                val ancestors = actions.filter { ClickTransportResolver.ancestorOf(it, node) && hits(it) }
                val depth = ancestors.maxOfOrNull { it.childIndexPath.size }
                val nearest = ancestors.filter { it.childIndexPath.size == depth }
                if (nearest.size > 1 || nearest.singleOrNull()?.let { !consistentPath(it) } == true) {
                    unresolved = true; null
                } else nearest.singleOrNull()
            }
            if (owner != null) {
                owners += owner
                if (owner == targetKey) {
                    same++
                    if (key != targetKey && ClickTransportResolver.ancestorOf(target, node)) ancestry++
                } else distinct++
            }
        }
        val foreignOwners = owners.distinct().filter { it != targetKey }
        val foreign = foreignOwners.size
        val duplicates = rawHits.groupingBy(::identity).eachCount()
            .entries.sumOf { (key, count) -> if (key == targetKey) count else (count - 1).coerceAtLeast(0) }
        val reason = when {
            unresolved -> OverlapReason.OVERLAP_UNRESOLVED_IDENTITY
            foreign > 0 -> OverlapReason.OVERLAP_DISTINCT_ACTION
            same > 0 -> OverlapReason.OVERLAP_SAME_ACTION_COALESCED
            else -> OverlapReason.OVERLAP_CLEAR
        }
        val ancestors = foreignOwners.count { ClickTransportResolver.ancestorOf(it, target) }
        val descendants = foreignOwners.count { ClickTransportResolver.ancestorOf(target, it) }
        return ActionOverlap(rawHits.size, owners.distinct().size, same, distinct, ancestry, duplicates, foreign, reason,
            ancestors, descendants, foreign - ancestors - descendants)
    }
}
