package com.echoflow.replay

import com.echoflow.accessibility.*
import com.echoflow.flow.*
import com.echoflow.safety.*
import com.echoflow.reporting.*
import java.util.UUID

sealed class SkillGrounding {
    data object Satisfied : SkillGrounding()
    data class Action(val skill: GenericSkill, val action: ActionType, val node: UiNodeDescriptor, val input: String? = null) : SkillGrounding()
    data class Ask(val question: String) : SkillGrounding()
}

/** Grounding uses only destination state and typed predicates, never source selectors. */
object SkillLibrary {
    fun ground(goal: GoalNode, snapshot: AccessibilitySnapshot, slots: Map<String, String>): SkillGrounding {
        if (snapshot.incomplete) return SkillGrounding.Ask("Wait for a complete target screen")
        val value = SelectorResolver.value(goal.predicate.value, slots)
        val nodes = snapshot.nodes.filter { it.visibleToUser && it.enabled && !it.password }
        fun permitted(skill: GenericSkill, action: ActionType, node: UiNodeDescriptor, input: String? = null): SkillGrounding =
            if (skill in goal.allowedSkills) SkillGrounding.Action(skill, action, node, input)
            else SkillGrounding.Ask("No allowed skill can safely satisfy this goal")
        if (value == null) return SkillGrounding.Ask(goal.clarification)
        val matching = nodes.filter { it.text == value || it.contentDescription == value }
        return when (goal.predicate.kind) {
            GoalKind.VALUE_EQUALS -> {
                if (GenericSkill.ADJUST_NUMERIC_VALUE in goal.allowedSkills) numeric(goal, nodes, value)
                else {
                    val edit = nodes.filter { it.editable }
                    if (edit.size != 1) SkillGrounding.Ask("Which input field should receive this value?")
                    else if (edit.single().text == value) SkillGrounding.Satisfied
                    else permitted(GenericSkill.ENTER_QUERY, ActionType.SET_TEXT, edit.single(), value)
                }
            }
            GoalKind.OPTION_SELECTED, GoalKind.DESTINATION_SELECTED, GoalKind.ENTITY_SELECTED -> {
                if (matching.size != 1) SkillGrounding.Ask("The requested option is missing or ambiguous. Open its selector or specify the option.")
                else if (matching.single().selected == true || matching.single().checked == true) SkillGrounding.Satisfied
                else if (!matching.single().clickable) SkillGrounding.Ask("The option is visible but has no verified actionable control")
                else permitted(when (goal.predicate.kind) {
                    GoalKind.DESTINATION_SELECTED -> GenericSkill.SELECT_DESTINATION
                    GoalKind.OPTION_SELECTED -> GenericSkill.SELECT_OPTION
                    else -> GenericSkill.SELECT_MATCHING_ENTITY
                }, ActionType.CLICK, matching.single())
            }
            GoalKind.ENTITY_LOCATED, GoalKind.CONTEXT_ESTABLISHED -> if (matching.size == 1) SkillGrounding.Satisfied else SkillGrounding.Ask("Which context or entity should I use?")
            // Presence alone cannot prove a submitted query, collection membership, summary or completed transaction.
            else -> SkillGrounding.Ask("This goal needs verified semantic evidence. ${goal.clarification}")
        }
    }
    private fun numeric(goal: GoalNode, nodes: List<UiNodeDescriptor>, desired: String): SkillGrounding {
        val target = desired.toIntOrNull()?.takeIf { it in 1..20 } ?: return SkillGrounding.Ask("Choose a count from 1 to 20")
        val counters = nodes.filter { !it.editable && it.text?.toIntOrNull() in 0..20 }
        if (counters.size != 1) return SkillGrounding.Ask("Which numeric control should be changed?")
        val counter = counters.single(); val current = counter.text!!.toInt()
        if (current == target) return SkillGrounding.Satisfied
        val labels = if (current < target) setOf("+", "increase", "increment") else setOf("−", "-", "decrease", "decrement")
        val controls = nodes.filter { it.clickable && it.parentNodeId != null && it.parentNodeId == counter.parentNodeId &&
            (it.text ?: it.contentDescription)?.lowercase(java.util.Locale.ROOT) in labels }
        return if (controls.size == 1 && GenericSkill.ADJUST_NUMERIC_VALUE in goal.allowedSkills)
            SkillGrounding.Action(GenericSkill.ADJUST_NUMERIC_VALUE, ActionType.CLICK, controls.single())
        else SkillGrounding.Ask("The increment/decrement control is ambiguous or unavailable")
    }
}

