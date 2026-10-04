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
    val metadataCaptureStatus: String = "NOT_CHECKED",
    val metadataIncompleteReasons: List<String> = emptyList(),
    val safetyMetadataRetryCount: Int = 0,
    val safetyMetadataWaitMs: Long = 0,
    val safetyMetadataRetryIntervalMs: Long = 125,
    val safetyMetadataMaxWaitMs: Long = 1_000,
    val safetyMetadataRecovered: Boolean = false,
    val safetyMetadataFinalComplete: Boolean = false,
) {
    fun describe(): String = "Post-capture content safety:\ncaptureSafetyDecision=$decision captureSafetyReason=${reason ?: "NONE"}" +
        "\ninspectedNodeCount=$inspectedNodeCount metadataComplete=$metadataComplete" +
        "\nmetadataCaptureStatus=$metadataCaptureStatus metadataIncompleteReasons=$metadataIncompleteReasons" +
        "\nsafetyMetadataRetryCount=$safetyMetadataRetryCount safetyMetadataWaitMs=$safetyMetadataWaitMs" +
        "\nsafetyMetadataRetryIntervalMs=$safetyMetadataRetryIntervalMs safetyMetadataMaxWaitMs=$safetyMetadataMaxWaitMs" +
        "\nsafetyMetadataRecovered=$safetyMetadataRecovered safetyMetadataFinalComplete=$safetyMetadataFinalComplete" +
        "\npasswordNodeCount=$passwordNodeCount editableNodeCount=$editableNodeCount focusedEditableCount=$focusedEditableCount" +
        "\nsensitiveNodeCount=$sensitiveNodeCount dataSensitiveNodeCount=$dataSensitiveNodeCount" +
        "\notpBoundaryDetected=$otpBoundaryDetected authenticationBoundaryDetected=$authenticationBoundaryDetected" +
        " paymentBoundaryDetected=$paymentBoundaryDetected secureWindowDetected=$secureWindowDetected" +
        "\nlegacyActionDecision=${legacyActionDecision ?: "NOT_CHECKED"} (diagnostic only)"
}
