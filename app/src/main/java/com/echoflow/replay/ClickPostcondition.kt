package com.echoflow.replay

import com.echoflow.accessibility.AccessibilitySnapshot
import com.echoflow.flow.*

/** Same-app click evidence only; does not authorize actions or recognize credential boundaries. */
object ClickPostcondition {
    fun verified(step: Step, before: AccessibilitySnapshot, after: AccessibilitySnapshot,
        slots: Map<String, String>, current: Selection): Boolean {
        if (step.action !in setOf(ActionType.CLICK, ActionType.LONG_CLICK) || before.incomplete ||
            before.targetPackage != after.targetPackage || after.capturedAtEpochMs < before.capturedAtEpochMs ||
            !StateVerifier.changed(before, after) || current == Selection.Ambiguous) return false
        val old = (SelectorResolver.resolve(step.selectors, before, slots) as? Selection.Unique)?.node ?: return false
        val node = (current as? Selection.Unique)?.node
        val activated = node != null && ((old.selected == false && node.selected == true) ||
            (old.checked == false && node.checked == true) || (!old.focused && node.focused))
        val differentContext = step.expectedBefore?.anchorViewIds?.toSet() != step.expectedAfter?.anchorViewIds?.toSet() ||
            step.expectedBefore?.windowClassName != step.expectedAfter?.windowClassName
        if (StateVerifier.matches(step.expectedAfter, after) && (differentContext || activated)) return true
        if (activated) return true
        val afterCoverage = StateVerifier.coverage(step.expectedAfter, after)
        val beforeCoverage = StateVerifier.coverage(step.expectedBefore, after)
        val gainedCoverage = afterCoverage - StateVerifier.coverage(step.expectedAfter, before)
        val afterOnly = step.expectedAfter?.anchorViewIds.orEmpty().toSet() - step.expectedBefore?.anchorViewIds.orEmpty().toSet()
        val supportedNewAnchors = afterOnly.count { id -> after.nodes.any { it.visibleToUser && it.viewIdResourceName == id } }
        // At least 80% after-context, 50 percentage points over before, and a fresh 25-point gain.
        if (afterCoverage >= 0.8 && afterCoverage - beforeCoverage >= 0.5 && gainedCoverage >= 0.25 && supportedNewAnchors >= 2) return true
        // A demonstrated navigation target disappeared, with independently supported new structural context.
        return step.role == StepRole.NAVIGATION && current == Selection.Unresolved && afterCoverage >= 0.8 &&
            gainedCoverage >= 0.25 && supportedNewAnchors >= 1
    }
}
