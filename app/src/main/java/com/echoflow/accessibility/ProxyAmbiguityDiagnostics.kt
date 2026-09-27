package com.echoflow.accessibility

enum class ProxyStructuralRole { EDITABLE_CONTROL, CLICKABLE_CONTROL, COLLECTION_CONTAINER, GENERIC_CONTAINER, OTHER_ACTIONABLE }

enum class ProxyActionCategory { EDITABLE, CLICKABLE, OTHER_ACTIONABLE, SCROLLABLE }
enum class ProxyStructuralRelation { SAME_NODE, ANCESTOR, DESCENDANT, SIBLING, UNRELATED, UNKNOWN }
data class ProxyCandidateRelation(val otherOrdinal: Int, val relation: ProxyStructuralRelation)

/** Diagnostic projections only: no package, raw geometry, labels or snapshot-local IDs. */
class ProxyAmbiguityCandidate internal constructor(
    val ordinal: Int, val resourceId: String?, val className: String?, val clickable: Boolean,
    val editable: Boolean, val scrollable: Boolean, val focusable: Boolean?, val focused: Boolean?,
    childIndexPath: List<Int>, val actionCategory: ProxyActionCategory, relations: List<ProxyCandidateRelation>,
    val geometryAreaRank: Int, val centerProximityRank: Int, val structuralRole: ProxyStructuralRole, val hasResourceId: Boolean
) {
    val childIndexPath: List<Int> = frozen(childIndexPath)
    val depth: Int = this.childIndexPath.size
    val relations: List<ProxyCandidateRelation> = frozen(relations)
}

class ProxyAmbiguityDiagnostics internal constructor(val candidateCount: Int, candidates: List<ProxyAmbiguityCandidate>) {
    val candidates: List<ProxyAmbiguityCandidate> = frozen(candidates.take(5))
    val truncated: Boolean = candidateCount > this.candidates.size
    fun display(): String = buildString {
        append("Ambiguous structural candidates: $candidateCount truncated=$truncated")
        for (candidate in candidates) {
            append("\n${candidate.ordinal}. resourceId=${candidate.resourceId ?: "NONE"} class=${candidate.className ?: "NONE"}")
            append(" clickable=${candidate.clickable} editable=${candidate.editable} scrollable=${candidate.scrollable}")
            append(" focusable=${candidate.focusable} focused=${candidate.focused ?: "UNKNOWN"}")
            append(" path=${candidate.childIndexPath} depth=${candidate.depth} category=${candidate.actionCategory}")
            append(" role=${candidate.structuralRole} areaRank=${candidate.geometryAreaRank} centerRank=${candidate.centerProximityRank} hasResourceId=${candidate.hasResourceId}")
            append(" relations=" + candidate.relations.joinToString { "${it.otherOrdinal}:${it.relation}" })
        }
    }
}

