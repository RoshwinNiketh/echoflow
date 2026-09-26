package com.echoflow.accessibility

import kotlinx.serialization.Serializable

@Serializable
data class NodeBounds(val left: Int, val top: Int, val right: Int, val bottom: Int)

/** nodeId is snapshot-local; it must never be treated as a persistent selector. */
@Serializable
data class UiNodeDescriptor(
    val nodeId: String,
    val packageName: String,
    val className: String?,
    val viewIdResourceName: String?,
    val text: String?,
    val contentDescription: String?,
    val bounds: NodeBounds,
    val clickable: Boolean,
    val enabled: Boolean,
    val scrollable: Boolean,
    val editable: Boolean,
    val password: Boolean,
    val visibleToUser: Boolean,
    val childIndexPath: List<Int>,
)

/** Stable anchors are candidates until tested; no hashing algorithm is implemented. */
@Serializable
data class ScreenSignature(
    val packageName: String,
    val windowClassName: String?,
    val anchorViewIds: List<String>,
    val anchorLabels: List<String>,
)
