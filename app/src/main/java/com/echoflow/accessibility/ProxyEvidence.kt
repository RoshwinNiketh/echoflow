package com.echoflow.accessibility

/** Diagnostic identity deliberately excludes bounds, labels, input and snapshot-local node IDs. */
data class ProxyCandidate(val targetPackage: String, val resourceId: String?, val className: String?,
    val clickable: Boolean, val editable: Boolean, val path: List<Int>)
enum class ProxyResolution { UNIQUE, AMBIGUOUS, UNRESOLVED, SENSITIVE }
data class ProxyPointResult(val outcome: ProxyResolution, val candidate: ProxyCandidate? = null,
    val ambiguity: ProxyAmbiguityDiagnostics? = null)

internal fun UiNodeDescriptor.proxyIdentity() = ProxyCandidate(packageName, viewIdResourceName, className,
    clickable, editable, frozen(childIndexPath))

/** Single-pass eligibility, deterministic ancestry selection; point arguments are never retained. */
internal object ProxyPointResolver {
    fun resolve(x: Float, y: Float, target: String, nodes: List<UiNodeDescriptor>,
        inputFocus: Map<String, Boolean> = emptyMap()): ProxyPointResult {
        if (!x.isFinite() || !y.isFinite() || nodes.size > 5_000) return ProxyPointResult(ProxyResolution.UNRESOLVED)
        val containing = nodes.filter { n -> n.packageName == target && n.visibleToUser && n.enabled && n.bounds.let {
            x >= it.left && x < it.right && y >= it.top && y < it.bottom
        } }
        if (containing.any { SnapshotPrivacy.isSensitive(it.password, it.inputType) }) return ProxyPointResult(ProxyResolution.SENSITIVE)
        val candidates = containing.filter { it.clickable || it.editable }.ifEmpty {
            containing.filter { it.scrollable || !it.supportedActions.isNullOrEmpty() }
        }
        val deepest = candidates.maxByOrNull { it.childIndexPath.size } ?: return ProxyPointResult(ProxyResolution.UNRESOLVED)
        val path = deepest.childIndexPath; val bounds = deepest.bounds
        val unique = candidates.count { it.childIndexPath == path } == 1 && candidates.all { other -> other === deepest ||
            (other.childIndexPath.size < path.size && path.take(other.childIndexPath.size) == other.childIndexPath &&
                bounds.left >= other.bounds.left && bounds.top >= other.bounds.top &&
                bounds.right <= other.bounds.right && bounds.bottom <= other.bounds.bottom) }
        return if (unique) ProxyPointResult(ProxyResolution.UNIQUE, deepest.proxyIdentity()) else ProxyPointResult(ProxyResolution.AMBIGUOUS, ambiguity = ambiguityDiagnostics(candidates, inputFocus, x, y))
    }
}

internal data class ProxyScreen(val id: String, val signature: ScreenSignature,
    val nodes: List<ProxyCandidate>, val focused: List<ProxyCandidate>) {
    companion object {
        fun from(snapshot: AccessibilitySnapshot): ProxyScreen {
            val safe = snapshot.nodes.filterNot { SnapshotPrivacy.isSensitive(it.password, it.inputType) }
            return ProxyScreen(snapshot.snapshotId, snapshot.screenSignature.copy(anchorLabels = emptyList(),
                anchorViewIds = frozen(snapshot.screenSignature.anchorViewIds)), frozen(safe.map { it.proxyIdentity() }),
                frozen(safe.filter { it.visibleToUser && snapshot.inputFocus[it.nodeId] == true }.map { it.proxyIdentity() }))
        }
    }
}
data class ProxyComparison(val screenChanged: Boolean, val uniqueFocusedAfter: Boolean,
    val uniqueEditableFocusedAfter: Boolean, val newEditableAfter: Boolean, val treeChanged: Boolean) {
    val observedEffect: Boolean get() = screenChanged || treeChanged || uniqueFocusedAfter || uniqueEditableFocusedAfter || newEditableAfter
}
internal fun compareProxyScreens(before: ProxyScreen, after: ProxyScreen): ProxyComparison {
    val prior = before.nodes.toSet()
    return ProxyComparison(
    before.signature != after.signature,
    after.focused.singleOrNull()?.let { it !in before.focused } == true,
    after.focused.filter { it.editable }.singleOrNull()?.let { it !in before.focused } == true,
    after.nodes.any { it.editable && it !in prior }, before.nodes != after.nodes)
}
