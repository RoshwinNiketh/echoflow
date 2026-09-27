package com.echoflow.recording

import com.echoflow.accessibility.*

/** Local structural identity only, not a durable selector. Bounds are never rendered by the UI. */
data class TouchNodeIdentity(
    val packageName: String, val resourceId: String?, val className: String?,
    val bounds: NodeBounds, val clickable: Boolean, val editable: Boolean, val path: List<Int>,
)

internal data class TouchNodeState(
    val identity: TouchNodeIdentity, val focused: Boolean?, val selected: Boolean?,
    val enabled: Boolean, val visible: Boolean, val scrollable: Boolean,
)

/** No original snapshot/node, labels, input values or platform objects are retained. */
internal data class TouchStructure(
    val id: String, val signature: ScreenSignature, val nodes: List<TouchNodeState>,
) {
    companion object {
        fun from(snapshot: AccessibilitySnapshot?, session: String, target: String, current: Boolean): TouchStructure? {
            if (!current || snapshot == null || snapshot.incomplete || snapshot.sessionId != session ||
                snapshot.targetPackage != target || snapshot.foregroundPackage != target ||
                snapshot.nodes.size > 5_000 || snapshot.nodes.any { it.packageName != target }) return null
            val nodes = snapshot.nodes.filterNot { SnapshotPrivacy.isSensitive(it.password, it.inputType) }.map {
                TouchNodeState(TouchNodeIdentity(target, it.viewIdResourceName, it.className, it.bounds,
                    it.clickable, it.editable, frozen(it.childIndexPath)), it.focused, it.selected,
                    it.enabled, it.visibleToUser, it.scrollable)
            }
            return TouchStructure(snapshot.snapshotId, snapshot.screenSignature.copy(
                anchorViewIds = frozen(snapshot.screenSignature.anchorViewIds), anchorLabels = emptyList()), frozen(nodes))
        }
    }
}

data class TouchDiff(
    val screenSignatureChanged: Boolean,
    val becameFocused: Int, val editableBecameFocused: Int, val becameSelected: Int,
    val newEditable: Int, val disappearedEditable: Int,
    val actionableSetChanged: Boolean, val resourceIdSetChanged: Boolean, val structuralTreeChanged: Boolean,
    val ambiguous: Boolean,
    val uniqueFocused: TouchNodeIdentity?, val uniqueEditableFocused: TouchNodeIdentity?,
    val uniqueSelected: TouchNodeIdentity?,
)

/** Bounded O(n) comparisons. Structural changes are observations, never inferred actions. */
internal object TouchStructuralDiff {
    fun compare(before: TouchStructure, after: TouchStructure): TouchDiff {
        val old = before.nodes.groupBy { it.identity }
        val next = after.nodes.groupBy { it.identity }
        val duplicates = old.values.any { it.size > 1 } || next.values.any { it.size > 1 }
        fun transitions(value: (TouchNodeState) -> Boolean?): List<TouchNodeIdentity> = after.nodes.filter {
            val prior = old[it.identity]
            it.visible && value(it) == true && (prior == null || (prior.size == 1 && value(prior.single()) == false))
        }.map { it.identity }
        val focused = transitions { it.focused }
        val editable = focused.filter { it.editable }
        val selected = transitions { it.selected }
        fun actionable(nodes: List<TouchNodeState>) = nodes.filter {
            it.visible && it.enabled && (it.identity.clickable || it.identity.editable || it.scrollable)
        }.map { it.identity }.toSet()
        fun resources(nodes: List<TouchNodeState>) = nodes.mapNotNull { it.identity.resourceId }.toSet()
        fun unique(nodes: List<TouchNodeIdentity>) = nodes.singleOrNull()?.takeUnless { duplicates }
        return TouchDiff(before.signature != after.signature, focused.size, editable.size, selected.size,
            next.keys.count { it.editable && it !in old }, old.keys.count { it.editable && it !in next },
            actionable(before.nodes) != actionable(after.nodes), resources(before.nodes) != resources(after.nodes),
            before.nodes.map { it.identity } != after.nodes.map { it.identity },
            duplicates || focused.size > 1 || selected.size > 1,
            unique(focused), unique(editable), unique(selected))
    }
}