/** Called only with the resolver's existing bounded, exact-target, non-sensitive competing set. */
internal fun ambiguityDiagnostics(nodes: List<UiNodeDescriptor>, focus: Map<String, Boolean>, x: Float, y: Float): ProxyAmbiguityDiagnostics {
    // Raw geometry stays in these local calculations. Rank the full bounded candidate set, not just the retained five.
    fun area(node: UiNodeDescriptor): java.math.BigInteger = node.bounds.let {
        java.math.BigInteger.valueOf(it.right.toLong() - it.left.toLong())
            .multiply(java.math.BigInteger.valueOf(it.bottom.toLong() - it.top.toLong()))
    }
    fun centerDistance(node: UiNodeDescriptor): Double = node.bounds.let {
        val dx = (it.left.toDouble() + it.right.toDouble()) / 2.0 - x.toDouble()
        val dy = (it.top.toDouble() + it.bottom.toDouble()) / 2.0 - y.toDouble()
        dx * dx + dy * dy
    }
    // Dense ranks: equal values share a rank; the next distinct value gets the next rank.
    val areas = nodes.map(::area).distinct().sorted()
    val centers = nodes.map(::centerDistance).distinct().sorted()
    fun comparePaths(a: List<Int>, b: List<Int>): Int {
        for (i in 0 until minOf(a.size, b.size)) {
            val result = a[i].compareTo(b[i]); if (result != 0) return result
        }
        return a.size.compareTo(b.size)
    }
    val order = compareBy<UiNodeDescriptor> { it.childIndexPath.size }
        .thenComparator { a, b -> comparePaths(a.childIndexPath, b.childIndexPath) }
        .thenBy { it.viewIdResourceName }.thenBy { it.className }
        .thenBy { it.clickable }.thenBy { it.editable }.thenBy { it.scrollable }.thenBy { it.focusable }
        .thenBy { focus[it.nodeId] } // Exact structural ties preserve canonical traversal order.
    val retained = nodes.sortedWith(order).take(5)
    val candidates = retained.mapIndexed { index, node ->
        val category = when {
            node.editable -> ProxyActionCategory.EDITABLE
            node.clickable -> ProxyActionCategory.CLICKABLE
            !node.supportedActions.isNullOrEmpty() -> ProxyActionCategory.OTHER_ACTIONABLE
            else -> ProxyActionCategory.SCROLLABLE
        }
        ProxyAmbiguityCandidate(index + 1, node.viewIdResourceName, node.className, node.clickable,
            node.editable, node.scrollable, node.focusable, focus[node.nodeId], node.childIndexPath, category,
            retained.mapIndexedNotNull { otherIndex, other ->
                if (index == otherIndex) null else ProxyCandidateRelation(otherIndex + 1, structuralRelation(node, other))
            }, areas.binarySearch(area(node)) + 1, centers.binarySearch(centerDistance(node)) + 1,
            structuralRole(node), !node.viewIdResourceName.isNullOrBlank())
    }
    return ProxyAmbiguityDiagnostics(nodes.size, candidates)
}

private fun structuralRelation(a: UiNodeDescriptor, b: UiNodeDescriptor): ProxyStructuralRelation {
    val x = a.childIndexPath; val y = b.childIndexPath
    return when {
        x.any { it < 0 } || y.any { it < 0 } -> ProxyStructuralRelation.UNKNOWN
        x == y -> if (a.nodeId == b.nodeId) ProxyStructuralRelation.SAME_NODE else ProxyStructuralRelation.UNKNOWN
        x.size < y.size && y.take(x.size) == x -> ProxyStructuralRelation.ANCESTOR
        y.size < x.size && x.take(y.size) == y -> ProxyStructuralRelation.DESCENDANT
        x.size == y.size && x.dropLast(1) == y.dropLast(1) -> ProxyStructuralRelation.SIBLING
        else -> ProxyStructuralRelation.UNRELATED
    }
}

/** Exact known platform/AndroidX classes only; no app names, resource-ID words or text heuristics. */
private fun structuralRole(node: UiNodeDescriptor): ProxyStructuralRole {
    val collections = setOf(
        "android.widget.AdapterView", "android.widget.AbsListView", "android.widget.ListView",
        "android.widget.ExpandableListView", "android.widget.GridView", "android.widget.AbsSpinner",
        "android.widget.Spinner", "android.widget.Gallery", "android.widget.AdapterViewAnimator",
        "android.widget.AdapterViewFlipper", "android.widget.StackView",
        "androidx.recyclerview.widget.RecyclerView", "android.support.v7.widget.RecyclerView",
        "androidx.viewpager.widget.ViewPager", "android.support.v4.view.ViewPager", "androidx.viewpager2.widget.ViewPager2"
    )
    val containers = setOf(
        "android.view.ViewGroup", "android.widget.LinearLayout", "android.widget.FrameLayout",
        "android.widget.RelativeLayout", "android.widget.ScrollView", "android.widget.HorizontalScrollView",
        "androidx.constraintlayout.widget.ConstraintLayout", "androidx.coordinatorlayout.widget.CoordinatorLayout",
        "androidx.core.widget.NestedScrollView"
    )
    return when {
        node.editable -> ProxyStructuralRole.EDITABLE_CONTROL
        node.className in collections -> ProxyStructuralRole.COLLECTION_CONTAINER
        node.className in containers && (!node.clickable || node.viewIdResourceName.isNullOrBlank()) -> ProxyStructuralRole.GENERIC_CONTAINER
        node.clickable -> ProxyStructuralRole.CLICKABLE_CONTROL
        else -> ProxyStructuralRole.OTHER_ACTIONABLE
    }
}
