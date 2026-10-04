package com.echoflow.accessibility

import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import com.echoflow.recording.RecordingSource

/** Service-private adapter. Never cached; all wrappers are closed within the synchronous capture. */
internal class AndroidSnapshotNode(private val node: AccessibilityNodeInfo) : SnapshotNode {
    // Keep one extra character so an overlong package can never match a valid 255-char target.
    override val packageName: String? get() = node.packageName?.take(256)?.toString()
    override val windowId: Int get() = node.windowId
    override val childCount: Int get() = node.childCount
    override fun child(index: Int): SnapshotNode? = node.getChild(index)?.let(::AndroidSnapshotNode)

    /** One source, no walk and no text/description getter, even for ordinary input. */
    fun recordingSource(expectedPackage: String, maxMetadataLength: Int): RecordingSource? {
        if (packageName != expectedPackage) return null
        val sensitive = SnapshotPrivacy.isSensitive(node.isPassword, node.inputType) ||
            (Build.VERSION.SDK_INT >= 34 && node.isAccessibilityDataSensitive)
        val bounds = Rect().also(node::getBoundsInScreen)
        return RecordingSource(expectedPackage, node.viewIdResourceName?.take(maxMetadataLength),
            node.className?.take(maxMetadataLength)?.toString(),
            NodeBounds(bounds.left, bounds.top, bounds.right, bounds.bottom),
            node.isClickable, node.isEditable, sensitive)
    }

    override fun read(limits: SnapshotLimits): NodeRead {
        var clipped = false
        var metadataClipped = false
        fun metadata(value: CharSequence?): String? {
            if (value == null) return null
            if (value.length > limits.maxTextLength) metadataClipped = true
            return value.subSequence(0, minOf(value.length, limits.maxTextLength)).toString()
        }
        fun text(value: CharSequence?): String? {
            if (value == null) return null
            if (value.length > limits.maxTextLength) clipped = true
            return value.subSequence(0, minOf(value.length, limits.maxTextLength)).toString()
        }
        val inputType = node.inputType
        val platformPassword = node.isPassword
        val dataSensitive = if (Build.VERSION.SDK_INT >= 34) node.isAccessibilityDataSensitive else null
        val sensitive = SnapshotPrivacy.isSensitive(platformPassword, inputType) ||
            dataSensitive == true
        val bounds = Rect().also(node::getBoundsInScreen)
        val actions = node.actionList
        val resourceId = metadata(node.viewIdResourceName)
        // Retain flags only. Sensitive text/description/hint getters stay unread; identifiers are metadata.
        val credentialEvidence = if (node.isEditable)
            CredentialMetadataClassifier.fieldMetadata(platformPassword,
                if (sensitive) null else node.hintText?.take(160)?.toString(), resourceId)
        else CredentialEvidence(platformPassword)
        return NodeRead(UiNodeDescriptor(
            nodeId = "", packageName = packageName.orEmpty(), className = metadata(node.className),
            viewIdResourceName = resourceId,
            // Do not even read sensitive text/description values from the platform.
            text = if (sensitive) null else text(node.text),
            contentDescription = if (sensitive) null else text(node.contentDescription),
            bounds = NodeBounds(bounds.left, bounds.top, bounds.right, bounds.bottom),
            clickable = node.isClickable, enabled = node.isEnabled, scrollable = node.isScrollable,
            editable = node.isEditable, password = sensitive, visibleToUser = node.isVisibleToUser,
            childIndexPath = emptyList(), inputType = inputType, focusable = node.isFocusable,
            selected = node.isSelected, checked = node.isChecked,
            supportedActions = actions.take(limits.maxActionsPerNode).map { it.id },
            focused = node.isFocused,
            accessibilityDataSensitive = dataSensitive,
            credentialEvidence = credentialEvidence,
        ), clipped, actions.size > limits.maxActionsPerNode, metadataClipped)
    }

    @Suppress("DEPRECATION")
    override fun close() {
        // Pooling was removed in API 33; recycle is then deprecated and has no effect.
        if (Build.VERSION.SDK_INT < 33) node.recycle()
    }
}
