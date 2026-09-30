package com.echoflow.replay

import com.echoflow.accessibility.*
import com.echoflow.flow.*
import com.echoflow.reporting.*
import com.echoflow.safety.*
import java.util.UUID

data class ActionRequest(val token: String, val sessionId: String, val packageName: String,
    val snapshotId: String, val action: ActionType, val node: UiNodeDescriptor?, val input: String? = null,
    val terminal: TerminalCondition? = null)

object ActionAuthorization {
    fun current(request: ActionRequest, session: AccessibilitySessionState.Active?,
        snapshot: AccessibilitySnapshot?, activeToken: Boolean): Boolean = activeToken && session != null &&
        session.sessionId == request.sessionId && session.targetPackage == request.packageName && snapshot != null &&
        !snapshot.incomplete && snapshot.sessionId == session.sessionId && snapshot.targetPackage == request.packageName &&
        snapshot.snapshotId == request.snapshotId && request.action != ActionType.SCROLL_UNKNOWN &&
        (request.action != ActionType.SET_TEXT || request.input?.length in 1..160) &&
        (if (request.action in setOf(ActionType.BACK, ActionType.WAIT)) request.node == null else
            request.node != null && request.node in snapshot.nodes && request.node.packageName == request.packageName &&
                request.node.enabled && request.node.visibleToUser && !request.node.password && request.node.childIndexPath.size <= 24)
}

/** Implemented exclusively by the service. true means transport accepted, never task success. */
sealed class ActionDispatchResult {
    data object Accepted : ActionDispatchResult()
    data object Rejected : ActionDispatchResult()
    data class CredentialBlocked(val snapshot: AccessibilitySnapshot) : ActionDispatchResult()
}
interface PlatformActionPort {
    fun dispatch(request: ActionRequest, complete: (Boolean) -> Unit)
    fun dispatchChecked(request: ActionRequest, complete: (ActionDispatchResult) -> Unit) =
        dispatch(request) { complete(if (it) ActionDispatchResult.Accepted else ActionDispatchResult.Rejected) }
}

enum class RunState { IDLE, WAITING_FOR_TARGET, RUNNING, WAITING_POSTCONDITION, ASKING_USER, HANDOFF, COMPLETED, STUCK, FAILED, CANCELLED }

