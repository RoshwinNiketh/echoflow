package com.echoflow.v2.execution

import com.echoflow.accessibility.*
import com.echoflow.v2.model.VisualRect
import com.echoflow.v2.planner.PlannerUiView
import kotlinx.serialization.json.Json
import java.util.Locale

/** Current canonical descriptors and local point are transient and never diagnostic/model fields. */
internal data class ClickGrounding(val target: UiNodeDescriptor? = null, val point: LocalClickPoint? = null,
    val failure: ClickFailure? = null, val labelCount: Int = 0, val candidateCount: Int = 0,
    val anchorCount: Int = 0, val matchedAnchorCount: Int = 0, val groupId: Int? = null,
    val rawMatchingCount: Int = 0, val remainingCandidateCount: Int = 0,
    val usableAnchorCount: Int = 0, val duplicatesCoalesced: Boolean = false,
    val refusal: GroundingRefusal? = null, val geometry: GeometryGrounding? = null,
    val overlap: ActionOverlap? = null)

internal enum class GroundingRefusal { NO_LABEL, NO_CLICKABLE_OWNER, COMPETING_OWNERS, RESOURCE_BOUND,
    NO_RELIABLE_ANCHOR, CONFLICTING_ANCHORS, OVERLAPPING_ACTION, INVALID_CURRENT_BOUNDS,
    GEOMETRY_NO_MATCH, GEOMETRY_AMBIGUOUS, GEOMETRY_SPACE_MISMATCH, GEOMETRY_INVALID_TARGET, GEOMETRY_UNIQUE_MATCH }

/** Optional diagnostic/fixture grounding. Not a CLICK authorization dependency. Uses canonical ancestry only. */
internal object V2TargetGrounding {
    private val whitespace = Regex("\\s+")
    private fun normalized(value: String) = value.trim().replace(whitespace, " ").lowercase(Locale.ROOT)
    private fun contains(parent: UiNodeDescriptor, child: UiNodeDescriptor) = parent == child || ClickTransportResolver.ancestorOf(parent, child)
    private fun rect(node: UiNodeDescriptor) = node.bounds.let { VisualRect(it.left, it.top, it.right, it.bottom) }
    private fun safe(node: UiNodeDescriptor) = node.enabled && node.visibleToUser && !node.editable &&
        !SnapshotPrivacy.isSensitive(node.password, node.inputType) && node.accessibilityDataSensitive != true
    private fun labels(node: UiNodeDescriptor, anchor: Boolean): List<String> = listOfNotNull(node.text, node.contentDescription)
        .flatMap { value -> if (anchor || !ClickTransportResolver.supported(node)) listOf(value) + value.lines() else listOf(value) }
        .map(::normalized).distinct()

