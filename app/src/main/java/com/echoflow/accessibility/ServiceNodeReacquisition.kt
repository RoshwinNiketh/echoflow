package com.echoflow.accessibility

import android.view.accessibility.AccessibilityNodeInfo

/** Bounded synchronous adapter helper. Caller owns and releases every acquired handle in finally. */
internal object ServiceNodeReacquisition {
    fun acquire(owner: TargetWindowOwner, session: AccessibilitySessionState.Active, current: UiNodeDescriptor,
        handles: MutableList<AccessibilityNodeInfo>): AccessibilityNodeInfo? {
        var node = owner.root(session) ?: return null
        handles.add(node)
        for (index in current.childIndexPath) {
            if (handles.size > 25 || index !in 0 until node.childCount) return null
            node = node.getChild(index) ?: return null
            handles.add(node)
            if (node.packageName?.toString() != session.targetPackage) return null
        }
        return node
    }
    fun same(a: UiNodeDescriptor, b: UiNodeDescriptor) = a.packageName == b.packageName &&
        a.className == b.className && a.viewIdResourceName == b.viewIdResourceName && a.bounds == b.bounds &&
        a.text == b.text && a.contentDescription == b.contentDescription && a.editable == b.editable &&
        a.clickable == b.clickable && a.scrollable == b.scrollable && a.selected == b.selected && a.checked == b.checked && a.focused == b.focused
}
