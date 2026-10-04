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
    val inputType: Int? = null,
    val siblingTexts: List<String> = emptyList(),
    val parentNodeId: String? = null,
    val focusable: Boolean? = null,
    val selected: Boolean? = null,
    val checked: Boolean? = null,
    // Android accessibility action IDs; null means not observed, empty means none.
    val supportedActions: List<Int>? = null,
    val focused: Boolean = false,
    // Canonical capture metadata only; never part of a durable descriptor codec.
    @kotlinx.serialization.Transient val accessibilityDataSensitive: Boolean? = null,
    // Preserve V1's conservative password/redaction flag, while distinguishing actual credentials for local capture.
    @kotlinx.serialization.Transient val credentialEvidence: CredentialEvidence? = null,
)

/** Stable anchors are candidates until tested; no hashing algorithm is implemented. */
@Serializable
data class ScreenSignature(
    val packageName: String,
    val windowClassName: String?,
    val anchorViewIds: List<String>,
    val anchorLabels: List<String>,
)
