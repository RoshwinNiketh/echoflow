package com.echoflow.v2.privacy

import com.echoflow.accessibility.*
import com.echoflow.ai.PrivacyProjection
import com.echoflow.v2.model.*

/** Strict V2 completeness; V1's bounded context policy is deliberately unchanged. */
object V2MetadataCompleteness {
    fun complete(snapshot: AccessibilitySnapshot?, captureStatus: String? = null): Boolean = captureStatus != "TRUNCATED" && snapshot != null && snapshot.nodes.isNotEmpty() &&
        !snapshot.metrics.truncated && snapshot.metrics.incompleteReasons.isEmpty() && !snapshot.incomplete
}

/** Incomplete metadata is diagnostic, not positive privacy evidence. Completeness is never asserted here. */
object IncompleteMetadataPermission {
    fun eligible(s: CaptureSafetyDiagnostics): Boolean = !s.metadataComplete && s.passwordNodeCount == 0 && s.editableNodeCount == 0 &&
        s.focusedEditableCount == 0 && s.sensitiveNodeCount == 0 && s.dataSensitiveNodeCount == 0 &&
        !s.otpBoundaryDetected && !s.authenticationBoundaryDetected && !s.paymentBoundaryDetected &&
        !s.secureWindowDetected && (s.reason == null || s.reason == CaptureRejection.PRIVACY_STATE_UNAVAILABLE)
    fun contentDecisionAllowed(s: CaptureSafetyDiagnostics): Boolean =
        s.decision == CaptureSafetyDecision.ALLOW_LOCAL_PERCEPTION ||
            (eligible(s) && s.decision == CaptureSafetyDecision.BLOCK && s.reason == CaptureRejection.PRIVACY_STATE_UNAVAILABLE)
}

/** Post-OCR text boundary only. Never decides whether a local screenshot may be taken. */
object CaptureContentPolicy {
    fun failure(safety: CaptureSafetyDiagnostics, graph: VisualUiGraph): PerceptionFailure? {
        if (safety.passwordNodeCount > 0 || safety.otpBoundaryDetected || safety.authenticationBoundaryDetected ||
            safety.paymentBoundaryDetected || safety.sensitiveNodeCount > 0 || safety.dataSensitiveNodeCount > 0)
            return PerceptionFailure.SENSITIVE_STATE
        if (graph.elements.any { element ->
            val t = element.text
            val e = CredentialMetadataClassifier.fieldLabel(t)
            e.otpEntry || e.authenticationEntry || e.paymentEntry || CredentialMetadataClassifier.otpPrompt(t) ||
                CredentialMetadataClassifier.authenticationPrompt(t) || CredentialMetadataClassifier.paymentPrompt(t)
        }) return PerceptionFailure.SENSITIVE_STATE
        // Positive editable evidence still blocks external planning/actions.
        if (!IncompleteMetadataPermission.contentDecisionAllowed(safety) ||
            (safety.reason != null && !IncompleteMetadataPermission.eligible(safety)) || safety.secureWindowDetected ||
            safety.editableNodeCount > 0 || safety.focusedEditableCount > 0) return PerceptionFailure.PROJECTION_PRIVACY_BLOCKED
        if (graph.elements.any { PrivacyProjection.safeText(it.text) == null }) return PerceptionFailure.PROJECTION_PRIVACY_BLOCKED
        return null
    }
}
