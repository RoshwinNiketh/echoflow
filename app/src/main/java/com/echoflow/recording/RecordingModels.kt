package com.echoflow.recording

import com.echoflow.accessibility.ScreenSignature
import com.echoflow.accessibility.UiNodeDescriptor
import com.echoflow.flow.ActionType
import kotlinx.serialization.Serializable

@Serializable
data class RecordedAction(
    val id: String,
    val timestampEpochMs: Long,
    val action: ActionType,
    val target: UiNodeDescriptor?,
    val screenBefore: ScreenSignature,
    val screenAfter: ScreenSignature? = null,
    val redactedInput: String? = null,
)

@Serializable
data class RecordedTrace(
    val schemaVersion: Int = 2,
    val id: String,
    val targetPackage: String,
    val startedAtEpochMs: Long,
    val endedAtEpochMs: Long?,
    val actions: List<RecordedAction>,
) {
    init { require(schemaVersion == 2) { "Unsupported RecordedTrace schema version: $schemaVersion" } }
}