/** Limited goal runtime. At most 20 actions and 30 seconds; unmet prerequisites always ask. */
class SemanticCoordinator(private val port: PlatformActionPort, private val now: () -> Long,
    private val epoch: () -> Long, private val finished: (RunLog) -> Unit) {
    var token: String? = null; private set
    val active get() = token != null
    var message = ""; private set
    private var flow: Flow? = null
    private var session: AccessibilitySessionState.Active? = null
    private var values = emptyMap<String, String>()
    private var start = 0L; private var startEpoch = 0L
    private val completed = mutableSetOf<String>()
    private val logs = mutableListOf<RunStepLog>()
    private var actions = 0
    private var waiting: Pair<GoalNode, AccessibilitySnapshot>? = null
    private var transportAccepted = false
    private var currentGoal: String? = null
    private var skill: GenericSkill? = null
    private var actionEpoch = 0L
    fun start(flow: Flow, session: AccessibilitySessionState.Active, slots: Map<String, String>) {
        check(!active); FlowValidator.requireValid(flow)
        // Same-app undemonstrated parameters may use this mode too. It still never consumes ConcreteStep selectors.
        require(slots.all { (id, value) -> flow.slots.find { it.id == id }?.let { ReplayCoordinator.validSlot(it, value) } == true })
        this.flow = flow; this.session = session; values = slots.toMap(); token = UUID.randomUUID().toString()
        start = now(); startEpoch = epoch(); completed.clear(); logs.clear(); actions = 0; waiting = null; currentGoal = null
        message = "Semantic transfer to ${session.targetPackage}"
    }
    fun tick(snapshot: AccessibilitySnapshot?) {
        if (!active) return
        if (now() - start >= 30_000) { end(TerminalState.STUCK, StopReason.TIMEOUT, "Semantic budget exhausted"); return }
        val s = session!!
        when (SafetyGate.evaluate(snapshot, s.sessionId, s.targetPackage, epoch())) {
            SafetyDecision.BLOCK -> return
            SafetyDecision.HANDOFF -> { end(TerminalState.ASKED_USER, StopReason.CREDENTIAL_BOUNDARY, "Your turn — payment or authentication requires you. Semantic completion is unverified."); return }
            SafetyDecision.ALLOW -> Unit
        }
        snapshot!!
        waiting?.let { (goal, before) ->
            if (!transportAccepted || before.snapshotId == snapshot.snapshotId) return
            val grounded = SkillLibrary.ground(goal, snapshot, values)
            if (grounded is SkillGrounding.Satisfied) { completed.add(goal.id); logAction(goal.id); waiting = null }
            else if (grounded is SkillGrounding.Action && grounded.skill == GenericSkill.ADJUST_NUMERIC_VALUE &&
                numericProgress(before, snapshot, SelectorResolver.value(goal.predicate.value, values))) { logAction(goal.id); waiting = null }
            else if (StateVerifier.changed(before, snapshot)) { end(TerminalState.ASKED_USER, StopReason.USER_CLARIFICATION, "The skill effect was not verified. Please inspect the changed screen.") }
            return
        }
        val goals = flow!!.taskTemplate.goals
        val next = goals.firstOrNull { it.id !in completed && it.dependencies.all(completed::contains) }
        if (next == null) { end(TerminalState.COMPLETED, null, "All semantic predicates verified"); return }
        currentGoal = next.id
        when (val grounded = SkillLibrary.ground(next, snapshot, values)) {
            SkillGrounding.Satisfied -> completed.add(next.id)
            is SkillGrounding.Ask -> end(TerminalState.ASKED_USER, StopReason.USER_CLARIFICATION, grounded.question)
            is SkillGrounding.Action -> {
                if (actions >= 20) { end(TerminalState.STUCK, StopReason.TIMEOUT, "Semantic action budget exhausted"); return }
                actions++; waiting = next to snapshot; transportAccepted = false
                skill = grounded.skill; actionEpoch = epoch()
                val generation = token!!
                port.dispatchChecked(ActionRequest(generation, s.sessionId, s.targetPackage, snapshot.snapshotId,
                    grounded.action, grounded.node, grounded.input)) { result ->
                    if (generation != token) return@dispatchChecked
                    when (result) {
                        ActionDispatchResult.Accepted -> transportAccepted = true
                        ActionDispatchResult.Rejected -> end(TerminalState.FAILED, StopReason.SAFETY_BLOCK, "Skill action was blocked")
                        is ActionDispatchResult.CredentialBlocked -> tick(result.snapshot)
                    }
                }
            }
        }
    }
    fun cancel() { if (active) end(TerminalState.CANCELLED, StopReason.USER_CANCELLED, "Cancelled") }
    private fun logAction(goalId: String) {
        logs.add(RunStepLog("$goalId#$actions", actionEpoch, epoch(), StepState.COMPLETED,
            goalId = goalId, skill = skill, redactedMessage = "Skill effect verified"))
        skill = null
    }
    private fun end(state: TerminalState, reason: StopReason?, text: String) {
        val id = token ?: return; token = null; message = text
        val stopped = currentGoal ?: flow!!.taskTemplate.terminalGoalId
        if (state != TerminalState.COMPLETED) logs.add(RunStepLog(stopped, startEpoch, epoch(),
            if (reason == StopReason.CREDENTIAL_BOUNDARY || state == TerminalState.COMPLETED_TO_BOUNDARY) StepState.NOT_DISPATCHED else if (state == TerminalState.ASKED_USER) StepState.ASKED_USER else if (state == TerminalState.CANCELLED) StepState.CANCELLED else if (state == TerminalState.FAILED) StepState.FAILED else StepState.STUCK, reason,
            goalId = currentGoal, skill = skill, redactedMessage = if (waiting != null && transportAccepted) "Transport accepted; effect unverified" else "No action dispatched"))
        finished(RunLog(id = id, flowId = flow!!.id, startedAtEpochMs = startEpoch, endedAtEpochMs = epoch(), terminalState = state,
            steps = logs.toList(), reason = reason, stoppedAtStepId = if (state == TerminalState.COMPLETED) null else stopped))
        waiting = null
    }
    companion object {
        fun numericProgress(before: AccessibilitySnapshot, after: AccessibilitySnapshot, desired: String?): Boolean {
            if (before.sessionId != after.sessionId || before.targetPackage != after.targetPackage || before.incomplete || after.incomplete) return false
            val target = desired?.toIntOrNull() ?: return false
            fun count(s: AccessibilitySnapshot) = s.nodes.filter { it.visibleToUser && !it.editable && it.text?.toIntOrNull() in 0..20 }.singleOrNull()?.text?.toIntOrNull()
            val a = count(before) ?: return false; val b = count(after) ?: return false
            return kotlin.math.abs(target-b) < kotlin.math.abs(target-a) && kotlin.math.abs(b-a) == 1
        }
    }
}

/** Visual reasoning can only name current tree candidates. No coordinates or screenshot persistence API. */
object VisualFallbackPolicy {
    fun permitted(api: Int, crossApp: Boolean, snapshot: AccessibilitySnapshot?, session: AccessibilitySessionState.Active, epoch: Long) =
        api >= 34 && crossApp && SafetyGate.evaluate(snapshot, session.sessionId, session.targetPackage, epoch) == SafetyDecision.ALLOW
}
