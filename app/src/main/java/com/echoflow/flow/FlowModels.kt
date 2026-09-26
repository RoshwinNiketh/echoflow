package com.echoflow.flow

import com.echoflow.accessibility.ScreenSignature
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class ActionType { CLICK, LONG_CLICK, SET_TEXT, SCROLL_FORWARD, SCROLL_BACKWARD, BACK, WAIT }

@Serializable
enum class StepRole { NAVIGATION, INPUT, CONFIRMATION, VERIFICATION }

@Serializable
enum class SelectorRung { RESOURCE_ID, CONTENT_DESCRIPTION, TEXT, STRUCTURAL_PATH, AI_FALLBACK }

@Serializable
data class Selector(
    val rung: SelectorRung,
    val packageName: String,
    val resourceId: String? = null,
    val contentDescription: String? = null,
    val text: String? = null,
    val className: String? = null,
    val childIndexPath: List<Int>? = null,
)

@Serializable
enum class SlotType { TEXT, NUMBER, DATE, CHOICE }

@Serializable
data class Slot(
    val id: String,
    val description: String,
    val type: SlotType,
    val required: Boolean = true,
    val sensitive: Boolean = false,
    val choices: List<String> = emptyList(),
)

@Serializable
sealed class StepInput {
    @Serializable @SerialName("LITERAL")
    data class Literal(val value: String) : StepInput()
    @Serializable @SerialName("SLOT")
    data class SlotReference(val slotId: String) : StepInput()
}

@Serializable
data class Step(
    val id: String,
    val action: ActionType,
    val role: StepRole,
    val selectors: List<Selector>,
    val input: StepInput? = null,
    val expectedBefore: ScreenSignature? = null,
    val expectedAfter: ScreenSignature? = null,
    val requiresConfirmation: Boolean = true,
    val timeoutMs: Long = 5_000,
)

@Serializable
data class Flow(
    val schemaVersion: Int = 1,
    val id: String,
    val name: String,
    val description: String,
    val targetPackage: String,
    val intentExamples: List<String>,
    val slots: List<Slot>,
    val steps: List<Step>,
)