    fun resolve(ticket: ClickTicket, snapshot: AccessibilitySnapshot): ClickGrounding {
        val visual = ticket.graph.elements.singleOrNull { it.id == ticket.elementId }
            ?: return ClickGrounding(failure = ClickFailure.TARGET_MISSING)
        val view = Json.decodeFromString<PlannerUiView>(ticket.request.projectionJson)
        val group = view.groups.singleOrNull { it.elements.any { element -> element.id == ticket.elementId } }
            ?: return ClickGrounding(failure = ClickFailure.TARGET_MISSING)
        val all = view.groups.flatMap { it.elements }
        val selectedText = normalized(visual.text)
        val originalNodes = snapshot.nodes.filter(::safe)
        // Same fresh path and full descriptor/capabilities denote one platform action; IDs are snapshot-local.
        val nodes = originalNodes.distinctBy(V2ActionOverlap::identity)
        fun witnesses(text: String, anchor: Boolean): List<UiNodeDescriptor> {
            val matches = nodes.filter { text in labels(it, anchor) }
            // Parent/descendant copies of the same label are evidence for one subtree, not two rows.
            return matches.filter { parent -> matches.none { child -> child != parent && ClickTransportResolver.ancestorOf(parent, child) &&
                !(ClickTransportResolver.supported(parent) && ClickTransportResolver.supported(child)) } }
        }
        val labelNodes = witnesses(selectedText, false)
        val rawMatching = originalNodes.count { selectedText in labels(it, false) }
        var candidates = 0
        var consideredAnchors = 0
        var usableAnchors = 0
        var matchedAnchors = 0
        var remaining = 0
        fun result(failure: ClickFailure? = null, refusal: GroundingRefusal? = null,
            target: UiNodeDescriptor? = null, point: LocalClickPoint? = null) = ClickGrounding(
            target, point, failure, labelNodes.size, candidates, consideredAnchors, matchedAnchors,
            group.id, rawMatching, remaining, usableAnchors,
            originalNodes.size != nodes.size || rawMatching > labelNodes.size, refusal)
        if (labelNodes.isEmpty()) return result(ClickFailure.TARGET_UNVERIFIED_NO_MATCH, GroundingRefusal.NO_LABEL)
        if (labelNodes.size > 128) return result(ClickFailure.TARGET_UNVERIFIED_AMBIGUOUS, GroundingRefusal.RESOURCE_BOUND)
        val supported = nodes.filter { ClickTransportResolver.supported(it) && it.childIndexPath.isNotEmpty() }
        var competingOwners = false
        val targets = labelNodes.mapNotNull { label ->
            val eligible = supported.filter { contains(it, label) && rect(it).contains(rect(label).centerX, rect(label).centerY) }
            val depth = eligible.maxOfOrNull { it.childIndexPath.size }
            val closest = eligible.filter { it.childIndexPath.size == depth }
            if (closest.size > 1) competingOwners = true
            closest.singleOrNull()
        }.distinct()
        candidates = targets.size
        if (competingOwners) return result(ClickFailure.TARGET_UNVERIFIED_AMBIGUOUS, GroundingRefusal.COMPETING_OWNERS)
        if (targets.isEmpty()) return result(ClickFailure.TARGET_NOT_CLICKABLE, GroundingRefusal.NO_CLICKABLE_OWNER)
        if (targets.size > 64) return result(ClickFailure.TARGET_UNVERIFIED_AMBIGUOUS, GroundingRefusal.RESOURCE_BOUND)
        val counts = all.groupingBy { normalized(it.text) }.eachCount()
        val eligibleAnchors = group.elements.filter { it.id != ticket.elementId && normalized(it.text) != selectedText &&
            normalized(it.text).length >= 4 && it.text.trim().firstOrNull()?.isLetter() == true && counts[normalized(it.text)] == 1 }
        val selected = group.elements.single { it.id == ticket.elementId }
        val contextIds = (selected.associations + selected.near + listOfNotNull(selected.left, selected.right, selected.above, selected.below)).toSet()
        // Use only existing links within this group. No rank/coordinate/first-match selects an action.
        val contextual = eligibleAnchors.filter { it.id in contextIds }
        val anchors = if (contextual.isNotEmpty()) contextual else eligibleAnchors
        consideredAnchors = anchors.size
        val anchorWitnesses = anchors.map { witnesses(normalized(it.text), true) }
        val nodesByPath = nodes.groupBy { it.childIndexPath }
        fun associated(target: UiNodeDescriptor, evidence: List<UiNodeDescriptor>): Boolean {
            if (evidence.isEmpty() || evidence.size > 128) return false
            var prefix = target.childIndexPath
            for (label in evidence) {
                val length = prefix.zip(label.childIndexPath).takeWhile { it.first == it.second }.size
                prefix = prefix.take(length)
            }
            // Search only existing canonical ancestors of the common subtree, never platform nodes.
            return (prefix.size downTo 1).any { depth ->
                val row = nodesByPath[prefix.take(depth)]?.singleOrNull() ?: return@any false
                contains(row, target) &&
                evidence.all { contains(row, it) && rect(row).contains(rect(it).centerX, rect(it).centerY) } &&
                // A geometric group is never semantic ownership: the canonical row must own exactly one candidate.
                targets.count { contains(row, it) } == 1
            }
        }
        // An anchor is usable only when it proves exactly one current row/action, independently of other anchors.
        val evidence = anchorWitnesses.map { witness -> targets.filter { associated(it, witness) } }
        val usable = evidence.filter { it.size == 1 }
        usableAnchors = usable.size
        matchedAnchors = targets.maxOfOrNull { target -> usable.count { it.single() == target } } ?: 0
        val verified = usable.flatten().distinct()
        remaining = verified.size
        val geometry = if (usable.isEmpty()) V2GeometricGrounding.resolve(ticket, visual.bounds, targets) else null
        if (geometry != null && geometry.target == null) return result(
            if (geometry.reason == GroundingRefusal.GEOMETRY_AMBIGUOUS ||
                (geometry.reason == GroundingRefusal.GEOMETRY_SPACE_MISMATCH && targets.size > 1))
                ClickFailure.TARGET_UNVERIFIED_AMBIGUOUS else ClickFailure.TARGET_UNVERIFIED_NO_MATCH,
            geometry.reason).copy(geometry = geometry)
        if (geometry != null) return finishGeometry(ticket, originalNodes, result(), geometry)
        if (verified.size != 1) return result(ClickFailure.TARGET_UNVERIFIED_AMBIGUOUS, GroundingRefusal.CONFLICTING_ANCHORS)
        val target = verified.single()
        val point = V2ClickGuard.point(rect(target), ticket.graph)
            ?: return result(ClickFailure.INVALID_BOUNDS, GroundingRefusal.INVALID_CURRENT_BOUNDS)
        val overlap = V2ActionOverlap.evaluate(target, point, originalNodes)
        if (overlap.blocked) return result(ClickFailure.TARGET_UNVERIFIED_AMBIGUOUS,
            GroundingRefusal.OVERLAPPING_ACTION).copy(overlap = overlap)
        return result(target = target, point = point).copy(overlap = overlap)
    }

    private fun finishGeometry(ticket: ClickTicket, nodes: List<UiNodeDescriptor>, base: ClickGrounding,
        geometry: GeometryGrounding): ClickGrounding {
        val target = geometry.target!!
        val point = V2ClickGuard.point(rect(target), ticket.graph)
            ?: return base.copy(failure = ClickFailure.INVALID_BOUNDS, refusal = GroundingRefusal.GEOMETRY_INVALID_TARGET,
                geometry = geometry)
        val overlap = V2ActionOverlap.evaluate(target, point, nodes)
        return base.copy(target = if (overlap.blocked) null else target, point = if (overlap.blocked) null else point,
            failure = if (overlap.blocked) ClickFailure.TARGET_UNVERIFIED_AMBIGUOUS else null,
            refusal = if (overlap.blocked) GroundingRefusal.OVERLAPPING_ACTION else geometry.reason,
            remainingCandidateCount = geometry.finalCount, geometry = geometry, overlap = overlap)
    }
}
