package com.echoflow.v2.perception

import com.echoflow.accessibility.*
import com.echoflow.v2.model.*

/** Post-OCR content diagnostics; its result gates projection, never local screenshot permission. Consumes one canonical
 * snapshot; no second platform walk and no editable values become credential evidence.
 */
internal object CaptureSafetyGate {
    fun evaluate(snapshot: AccessibilitySnapshot?, sessionId: String, target: String, nowEpochMs: Long,
        secureWindowDetected: Boolean = false): CaptureSafetyDiagnostics {
        val nodes = snapshot?.nodes.orEmpty().filter { it.visibleToUser }
        val editors = nodes.filter { it.editable }
        val editorsByParent = editors.groupBy { it.parentNodeId }
        fun password(node: UiNodeDescriptor) = SnapshotPrivacy.isSensitive(
            node.credentialEvidence?.platformPassword ?: node.password, node.inputType)
        // Only non-editable, already sanitized canonical labels may supplement field metadata.
        fun labels(node: UiNodeDescriptor) = if (node.editable) emptyList() else listOfNotNull(node.text, node.contentDescription)
        fun adjacent(label: UiNodeDescriptor, editor: UiNodeDescriptor): Boolean = label.parentNodeId != null &&
            label.parentNodeId == editor.parentNodeId && label.childIndexPath.isNotEmpty() && editor.childIndexPath.isNotEmpty() &&
            kotlin.math.abs(label.childIndexPath.last().toLong() - editor.childIndexPath.last()) <= 2
        var otp = editors.any { it.credentialEvidence?.otpEntry == true }
        var authentication = editors.any { it.credentialEvidence?.authenticationEntry == true }
        var payment = editors.any { it.credentialEvidence?.paymentEntry == true }
        for (node in nodes) for (label in labels(node)) {
            otp = otp || CredentialMetadataClassifier.otpPrompt(label)
            authentication = authentication || CredentialMetadataClassifier.authenticationPrompt(label)
            payment = payment || CredentialMetadataClassifier.paymentPrompt(label)
            val near = editorsByParent[node.parentNodeId].orEmpty().filter { adjacent(node, it) }
            if (near.isNotEmpty()) {
                val evidence = CredentialMetadataClassifier.fieldLabel(label)
                otp = otp || evidence.otpEntry
                authentication = authentication || evidence.authenticationEntry ||
                    (CredentialMetadataClassifier.authenticationTitle(label) && near.any { it.credentialEvidence?.authenticationIdentifier == true })
                payment = payment || evidence.paymentEntry
            }
        }
        val diagnostic = CaptureSafetyDiagnostics(inspectedNodeCount = snapshot?.nodes?.size ?: 0,
            passwordNodeCount = nodes.count(::password), editableNodeCount = editors.size,
            focusedEditableCount = editors.count { it.focused },
            sensitiveNodeCount = nodes.count { it.password || it.accessibilityDataSensitive == true || password(it) },
            dataSensitiveNodeCount = nodes.count { it.accessibilityDataSensitive == true },
            otpBoundaryDetected = otp, authenticationBoundaryDetected = authentication,
            paymentBoundaryDetected = payment, secureWindowDetected = secureWindowDetected,
            metadataComplete = com.echoflow.v2.privacy.V2MetadataCompleteness.complete(snapshot),
            metadataCaptureStatus = if (snapshot?.metrics?.truncated == true) "TRUNCATED" else "NOT_CHECKED",
            metadataIncompleteReasons = snapshot?.metrics?.incompleteReasons.orEmpty().map { it.name })
        val reason = when {
            secureWindowDetected -> CaptureRejection.SECURE_WINDOW
            snapshot != null && snapshot.sessionId != sessionId -> CaptureRejection.CAPTURE_SESSION_MISMATCH
            snapshot != null && (snapshot.targetPackage != target || snapshot.foregroundPackage != target || snapshot.nodes.any { it.packageName != target }) ->
                CaptureRejection.CAPTURE_OWNERSHIP_MISMATCH
            snapshot != null && nowEpochMs - snapshot.capturedAtEpochMs !in 0..1_500 -> CaptureRejection.CAPTURE_METADATA_STALE
            diagnostic.passwordNodeCount > 0 -> CaptureRejection.PASSWORD_FIELD_PRESENT
            otp -> CaptureRejection.OTP_FIELD_PRESENT
            payment -> CaptureRejection.PAYMENT_BOUNDARY
            authentication -> CaptureRejection.AUTHENTICATION_BOUNDARY
            else -> null
        }
        return diagnostic.copy(decision = if (reason == null) CaptureSafetyDecision.ALLOW_LOCAL_PERCEPTION else CaptureSafetyDecision.BLOCK,
            reason = reason, safetyMetadataFinalComplete = diagnostic.metadataComplete)
    }
}
