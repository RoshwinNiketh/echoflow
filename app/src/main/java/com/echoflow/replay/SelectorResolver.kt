package com.echoflow.replay

import com.echoflow.accessibility.*
import com.echoflow.flow.*
import java.util.Locale

sealed class Selection {
    data class Unique(val node: UiNodeDescriptor, val rung: SelectorRung) : Selection()
    data object Ambiguous : Selection()
    data object Unresolved : Selection()
}

object SelectorResolver {
    private fun semanticText(expected: String, actual: String?): Boolean {
        fun tokens(s: String) = s.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
            .split(Regex("\\s+")).filter { it.isNotEmpty() }
        val wanted = tokens(expected)
        val visible = actual?.let(::tokens) ?: return false
        if (wanted.isEmpty() || visible.isEmpty()) return false
        if (wanted == visible) return true
        val shorter = if (wanted.size <= visible.size) wanted else visible
        val longer = if (wanted.size <= visible.size) visible else wanted
        // Whole contiguous words, with a meaningful shared phrase; no edit-distance guesses.
        val sharedLength = shorter.joinToString(" ").length
        return sharedLength >= 5 && sharedLength * 2 >= longer.joinToString(" ").length && shorter.any { it.length >= 4 } &&
            longer.windowed(shorter.size).any { it == shorter }
    }
    fun value(v: SelectorValue?, slots: Map<String, String>): String? = when (v) {
        is SelectorValue.Literal -> v.value
        is SelectorValue.SlotReference -> slots[v.slotId]
        null -> null
    }
    fun matches(n: UiNodeDescriptor, c: NodeCriteria, slots: Map<String, String>): Boolean {
        fun field(v: SelectorValue?, actual: String?, semantic: Boolean = false) = v == null || value(v, slots)?.let {
            if (semantic && v is SelectorValue.SlotReference) semanticText(it, actual) else it == actual
        } == true
        val role = when (c.semanticRole) {
            null -> true
            "editable" -> n.editable
            "scrollable" -> n.scrollable
            "button", "actionable" -> n.clickable
            // No guess that every clickable item is a result/entity.
            else -> false
        }
        return n.visibleToUser && n.enabled && !n.password && field(c.resourceId, n.viewIdResourceName) &&
            field(c.text, n.text, true) && field(c.contentDescription, n.contentDescription, true) &&
            (c.className == null || c.className == n.className) && role
    }
    fun resolve(selectors: List<Selector>, snapshot: AccessibilitySnapshot, slots: Map<String, String>): Selection {
        if (snapshot.incomplete) return Selection.Unresolved
        var ambiguous = false
        for (s in selectors.sortedBy { it.rung.ordinal }) {
            if (s.packageName != snapshot.targetPackage || s.rung in setOf(SelectorRung.STRUCTURAL_PATH, SelectorRung.AI_FALLBACK)) continue
            val nodes = snapshot.nodes.filter { it.packageName == s.packageName }
            fun within(n: UiNodeDescriptor, container: UiNodeDescriptor) =
                n.childIndexPath.take(container.childIndexPath.size) == container.childIndexPath && n.nodeId != container.nodeId
            var container: UiNodeDescriptor? = null
            if (s.container != null) {
                val found = nodes.filter { matches(it, s.container, slots) }
                if (found.size > 1) { ambiguous = true; continue }
                container = found.singleOrNull() ?: continue
            }
            val scopedContainer = container
            val scoped = if (scopedContainer == null) nodes else nodes.filter { within(it, scopedContainer) }
            var found = scoped.filter { matches(it, s.target, slots) }
            if (s.anchor != null) {
                val a = s.anchor
                val anchors = scoped.filter { matches(it, a.criteria, slots) }
                if (anchors.size > 1) { ambiguous = true; continue }
                val anchor = anchors.singleOrNull() ?: continue
                // A shared immediate semantic container is evidence; geometric proximity alone is not.
                found = found.filter { it.parentNodeId != null && it.parentNodeId == anchor.parentNodeId }
            }
            if (s.ordinal != null) {
                if (container == null) continue
                // Canonical traversal order. Caller must supply explicit, discriminating collection criteria.
                found = found.drop(s.ordinal).take(1)
            }
            when (found.size) {
                1 -> return Selection.Unique(found.single(), s.rung)
                0 -> Unit
                else -> ambiguous = true
            }
        }
        return if (ambiguous) Selection.Ambiguous else Selection.Unresolved
    }
}

/** Structural patterns contain reviewed resource IDs only, never snapshot IDs or labels. */
object StateVerifier {
    /** Advisory structural overlap only. Never used to recognize a terminal boundary. */
    fun coverage(pattern: ScreenSignature?, snapshot: AccessibilitySnapshot): Double {
        if (pattern == null || snapshot.incomplete || pattern.packageName != snapshot.targetPackage ||
            (pattern.windowClassName != null && pattern.windowClassName != snapshot.windowClassName)) return 0.0
        val anchors = pattern.anchorViewIds.toSet()
        if (anchors.isEmpty()) return 0.0
        val visible = snapshot.nodes.filter { it.visibleToUser }.mapNotNull { it.viewIdResourceName }.toSet()
        return anchors.count { it in visible }.toDouble() / anchors.size
    }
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
