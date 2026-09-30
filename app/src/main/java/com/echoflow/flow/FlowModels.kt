package com.echoflow.flow

import com.echoflow.accessibility.ScreenSignature
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class ActionType { CLICK, LONG_CLICK, SET_TEXT, IME_ACTION, SCROLL_FORWARD, SCROLL_BACKWARD, SCROLL_UNKNOWN, BACK, WAIT }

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
    val semanticRole: String = "value",
    val boundGoalIds: List<String> = emptyList(),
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
    val optional: Boolean = false,
)

@Serializable
data class Flow(
    val schemaVersion: Int = 3,
    val id: String,
    val name: String,
    val description: String,
    val sourcePackage: String,
    val intentExamples: List<String>,
    val slots: List<Slot>,
    val concreteSteps: List<Step>,
    val canonicalUtterance: String,
    val semanticTaskType: String = "generic",
    val taskTemplate: TaskTemplate,
    val terminalCondition: TerminalCondition,
) {
    init { require(schemaVersion == 3) { "Unsupported Flow schema version: $schemaVersion" } }
    val targetPackage: String get() = sourcePackage
    val steps: List<Step> get() = concreteSteps
}

typealias ConcreteStep = Step

@Serializable enum class GoalKind {
    CONTEXT_ESTABLISHED, QUERY_SUBMITTED, ENTITY_LOCATED, ENTITY_SELECTED, COLLECTION_CONTAINS,
    VALUE_EQUALS, OPTION_SELECTED, DESTINATION_SELECTED, SUMMARY_READY, USER_HANDOFF_READY, TASK_COMPLETE,
    /** App-independent: open the destination a one-tap demonstration reached. Value is the source exemplar label only. */
    DESTINATION_OPENED
}
@Serializable enum class GenericSkill {
    OPEN_OR_FOCUS_SEARCH, ENTER_QUERY, SUBMIT_INPUT, SELECT_MATCHING_ENTITY, SELECT_ORDINAL_ENTITY,
    ACTIVATE_ANCHORED_CONTROL, ADJUST_NUMERIC_VALUE, SELECT_OPTION, SELECT_DESTINATION,
    OPEN_SUMMARY, DISMISS_INTERRUPTION, SCROLL_TO_TARGET, BACK, ASK_USER,
    OPEN_SEMANTIC_DESTINATION
}
@Serializable data class GoalPredicate(val kind: GoalKind, val value: SelectorValue? = null)
/** Same-app realization is permitted only before this learned step in this observed scope. */
@Serializable data class GoalInsertion(val beforeStepId: String, val pattern: ScreenSignature, val scope: NodeCriteria)
@Serializable data class GoalNode(
    val id: String, val predicate: GoalPredicate, val dependencies: List<String> = emptyList(),
    val allowedSkills: Set<GenericSkill>, val optional: Boolean = false,
    val clarification: String = "Which value should I use for this goal?",
    val insertion: GoalInsertion? = null,
)
@Serializable data class TaskTemplate(val goals: List<GoalNode>, val terminalGoalId: String)
@Serializable enum class TerminalKind { COMPLETION, USER_HANDOFF }
@Serializable data class TerminalCondition(val kind: TerminalKind, val pattern: ScreenSignature)
