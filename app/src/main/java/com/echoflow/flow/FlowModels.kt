package com.echoflow.flow

import com.echoflow.accessibility.ScreenSignature
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class ActionType { CLICK, LONG_CLICK, SET_TEXT, SCROLL_FORWARD, SCROLL_BACKWARD, SCROLL_UNKNOWN, BACK, WAIT }

@Serializable
enum class StepRole { NAVIGATION, INPUT, SELECTION, CONFIRMATION, VERIFICATION }

@Serializable
enum class StepBinding { FIXED, SLOT_BOUND, SYNTHESIZED }

@Serializable
enum class SelectorRung { RESOURCE_ID, CONTENT_DESCRIPTION, TEXT, ANCHORED, ORDINAL, STRUCTURAL_PATH, AI_FALLBACK }

@Serializable
sealed class SelectorValue {
    @Serializable @SerialName("LITERAL")
    data class Literal(val value: String) : SelectorValue()
    @Serializable @SerialName("SLOT")
    data class SlotReference(val slotId: String) : SelectorValue()
}

/** Conjunctive node criteria; no live Android nodes or snapshot IDs. */
@Serializable
data class NodeCriteria(
    val resourceId: SelectorValue? = null,
    val text: SelectorValue? = null,
    val contentDescription: SelectorValue? = null,
    val className: String? = null,
    val semanticRole: String? = null,
)

@Serializable
enum class AnchorRelation { SAME_ROW, NEAR }

@Serializable
data class SelectorAnchor(val criteria: NodeCriteria, val relation: AnchorRelation)

@Serializable
data class Selector(
    val rung: SelectorRung,
    val packageName: String,
    val target: NodeCriteria,
    val container: NodeCriteria? = null,
    val anchor: SelectorAnchor? = null,
    val ordinal: Int? = null,
    val fallbackHint: String? = null,
    // Low-confidence observation only; never a durable identity.
    val childIndexPath: List<Int>? = null,
)

@Serializable
enum class SlotType { TEXT, NUMBER, DATE, CHOICE }

@Serializable
enum class SlotSynthesis { NONE, STEPPER, SELECTOR_ROW }

@Serializable
data class Slot(
    val id: String,
    val description: String,
    val type: SlotType,
    val required: Boolean = true,
    val sensitive: Boolean = false,
    val demonstratedValue: String? = null,
    val boundStepIds: List<String> = emptyList(),
    val synthesis: SlotSynthesis = SlotSynthesis.NONE,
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
    val binding: StepBinding,
    val selectors: List<Selector>,
    val input: StepInput? = null,
    val expectedBefore: ScreenSignature? = null,
    val expectedAfter: ScreenSignature? = null,
    val requiresUserConfirmation: Boolean = false,
    val timeoutMs: Long = 5_000,
)

@Serializable
data class Flow(
    val schemaVersion: Int = 2,
    val id: String,
    val name: String,
    val description: String,
    val targetPackage: String,
    val intentExamples: List<String>,
    val slots: List<Slot>,
    val steps: List<Step>,
) {
    init { require(schemaVersion == 2) { "Unsupported Flow schema version: $schemaVersion" } }
}
