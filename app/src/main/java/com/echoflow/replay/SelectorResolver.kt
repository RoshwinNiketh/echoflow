package com.echoflow.replay

import com.echoflow.accessibility.*
import com.echoflow.flow.*

sealed class Selection {
    data class Unique(val node: UiNodeDescriptor, val rung: SelectorRung) : Selection()
    data object Ambiguous : Selection()
    data object Unresolved : Selection()
}

object SelectorResolver {
    fun value(v: SelectorValue?, slots: Map<String, String>): String? = when (v) {
        is SelectorValue.Literal -> v.value
        is SelectorValue.SlotReference -> slots[v.slotId]
        null -> null
    }
    fun matches(n: UiNodeDescriptor, c: NodeCriteria, slots: Map<String, String>): Boolean {
        fun field(v: SelectorValue?, actual: String?) = v == null || value(v, slots)?.let { it == actual } == true
        val role = when (c.semanticRole) {
            null -> true
            "editable" -> n.editable
            "scrollable" -> n.scrollable
            "button", "actionable" -> n.clickable
            // No guess that every clickable item is a result/entity.
            else -> false
        }
        return n.visibleToUser && n.enabled && !n.password && field(c.resourceId, n.viewIdResourceName) &&
            field(c.text, n.text) && field(c.contentDescription, n.contentDescription) &&
            (c.className == null || c.className == n.className) && role
    }
    fun resolve(selectors: List<Selector>, snapshot: AccessibilitySnapshot, slots: Map<String, String>): Selection {
        if (snapshot.incomplete) return Selection.Unresolved
        for (s in selectors.sortedBy { it.rung.ordinal }) {
            if (s.packageName != snapshot.targetPackage || s.rung in setOf(SelectorRung.STRUCTURAL_PATH, SelectorRung.AI_FALLBACK)) continue
            val nodes = snapshot.nodes.filter { it.packageName == s.packageName }
            fun within(n: UiNodeDescriptor, container: UiNodeDescriptor) =
                n.childIndexPath.take(container.childIndexPath.size) == container.childIndexPath && n.nodeId != container.nodeId
            var container: UiNodeDescriptor? = null
            if (s.container != null) {
                val found = nodes.filter { matches(it, s.container, slots) }
                if (found.size > 1) return Selection.Ambiguous
                container = found.singleOrNull() ?: continue
            }
            val scopedContainer = container
            val scoped = if (scopedContainer == null) nodes else nodes.filter { within(it, scopedContainer) }
            var found = scoped.filter { matches(it, s.target, slots) }
            s.anchor?.let { a ->
                val anchors = scoped.filter { matches(it, a.criteria, slots) }
                if (anchors.size > 1) return Selection.Ambiguous
                val anchor = anchors.singleOrNull() ?: return@let
                // A shared immediate semantic container is evidence; geometric proximity alone is not.
                found = found.filter { it.parentNodeId != null && it.parentNodeId == anchor.parentNodeId }
                if (anchors.isEmpty()) found = emptyList()
            }
            if (s.anchor != null && scoped.none { matches(it, s.anchor.criteria, slots) }) found = emptyList()
            if (s.ordinal != null) {
                if (container == null) continue
                // Canonical traversal order. Caller must supply explicit, discriminating collection criteria.
                found = found.drop(s.ordinal).take(1)
            }
            when (found.size) {
                1 -> return Selection.Unique(found.single(), s.rung)
                0 -> Unit
                else -> return Selection.Ambiguous
            }
        }
        return Selection.Unresolved
    }
}

/** Structural patterns contain reviewed resource IDs only, never snapshot IDs or labels. */
object StateVerifier {
    fun matches(pattern: ScreenSignature?, snapshot: AccessibilitySnapshot): Boolean = pattern != null &&
        !snapshot.incomplete && pattern.packageName == snapshot.targetPackage && pattern.anchorViewIds.isNotEmpty() &&
        (pattern.windowClassName == null || pattern.windowClassName == snapshot.windowClassName) &&
        pattern.anchorViewIds.all { id -> snapshot.nodes.any { it.visibleToUser && it.viewIdResourceName == id } }

    fun changed(before: AccessibilitySnapshot, after: AccessibilitySnapshot): Boolean =
        before.snapshotId != after.snapshotId && before.sessionId == after.sessionId && !after.incomplete &&
            before.nodes.map(::state) != after.nodes.map(::state)
    private fun state(n: UiNodeDescriptor) = listOf(n.viewIdResourceName, n.className, n.text,
        n.contentDescription, n.visibleToUser, n.selected, n.checked, n.focused, n.bounds)
}
