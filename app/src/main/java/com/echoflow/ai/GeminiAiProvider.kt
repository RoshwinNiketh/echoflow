package com.echoflow.ai

import com.echoflow.intent.IntentDecision
import com.echoflow.replay.UiResolution

/** Non-networking placeholder. A future LocalModelProvider implements the same interface. */
class GeminiAiProvider : AiProvider {
    override suspend fun synthesizeFlow(request: SynthesizeFlowRequest): FlowSynthesisResult =
        FlowSynthesisResult.Unavailable("Gemini adapter is not configured or implemented")

    override suspend fun matchIntent(request: MatchIntentRequest): IntentDecision =
        IntentDecision.Unknown("Gemini adapter is not configured or implemented")

    override suspend fun resolveUiFallback(request: ResolveUiFallbackRequest): UiResolution =
        UiResolution.Unresolved("Gemini adapter is not configured or implemented")
}
