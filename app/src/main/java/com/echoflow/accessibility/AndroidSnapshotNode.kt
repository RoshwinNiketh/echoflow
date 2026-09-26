package com.echoflow.accessibility

import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo

/** Service-private adapter. Never cached; all wrappers are closed within the synchronous capture. */
internal class AndroidSnapshotNode(private val node: AccessibilityNodeInfo) : SnapshotNode {
    // Keep one extra character so an overlong package can never match a valid 255-char target.
    override val packageName: String? get() = node.packageName?.take(256)?.toString()
    override val windowId: Int get() = node.windowId
    override val childCount: Int get() = node.childCount
    override fun child(index: Int): SnapshotNode? = node.getChild(index)?.let(::AndroidSnapshotNode)

    override fun read(limits: SnapshotLimits): NodeRead {
        var clipped = false
        fun text(value: CharSequence?): String? {
            if (value == null) return null
            if (value.length > limits.maxTextLength) clipped = true
            return value.subSequence(0, minOf(value.length, limits.maxTextLength)).toString()
        }
        val inputType = node.inputType
        val sensitive = SnapshotPrivacy.isSensitive(node.isPassword, inputType)
        val bounds = Rect().also(node::getBoundsInScreen)
        val actions = node.actionList
        return NodeRead(UiNodeDescriptor(
            nodeId = "", packageName = packageName.orEmpty(), className = text(node.className),
            viewIdResourceName = text(node.viewIdResourceName),
            // Do not even read sensitive text/description values from the platform.
            text = if (sensitive) null else text(node.text),
            contentDescription = if (sensitive) null else text(node.contentDescription),
            bounds = NodeBounds(bounds.left, bounds.top, bounds.right, bounds.bottom),
            clickable = node.isClickable, enabled = node.isEnabled, scrollable = node.isScrollable,
            editable = node.isEditable, password = sensitive, visibleToUser = node.isVisibleToUser,
            childIndexPath = emptyList(), inputType = inputType, focusable = node.isFocusable,
            selected = node.isSelected, checked = node.isChecked,
            supportedActions = actions.take(limits.maxActionsPerNode).map { it.id },
        ), clipped, actions.size > limits.maxActionsPerNode)
    }

    @Suppress("DEPRECATION")
    override fun close() {
        // Pooling was removed in API 33; recycle is then deprecated and has no effect.
        if (Build.VERSION.SDK_INT < 33) node.recycle()
    }
}
