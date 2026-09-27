package com.echoflow.recording

import com.echoflow.accessibility.*

sealed class TouchPointResult {
    data class Unique(val candidate: TouchNodeIdentity) : TouchPointResult()
    data object Ambiguous : TouchPointResult()
    data object Unresolved : TouchPointResult()
}

/** Coordinates exist only as synchronous arguments. Never returns a point or an original UI node. */
object TouchPointResolver {
    fun resolve(x: Float, y: Float, target: String, nodes: List<UiNodeDescriptor>): TouchPointResult {
        if (!x.isFinite() || !y.isFinite() || nodes.size > 5_000) return TouchPointResult.Unresolved
        fun contains(node: UiNodeDescriptor): Boolean = node.bounds.let {
            it.left < it.right && it.top < it.bottom && x >= it.left && x < it.right && y >= it.top && y < it.bottom
        }
        val containing = nodes.filter { it.packageName == target && it.visibleToUser && it.enabled && contains(it) }
        // Do not fall back to an ancestor/container behind a password field.
        if (containing.any { SnapshotPrivacy.isSensitive(it.password, it.inputType) }) return TouchPointResult.Unresolved
        val strong = containing.filter { it.editable || it.clickable }
        val candidates = strong.ifEmpty { containing.filter { it.scrollable || !it.supportedActions.isNullOrEmpty() } }
        if (candidates.isEmpty()) return TouchPointResult.Unresolved
        // Descendant + geometrical containment must agree. Unrelated overlapping siblings never win on area alone.
        fun moreSpecific(child: UiNodeDescriptor, parent: UiNodeDescriptor): Boolean {
            val path = child.childIndexPath
            val ancestor = parent.childIndexPath
            val c = child.bounds; val p = parent.bounds
            return path.size > ancestor.size && path.take(ancestor.size) == ancestor &&
                c.left >= p.left && c.top >= p.top && c.right <= p.right && c.bottom <= p.bottom
        }
        val deepest = candidates.maxBy { it.childIndexPath.size }
        if (candidates.any { it !== deepest && !moreSpecific(deepest, it) }) return TouchPointResult.Ambiguous
        return TouchPointResult.Unique(TouchNodeIdentity(target, deepest.viewIdResourceName, deepest.className,
            deepest.bounds, deepest.clickable, deepest.editable, frozen(deepest.childIndexPath)))
    }
}
