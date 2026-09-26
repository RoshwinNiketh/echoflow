package com.echoflow.util

import com.echoflow.ai.FlowSynthesisResult
import com.echoflow.intent.IntentDecision
import com.echoflow.replay.UiResolution
import kotlinx.serialization.json.Json

/** Reject malformed JSON, unknown keys, and unrecognized outcome discriminators. */
object EchoFlowJson {
    val format = Json {
        classDiscriminator = "type"
        encodeDefaults = true
        ignoreUnknownKeys = false
        isLenient = false
        coerceInputValues = false
    }

    fun parseSynthesis(json: String): FlowSynthesisResult = format.decodeFromString(json)
    fun parseIntent(json: String): IntentDecision = format.decodeFromString(json)
    fun parseUiResolution(json: String): UiResolution = format.decodeFromString(json)
}
