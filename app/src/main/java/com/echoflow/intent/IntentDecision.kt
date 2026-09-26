package com.echoflow.intent

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
sealed class IntentDecision {
    @Serializable @SerialName("MATCH")
    data class Match(val flowId: String, val slotValues: Map<String, String>) : IntentDecision()
    @Serializable @SerialName("CLARIFY")
    data class Clarify(val question: String, val candidateFlowIds: List<String>) : IntentDecision()
    @Serializable @SerialName("UNKNOWN")
    data class Unknown(val reason: String) : IntentDecision()
}
