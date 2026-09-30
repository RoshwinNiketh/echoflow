package com.echoflow.recording

import com.echoflow.accessibility.*
import com.echoflow.flow.ActionType
import com.echoflow.replay.StateVerifier
import com.echoflow.safety.SafetyDecision
import com.echoflow.safety.SafetyGate

enum class TeachingEffectResult { VERIFIED, NOT_YET, FAILED_OR_UNATTRIBUTED }
enum class TeachingVerification { TARGET_STATE_CHANGE, EDITABLE_FOCUSED, IME_ACTIVATED, NAVIGATION_TRANSITION, AMBIGUOUS_VERIFIED, NONE }
data class TeachingEffect(val result: TeachingEffectResult, val evidence: TeachingVerification = TeachingVerification.NONE,
    val selected: UiNodeDescriptor? = null)

/** Local evidence only. Labels and global layout churn never independently prove a click. */
object TeachingEffectVerifier {
    fun verify(action: ActionType, candidates: List<UiNodeDescriptor>, before: AccessibilitySnapshot,
        after: AccessibilitySnapshot, imeBefore: Boolean, imeAfter: Boolean): TeachingEffect {
        if (before.incomplete || after.incomplete || after.sessionId != before.sessionId || after.targetPackage != before.targetPackage ||
            before.foregroundPackage != before.targetPackage || after.foregroundPackage != before.targetPackage ||
            before.nodes.any { it.packageName != before.targetPackage } || after.nodes.any { it.packageName != before.targetPackage })
            return TeachingEffect(TeachingEffectResult.FAILED_OR_UNATTRIBUTED)
        if (action !in setOf(ActionType.CLICK, ActionType.LONG_CLICK)) {
            // Existing scroll relay; evidence must change inside the demonstrated viewport.
            val moved = candidates.filter { it.scrollable }.any { container ->
                val old = before.nodes.filter { descendant(it,container) }
                val next = after.nodes.filter { descendant(it,container) }
                old.map { listOf(it.viewIdResourceName,it.className,it.text,it.contentDescription,it.bounds) } !=
                    next.map { listOf(it.viewIdResourceName,it.className,it.text,it.contentDescription,it.bounds) }
            }
            return TeachingEffect(if (moved && StateVerifier.changed(before,after)) TeachingEffectResult.VERIFIED else TeachingEffectResult.NOT_YET)
        }
        val credible = DemonstrationResolution.credible(action,candidates)
        val activated = credible.mapNotNull { candidate ->
            val old = match(candidate,before.nodes) ?: return@mapNotNull null
            val current = match(candidate,after.nodes)
            val focused = after.nodes.filter { it.visibleToUser && it.enabled && it.editable && it.focused && !it.password && related(it,old,after.nodes) }
            val newlyFocused = focused.any { edit -> match(edit,before.nodes)?.focused != true }
            val evidence = when {
                focused.isNotEmpty() && !imeBefore && imeAfter -> TeachingVerification.IME_ACTIVATED
                newlyFocused -> TeachingVerification.EDITABLE_FOCUSED
                current != null && ((old.selected != current.selected && old.selected != null && current.selected != null) ||
                    (old.checked != current.checked && old.checked != null && current.checked != null) ||
                    (!old.focused && current.focused) || (old.enabled && !current.enabled) ||
                    (16 in old.supportedActions.orEmpty() && 16 !in current.supportedActions.orEmpty() && !current.clickable)) -> TeachingVerification.TARGET_STATE_CHANGE
                else -> null
            }
            evidence?.let { candidate to it }
        }
        if (activated.size == 1) return TeachingEffect(TeachingEffectResult.VERIFIED,activated.single().second,activated.single().first)
        if (activated.size > 1) return TeachingEffect(TeachingEffectResult.VERIFIED,TeachingVerification.AMBIGUOUS_VERIFIED)
        val targetGone = credible.isNotEmpty() && credible.all { c -> before.nodes.any { sameTarget(c,it) && it.visibleToUser } } && credible.all { candidate ->
            after.nodes.none { sameTarget(candidate,it) && it.visibleToUser && it.enabled && (it.clickable || 16 in it.supportedActions.orEmpty()) }
        }
        val oldIds = before.nodes.filter { it.visibleToUser }.mapNotNull { it.viewIdResourceName }.toSet()
        val newIds = after.nodes.filter { it.visibleToUser }.mapNotNull { it.viewIdResourceName }.toSet()
        val added = (newIds-oldIds).size; val removed = (oldIds-newIds).size
        val changedWindow = before.windowClassName != null && after.windowClassName != null && before.windowClassName != after.windowClassName
        val structural = added >= 3 && (removed >= 2 || added >= maxOf(3,(oldIds.size+1)/2))
        // A dedicated editor screen need not overlap the entry card that opened it.
        // Focus alone is insufficient: require a new semantic editor and independent navigation evidence.
        val focusedEditors = after.nodes.filter { it.visibleToUser && it.enabled && it.editable && it.focused }
        val newEditors = focusedEditors.filter { edit -> before.nodes.none { sameTarget(edit,it) } }
        val editorNavigation = action == ActionType.CLICK && newEditors.isNotEmpty() &&
            before.nodes.none { it.visibleToUser && it.editable && it.focused && !SnapshotPrivacy.isSensitive(it.password,it.inputType) }
        // Generation, post-dispatch freshness and deadline are enforced by the coordinator.
        // Evaluate buffered evidence at capture time; current-state approval remains mandatory there.
        // Do not let the older generic navigation fallback bypass ambiguous or sensitive editor evidence.
        if (editorNavigation && (focusedEditors.size != 1 ||
            SnapshotPrivacy.isSensitive(newEditors.single().password,newEditors.single().inputType) ||
            SafetyGate.evaluate(after,before.sessionId,before.targetPackage,after.capturedAtEpochMs) != SafetyDecision.ALLOW))
            return TeachingEffect(TeachingEffectResult.NOT_YET)
        if (editorNavigation &&
            credible.isNotEmpty() && credible.all { match(it,before.nodes) != null } &&
            (targetGone || changedWindow || structural))
            return TeachingEffect(TeachingEffectResult.VERIFIED,
                if (credible.size > 1) TeachingVerification.AMBIGUOUS_VERIFIED
                else if (!imeBefore && imeAfter) TeachingVerification.IME_ACTIVATED else TeachingVerification.EDITABLE_FOCUSED,
                credible.singleOrNull())
        if (targetGone && (changedWindow || structural)) return TeachingEffect(TeachingEffectResult.VERIFIED,
            if (credible.size > 1) TeachingVerification.AMBIGUOUS_VERIFIED else TeachingVerification.NAVIGATION_TRANSITION,
            credible.singleOrNull())
        return TeachingEffect(TeachingEffectResult.NOT_YET)
    }
    private fun descendant(n: UiNodeDescriptor, parent: UiNodeDescriptor) = n.childIndexPath.size > parent.childIndexPath.size &&
        n.childIndexPath.take(parent.childIndexPath.size) == parent.childIndexPath
    private fun related(edit: UiNodeDescriptor, target: UiNodeDescriptor, nodes: List<UiNodeDescriptor>): Boolean =
        (match(target,nodes)?.let { it.nodeId == edit.nodeId || descendant(edit,it) } == true) ||
            (edit.bounds.left >= target.bounds.left && edit.bounds.top >= target.bounds.top &&
                edit.bounds.right <= target.bounds.right && edit.bounds.bottom <= target.bounds.bottom &&
                edit.bounds.right > edit.bounds.left && edit.bounds.bottom > edit.bounds.top)
    private fun match(target: UiNodeDescriptor, nodes: List<UiNodeDescriptor>): UiNodeDescriptor? {
        val matches = nodes.filter { sameTarget(target,it) }
        if (matches.size == 1) return matches.single()
        // Repeated IDs need additional unchanged local identity; paths are never persisted selectors.
        return matches.singleOrNull { it.childIndexPath == target.childIndexPath && it.text == target.text &&
            it.contentDescription == target.contentDescription && it.bounds == target.bounds }
    }
    private fun sameTarget(target: UiNodeDescriptor, n: UiNodeDescriptor): Boolean =
        n.packageName == target.packageName && n.className == target.className &&
            if (target.viewIdResourceName != null) n.viewIdResourceName == target.viewIdResourceName
            else n.viewIdResourceName == null && n.childIndexPath == target.childIndexPath && n.bounds == target.bounds &&
                n.text == target.text && n.contentDescription == target.contentDescription
}