class ReplayCoordinator(private val port: PlatformActionPort, private val now: () -> Long,
    private val epoch: () -> Long, private val finished: (RunLog) -> Unit) {
    var state = RunState.IDLE; private set
    var message = ""; private set
    var token: String? = null; private set
    private var flow: Flow? = null
    private var session: AccessibilitySessionState.Active? = null
    private var slots = emptyMap<String, String>()
    private var index = 0
    private var start = 0L
    private var startEpoch = 0L
    private var stepStart = 0L
    private var stepEpoch = 0L
    private var before: AccessibilitySnapshot? = null
    private var rung: SelectorRung? = null
    private var dispatched = false
    private var contextDrift = false
    private val logs = mutableListOf<RunStepLog>()
    private val realized = mutableSetOf<String>()
    private var pendingGoal: GoalNode? = null
    private var pendingSkill: GenericSkill? = null
    private var skillActions = 0
    val active get() = state in setOf(RunState.WAITING_FOR_TARGET, RunState.RUNNING, RunState.WAITING_POSTCONDITION)

    fun start(flow: Flow, session: AccessibilitySessionState.Active, values: Map<String, String>) {
        require(!active); FlowValidator.requireValid(flow)
        require(session.targetPackage == flow.sourcePackage) { "Cross-app requires semantic mode" }
        require(values.keys.all { id -> flow.slots.any { it.id == id && !it.sensitive } })
        this.slots = flow.slots.mapNotNull { s -> (values[s.id] ?: s.demonstratedValue)?.let { s.id to it } }.toMap()
        require(flow.slots.none { it.required && it.id !in slots })
        require(flow.slots.all { s -> slots[s.id]?.let { validSlot(s, it) } != false })
        this.flow = flow; this.session = session; token = UUID.randomUUID().toString()
        index = 0; start = now(); stepStart = start; startEpoch = epoch(); stepEpoch = startEpoch
        logs.clear(); realized.clear(); pendingGoal = null; pendingSkill = null; skillActions = 0
        before = null; dispatched = false; contextDrift = false; message = "Waiting for ${flow.sourcePackage}"
        state = RunState.WAITING_FOR_TARGET
    }

    /** Called with newly captured state or null on the scheduler's bounded deadline check. */
    fun tick(snapshot: AccessibilitySnapshot?) {
        if (!active) return
        val f = flow!!; val s = session!!
        val changedSlots = f.slots.filter { it.synthesis != SlotSynthesis.NONE && slots[it.id] != null && slots[it.id] != it.demonstratedValue }
        if (now() - start >= 30_000 || now() - stepStart >= (f.steps.getOrNull(index)?.timeoutMs ?: 5_000)) {
            end(TerminalState.STUCK, StopReason.TIMEOUT, "No verified progress before the deadline"); return
        }
        when (SafetyGate.evaluate(snapshot, s.sessionId, s.targetPackage, epoch(), f.terminalCondition)) {
            SafetyDecision.HANDOFF -> {
                val learnedBoundary = snapshot != null && StateVerifier.matches(f.terminalCondition.pattern, snapshot)
                // Reaching an unrelated sign-in screen is a pause, not successful completion of the learned task.
                val parametersVerified = changedSlots.all { slot -> slot.boundGoalIds.all { it in realized } }
                val outcome = if (learnedBoundary && parametersVerified) TerminalState.COMPLETED_TO_BOUNDARY else TerminalState.ASKED_USER
                val pendingStep = f.steps.getOrNull(index)
                if (learnedBoundary && pendingGoal == null && dispatched && pendingStep != null && before != null &&
                    StateVerifier.changed(before!!, snapshot!!) && StateVerifier.matches(pendingStep.expectedAfter, snapshot)) {
                    logs.add(RunStepLog(pendingStep.id, stepEpoch, epoch(), StepState.COMPLETED, selectorRung = rung)); index++
                    dispatched = false
                }
                end(outcome, StopReason.CREDENTIAL_BOUNDARY,
                if (parametersVerified) "Your turn — payment or authentication requires you."
                else "Payment or authentication requires you. The requested count or destination was not verified; inspect it before proceeding."); return }
            SafetyDecision.BLOCK -> return
            SafetyDecision.ALLOW -> Unit
        }
        snapshot!!
        // Remember predicates only when locally grounded; graph dependencies cannot be bypassed by an insertion point.
        f.taskTemplate.goals.filter { it.insertion == null && it.id !in realized }.forEach { goal ->
            if (SkillLibrary.ground(goal, snapshot, slots) == SkillGrounding.Satisfied) realized.add(goal.id)
        }
        if (changedSlots.any { slot -> f.taskTemplate.goals.none { it.id in slot.boundGoalIds && it.insertion != null } }) {
            ask("The supplied parameter has no observed insertion screen. Demonstrate its selector or count control first."); return
        }
        val step = f.steps.getOrNull(index)
        pendingGoal?.let { goal ->
            if (!dispatched || before?.snapshotId == snapshot.snapshotId) return
            val scoped = insertionState(goal, snapshot) ?: run { ask("The parameter controls changed after the action. Restore their selector and inspect the value."); return }
            val result = SkillLibrary.ground(goal, scoped, slots)
            if (result == SkillGrounding.Satisfied || (pendingSkill == GenericSkill.ADJUST_NUMERIC_VALUE &&
                SemanticCoordinator.numericProgress(insertionState(goal, before!!) ?: before!!, scoped, SelectorResolver.value(goal.predicate.value, slots)))) {
                logs.add(RunStepLog("${goal.id}#$skillActions", stepEpoch, epoch(), StepState.COMPLETED, goalId = goal.id, skill = pendingSkill))
                if (result == SkillGrounding.Satisfied) realized.add(goal.id)
                pendingGoal = null; pendingSkill = null; before = null; dispatched = false; state = RunState.RUNNING
            } else if (StateVerifier.changed(before!!, snapshot)) ask("The parameter action did not produce the requested value. Inspect the count or selected destination.")
            return
        }
        if (state != RunState.WAITING_POSTCONDITION) {
            f.taskTemplate.goals.filter { it.id !in realized && it.insertion?.beforeStepId == step?.id &&
                changedSlots.none { slot -> slot.id == (it.predicate.value as? SelectorValue.SlotReference)?.slotId } }.forEach { g ->
                insertionState(g, snapshot)?.let { scoped -> if (SkillLibrary.ground(g, scoped, slots) == SkillGrounding.Satisfied) realized.add(g.id) }
            }
            val goal = f.taskTemplate.goals.firstOrNull { g -> g.id !in realized && g.insertion?.beforeStepId == step?.id &&
                changedSlots.any { it.id == (g.predicate.value as? SelectorValue.SlotReference)?.slotId } }
            if (goal != null) {
                if (goal.dependencies.any { it !in realized }) { pendingGoal = goal; ask("A prerequisite for this parameter is unverified. Restore its learned state before continuing."); return }
                val scoped = insertionState(goal, snapshot) ?: run { pendingGoal = goal; ask("The learned parameter screen or container is missing. Open its selector before continuing."); return }
                when (val result = SkillLibrary.ground(goal, scoped, slots)) {
                    SkillGrounding.Satisfied -> realized.add(goal.id)
                    is SkillGrounding.Ask -> { pendingGoal = goal; ask(result.question); return }
                    is SkillGrounding.Action -> {
                        if (skillActions >= 20) { pendingGoal = goal; end(TerminalState.STUCK, StopReason.TIMEOUT, "Parameter action budget exhausted"); return }
                        skillActions++; pendingGoal = goal; pendingSkill = result.skill; before = snapshot; dispatched = false
                        state = RunState.WAITING_POSTCONDITION
                        val generation = token!!
                        port.dispatchChecked(ActionRequest(generation, s.sessionId, s.targetPackage, snapshot.snapshotId,
                            result.action, result.node, result.input, f.terminalCondition)) { outcome ->
                            if (token != generation || pendingGoal?.id != goal.id) return@dispatchChecked
                            actionResult(outcome)
                        }
                        return
                    }
                }
                return
            }
        }
        if (step == null) {
            if (changedSlots.any { slot -> slot.boundGoalIds.any { it !in realized } }) { ask("The requested parameter never reached its verified insertion state."); return }
            if (f.terminalCondition.kind == TerminalKind.COMPLETION && StateVerifier.matches(f.terminalCondition.pattern, snapshot))
                end(TerminalState.COMPLETED, null, "Verified completion")
            return
        }
        if (state == RunState.WAITING_POSTCONDITION) {
            if (!dispatched || snapshot.snapshotId == before?.snapshotId) return
            val input = input(step)
            val current = SelectorResolver.resolve(step.selectors, snapshot, slots)
            if (current == Selection.Ambiguous) { ask("More than one control matches after this step. Inspect the result before continuing."); return }
            val textVerified = step.action == ActionType.SET_TEXT &&
                (current as? Selection.Unique)?.node?.text == input
            val changedTarget = (current as? Selection.Unique)?.node?.let { n ->
                val old = (SelectorResolver.resolve(step.selectors, before!!, slots) as? Selection.Unique)?.node
                old != null && ((n.selected != null && old.selected != null && n.selected != old.selected) ||
                    (n.checked != null && old.checked != null && n.checked != old.checked) || n.focused != old.focused)
            } == true
            val discriminatingPattern = step.expectedBefore != step.expectedAfter
            val verified = when (step.action) {
                ActionType.SET_TEXT -> textVerified
                ActionType.CLICK, ActionType.LONG_CLICK -> ClickPostcondition.verified(step, before!!, snapshot, slots, current)
                else -> StateVerifier.changed(before!!, snapshot) && StateVerifier.matches(step.expectedAfter, snapshot) &&
                    (discriminatingPattern || changedTarget || step.action in setOf(ActionType.SCROLL_FORWARD, ActionType.SCROLL_BACKWARD))
            }
            if (verified) {
                logs.add(RunStepLog(step.id, stepEpoch, epoch(), StepState.COMPLETED, selectorRung = rung,
                    redactedMessage = if (contextDrift) "screen context drift tolerated; deterministic target uniquely resolved" else null))
                index++; stepStart = now(); stepEpoch = epoch(); before = null; dispatched = false; rung = null; contextDrift = false
                state = RunState.RUNNING
                completeOrdinaryFinalStep(changedSlots)
            }
            return
        }
        if (step.action == ActionType.SET_TEXT &&
            (SelectorResolver.resolve(step.selectors, snapshot, slots) as? Selection.Unique)?.node?.text == input(step)) {
            logs.add(RunStepLog(step.id, stepEpoch, epoch(), StepState.COMPLETED, redactedMessage = "Input already satisfied"))
            index++; stepStart = now(); stepEpoch = epoch(); completeOrdinaryFinalStep(changedSlots); return
        }
        // Skip only a discriminating postcondition; equal before/after patterns cannot establish satisfaction.
        if (step.expectedBefore != step.expectedAfter && StateVerifier.matches(step.expectedAfter, snapshot)) {
            logs.add(RunStepLog(step.id, stepEpoch, epoch(), StepState.COMPLETED, redactedMessage = "Postcondition already satisfied"))
            index++; stepStart = now(); stepEpoch = epoch(); completeOrdinaryFinalStep(changedSlots); return
        }
        if (step.requiresUserConfirmation) { ask("Please confirm this step before continuing."); return }
        val selected = if (step.action in setOf(ActionType.BACK, ActionType.WAIT)) null else
            when (val result = SelectorResolver.resolve(step.selectors, snapshot, slots)) {
                is Selection.Unique -> result
                Selection.Ambiguous -> { ask("More than one control matches this step. Which control should be used?"); return }
                Selection.Unresolved -> { ask("The learned control is missing. Restore it or teach this changed screen."); return }
            }
        contextDrift = !StateVerifier.matches(step.expectedBefore, snapshot)
        if (contextDrift && selected?.rung !in setOf(SelectorRung.RESOURCE_ID, SelectorRung.CONTENT_DESCRIPTION,
                SelectorRung.TEXT, SelectorRung.ANCHORED, SelectorRung.ORDINAL)) {
            ask("Step ${index + 1} (${step.action}) cannot continue on this screen. Restore its structural context."); return
        }
        before = snapshot; rung = selected?.rung; dispatched = false; state = RunState.WAITING_POSTCONDITION
        val generation = token!!
        val request = ActionRequest(generation, s.sessionId, s.targetPackage, snapshot.snapshotId,
            step.action, selected?.node, input(step), f.terminalCondition)
        port.dispatchChecked(request) { outcome ->
            if (token != generation || !active || before?.snapshotId != request.snapshotId) return@dispatchChecked
            actionResult(outcome)
        }
    }

    fun cancel() { if (active || state == RunState.ASKING_USER) end(TerminalState.CANCELLED, StopReason.USER_CANCELLED, "Cancelled") }
    private fun completeOrdinaryFinalStep(changedSlots: List<Slot>) {
        val f = flow!!
        if (index == f.steps.size && f.terminalCondition.kind == TerminalKind.COMPLETION &&
            changedSlots.all { slot -> slot.boundGoalIds.all { it in realized } })
            end(TerminalState.COMPLETED, null, "Verified final taught step")
    }
    private fun input(step: Step) = when (val i = step.input) {
        is StepInput.Literal -> i.value
        is StepInput.SlotReference -> slots[i.slotId]
        null -> null
    }
    private fun ask(question: String) { end(TerminalState.ASKED_USER, StopReason.USER_CLARIFICATION, question) }
    private fun actionResult(result: ActionDispatchResult) = when (result) {
        ActionDispatchResult.Accepted -> { dispatched = true }
        ActionDispatchResult.Rejected -> end(TerminalState.FAILED, StopReason.SAFETY_BLOCK, "Action was not accepted")
        is ActionDispatchResult.CredentialBlocked -> tick(result.snapshot)
    }
    private fun insertionState(goal: GoalNode, snapshot: AccessibilitySnapshot): AccessibilitySnapshot? {
        val insertion = goal.insertion ?: return null
        if (!StateVerifier.matches(insertion.pattern, snapshot)) return null
        val root = snapshot.nodes.filter { SelectorResolver.matches(it, insertion.scope, slots) }.singleOrNull() ?: return null
        val nodes = snapshot.nodes.filter { it.nodeId == root.nodeId ||
            (it.childIndexPath.size > root.childIndexPath.size && it.childIndexPath.take(root.childIndexPath.size) == root.childIndexPath) }
        return AccessibilitySnapshot(snapshot.snapshotId, snapshot.sessionId, snapshot.capturedAtEpochMs,
            snapshot.targetPackage, snapshot.foregroundPackage, snapshot.windowClassName, snapshot.trigger,
            nodes, nodes, snapshot.screenSignature, snapshot.metrics)
    }
    private fun end(outcome: TerminalState, reason: StopReason?, text: String) {
        if (token == null) return
        val id = pendingGoal?.id ?: flow!!.steps.getOrNull(index)?.id ?: flow!!.taskTemplate.terminalGoalId
        if (outcome != TerminalState.COMPLETED) logs.add(RunStepLog(id, stepEpoch, epoch(),
            if (reason == StopReason.CREDENTIAL_BOUNDARY) StepState.NOT_DISPATCHED else when (outcome) {
                TerminalState.COMPLETED_TO_BOUNDARY -> StepState.NOT_DISPATCHED
                TerminalState.ASKED_USER -> StepState.ASKED_USER
                TerminalState.CANCELLED -> StepState.CANCELLED
                TerminalState.STUCK -> StepState.STUCK
                else -> StepState.FAILED
            }, reason, rung, goalId = pendingGoal?.id, skill = pendingSkill,
            redactedMessage = if (dispatched && contextDrift) "screen context drift tolerated; deterministic target uniquely resolved; effect unverified"
                else if (dispatched) "Transport accepted; effect unverified" else "No action dispatched"))
        state = when (outcome) {
            TerminalState.COMPLETED -> RunState.COMPLETED
            TerminalState.COMPLETED_TO_BOUNDARY -> RunState.HANDOFF
            TerminalState.ASKED_USER -> RunState.ASKING_USER
            TerminalState.CANCELLED -> RunState.CANCELLED
            TerminalState.STUCK -> RunState.STUCK
            TerminalState.FAILED -> RunState.FAILED
        }
        message = text
        val log = RunLog(id = token!!, flowId = flow!!.id, startedAtEpochMs = startEpoch,
            endedAtEpochMs = epoch(), terminalState = outcome, steps = logs.toList(), reason = reason,
            stoppedAtStepId = if (outcome == TerminalState.COMPLETED) null else id)
        token = null; before = null; finished(log)
    }
    companion object {
        fun validSlot(slot: Slot, value: String): Boolean = !slot.sensitive && com.echoflow.ai.PrivacyProjection.safeText(value) != null && value.length in 1..160 &&
            (slot.type != SlotType.NUMBER || value.toDoubleOrNull()?.isFinite() == true) &&
            (slot.synthesis != SlotSynthesis.STEPPER || value.toIntOrNull() in 1..20) &&
            (slot.choices.isEmpty() || value in slot.choices)
    }
}
