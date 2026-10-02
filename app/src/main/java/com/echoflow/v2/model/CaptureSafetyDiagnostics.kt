package com.echoflow.v2.model

import com.echoflow.safety.SafetyDecision

enum class CaptureSafetyDecision { NOT_CHECKED, ALLOW_LOCAL_PERCEPTION, BLOCK }

/** Bounded structural scalars only; no field values, labels, identifiers, nodes or codec. */
data class CaptureSafetyDiagnostics(
    val decision: CaptureSafetyDecision = CaptureSafetyDecision.NOT_CHECKED,
    val reason: CaptureRejection? = null,
    val inspectedNodeCount: Int = 0, val passwordNodeCount: Int = 0,
    val editableNodeCount: Int = 0, val focusedEditableCount: Int = 0,
    val sensitiveNodeCount: Int = 0, val dataSensitiveNodeCount: Int = 0,
    val otpBoundaryDetected: Boolean = false,
    val authenticationBoundaryDetected: Boolean = false,
    val paymentBoundaryDetected: Boolean = false,
    val secureWindowDetected: Boolean = false,
    val metadataComplete: Boolean = false,
    val legacyActionDecision: SafetyDecision? = null,
) {
    fun describe(): String = "Capture safety:\ncaptureSafetyDecision=$decision captureSafetyReason=${reason ?: "NONE"}" +
        "\ninspectedNodeCount=$inspectedNodeCount metadataComplete=$metadataComplete" +
        "\npasswordNodeCount=$passwordNodeCount editableNodeCount=$editableNodeCount focusedEditableCount=$focusedEditableCount" +
        "\nsensitiveNodeCount=$sensitiveNodeCount dataSensitiveNodeCount=$dataSensitiveNodeCount" +
        "\notpBoundaryDetected=$otpBoundaryDetected authenticationBoundaryDetected=$authenticationBoundaryDetected" +
        " paymentBoundaryDetected=$paymentBoundaryDetected secureWindowDetected=$secureWindowDetected" +
        "\nlegacyActionDecision=${legacyActionDecision ?: "NOT_CHECKED"} (diagnostic only)"
}
