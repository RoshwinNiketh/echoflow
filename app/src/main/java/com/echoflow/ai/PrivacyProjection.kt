package com.echoflow.ai

import com.echoflow.accessibility.AccessibilitySnapshot
import com.echoflow.flow.*
import com.echoflow.intent.IntentDecision
import com.echoflow.safety.*
import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable data class AiCandidate(val id: String, val role: String, val label: String?, val resource: String?,
    val parentCandidateId: String?, val selected: Boolean?, val checked: Boolean?)
@Serializable data class SnapshotAiView(val requestId: String, val packageName: String, val candidates: List<AiCandidate>)

/** One projection for all model-facing UI. No raw snapshot, bounds, path, text inputs or Android handles. */
object PrivacyProjection {
    private val privateText = Regex("(@|\\b\\d{4,}\\b|password|passcode|otp|card number|cvv|verification code|one.time code|authentication|authenticate|sign in|log in|login)", RegexOption.IGNORE_CASE)
    fun safeText(value: String?): String? = value?.takeIf { it.length <= 160 && !privateText.containsMatchIn(it) }
    fun snapshot(snapshot: AccessibilitySnapshot, now: Long): SnapshotAiView {
        require(SafetyGate.evaluate(snapshot, snapshot.sessionId, snapshot.targetPackage, now) == SafetyDecision.ALLOW)
        val nodes = snapshot.prunedNodes.filter { it.visibleToUser && !it.password && !it.editable }.take(32)
        val ids = nodes.mapIndexed { i, n -> n.nodeId to "c$i" }.toMap()
        return SnapshotAiView(UUID.randomUUID().toString(), snapshot.targetPackage, nodes.map { n ->
            AiCandidate(ids.getValue(n.nodeId), if (n.clickable) "actionable" else if (n.scrollable) "scrollable" else "label",
                safeText(n.text ?: n.contentDescription), safeText(n.viewIdResourceName?.substringAfterLast('/')),
                ids[n.parentNodeId], n.selected, n.checked)
        })
    }
    fun intent(utterance: String, flows: List<Flow>): MatchIntentRequest {
        require(safeText(utterance) != null && utterance.length <= 500)
        return MatchIntentRequest(utterance, flows.take(100).map { f -> FlowSummary(f.id,
            safeText(f.name) ?: "Learned flow", safeText(f.canonicalUtterance) ?: "", f.intentExamples.mapNotNull(::safeText),
            f.slots.filterNot { it.sensitive }.map { SlotSummary(it.id, safeText(it.description) ?: "Value", it.type, it.required, false,
                safeText(it.semanticRole) ?: "value", it.synthesis, safeText(it.demonstratedValue)) }, f.sourcePackage) })
    }
    fun validCandidate(id: String, view: SnapshotAiView) = view.candidates.any { it.id == id }
}
