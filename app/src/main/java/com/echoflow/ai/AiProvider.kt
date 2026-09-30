package com.echoflow.ai

import com.echoflow.accessibility.ScreenSignature
import com.echoflow.flow.Flow
import com.echoflow.flow.FlowSummary
import com.echoflow.flow.Step
import com.echoflow.intent.IntentDecision
import com.echoflow.replay.UiResolution
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class SynthesizeFlowRequest(val draft: Flow, val userGoal: String)

@Serializable
sealed class FlowSynthesisResult {
    @Serializable @SerialName("DRAFT")
    data class Draft(val flow: Flow) : FlowSynthesisResult()
    @Serializable @SerialName("UNAVAILABLE")
    data class Unavailable(val reason: String) : FlowSynthesisResult()
}

@Serializable
data class MatchIntentRequest(val utterance: String, val availableFlows: List<FlowSummary>)

@Serializable
data class ResolveUiFallbackRequest(
    val step: Step,
    val view: SnapshotAiView,
)

/** Implementations return typed data only. Decisions are proposals, never execution authority. */
interface AiProvider {
    suspend fun synthesizeFlow(request: SynthesizeFlowRequest): FlowSynthesisResult
    suspend fun matchIntent(request: MatchIntentRequest): IntentDecision
    suspend fun resolveUiFallback(request: ResolveUiFallbackRequest): UiResolution
    /** Cross-app grounding of a learned goal against a bounded sanitized candidate set. Proposal only. */
    suspend fun resolveSemanticGoal(request: ResolveSemanticGoalRequest): SemanticGoalResolution =
        SemanticGoalResolution.Unavailable("AI semantic grounding is unavailable")
}
