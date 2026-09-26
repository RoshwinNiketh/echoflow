package com.echoflow.replay

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
sealed class UiResolution {
    @Serializable @SerialName("USE_NODE")
    data class UseNode(val snapshotId: String, val nodeId: String, val reason: String) : UiResolution()
    @Serializable @SerialName("ASK_USER")
    data class AskUser(val question: String) : UiResolution()
    @Serializable @SerialName("UNRESOLVED")
    data class Unresolved(val reason: String) : UiResolution()
}
