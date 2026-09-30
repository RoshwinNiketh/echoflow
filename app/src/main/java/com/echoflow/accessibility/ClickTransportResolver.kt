package com.echoflow.accessibility

/** Uses only the fresh canonical capture. Never walks platform ancestors or changes selectors. */
internal object ClickTransportResolver {
    fun ancestorOf(parent: UiNodeDescriptor, child: UiNodeDescriptor) =
        parent.packageName == child.packageName && parent.childIndexPath.size < child.childIndexPath.size &&
            child.childIndexPath.take(parent.childIndexPath.size) == parent.childIndexPath

    fun supported(node: UiNodeDescriptor) = node.enabled && node.visibleToUser && node.clickable &&
        !SnapshotPrivacy.isSensitive(node.password,node.inputType) && node.accessibilityDataSensitive != true &&
        16 in node.supportedActions.orEmpty()

    fun target(selected: UiNodeDescriptor, snapshot: AccessibilitySnapshot): UiNodeDescriptor? {
        if (snapshot.incomplete || selected.packageName != snapshot.targetPackage ||
            !selected.enabled || !selected.visibleToUser || SnapshotPrivacy.isSensitive(selected.password,selected.inputType) ||
            selected.accessibilityDataSensitive == true || snapshot.nodes.count { it == selected } != 1) return null
        if (16 in selected.supportedActions.orEmpty()) return selected
        return snapshot.nodes.filter { parent -> supported(parent) && ancestorOf(parent,selected) &&
            parent.bounds.left <= selected.bounds.left && parent.bounds.top <= selected.bounds.top &&
            parent.bounds.right >= selected.bounds.right && parent.bounds.bottom >= selected.bounds.bottom
        }.singleOrNull()
    }
}

/** One latest bounded capability report, without labels, identifiers, paths or geometry. */
data class TeachingNodeCapability(val actionClick: Boolean, val clickable: Boolean,
    val enabled: Boolean, val visible: Boolean, val accessibilityDataSensitive: Boolean?)
data class TeachingCandidateDiagnostic(val candidateCount: Int = 0, val actionableAncestorCount: Int = 0,
    val candidates: List<TeachingNodeCapability> = emptyList(),
    val ancestors: List<TeachingNodeCapability> = emptyList()) {
    companion object {
        fun from(hits: List<UiNodeDescriptor>, nodes: List<UiNodeDescriptor>): TeachingCandidateDiagnostic {
            val ancestors = nodes.filter { parent -> (parent.clickable || 16 in parent.supportedActions.orEmpty()) &&
                hits.any { ClickTransportResolver.ancestorOf(parent,it) } }
            fun capability(n: UiNodeDescriptor) = TeachingNodeCapability(16 in n.supportedActions.orEmpty(),
                n.clickable,n.enabled,n.visibleToUser,n.accessibilityDataSensitive)
            return TeachingCandidateDiagnostic(hits.size,ancestors.size,
                frozen(hits.take(16).map(::capability)),frozen(ancestors.take(16).map(::capability)))
        }
    }
}
