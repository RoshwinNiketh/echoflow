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

/** Async proposal source for DESTINATION_OPENED goals; the runtime backs it with AiProvider. Never an executor. */
fun interface SemanticGoalGrounder {
    fun ground(request: com.echoflow.ai.ResolveSemanticGoalRequest, result: (com.echoflow.ai.SemanticGoalResolution) -> Unit)
}

/** Demo-safe, memory-only summary: no labels beyond the learned exemplar, no bounds, IDs or tree content. */
data class SemanticTransferDiagnostic(val ai: String = "NOT_USED", val learnedGoal: String = "", val transfer: String = "",
    val grounding: String = "", val execution: String = "") {
    fun describe() = if (transfer.isEmpty()) "" else
        "AI: $ai\nLearned goal: $learnedGoal\nTransfer: $transfer\nGrounding: $grounding\nExecution: $execution"
}

/** Limited goal runtime. At most 20 actions and 30 seconds; unmet prerequisites always ask. */
class SemanticCoordinator(private val port: PlatformActionPort, private val now: () -> Long,
    private val epoch: () -> Long, private val grounder: SemanticGoalGrounder?, private val finished: (RunLog) -> Unit) {
    constructor(port: PlatformActionPort, now: () -> Long, epoch: () -> Long, finished: (RunLog) -> Unit) :
        this(port, now, epoch, null, finished)
    var transfer = SemanticTransferDiagnostic(); private set
    private var command: String? = null
    private var settleFrom: Long? = null
    private var groundingRequest: Pair<String, com.echoflow.ai.GroundingCandidateSet>? = null
    private var groundingRequests = 0
    private data class Chosen(val node: UiNodeDescriptor, val candidateId: Int, val role: String)
    private var chosen: Chosen? = null
    private data class DestinationWait(val goal: GoalNode, val before: AccessibilitySnapshot, val node: UiNodeDescriptor,
        val role: String, val at: Long)
    private var destinationWait: DestinationWait? = null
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
    fun start(flow: Flow, session: AccessibilitySessionState.Active, slots: Map<String, String>, command: String? = null) {
        check(!active); FlowValidator.requireValid(flow)
        // Same-app undemonstrated parameters may use this mode too. It still never consumes ConcreteStep selectors.
        require(slots.all { (id, value) -> flow.slots.find { it.id == id }?.let { ReplayCoordinator.validSlot(it, value) } == true })
        this.flow = flow; this.session = session; values = slots.toMap(); token = UUID.randomUUID().toString()
        start = now(); startEpoch = epoch(); completed.clear(); logs.clear(); actions = 0; waiting = null; currentGoal = null
        this.command = command; settleFrom = null; groundingRequest = null; groundingRequests = 0; chosen = null; destinationWait = null
        val destination = flow.taskTemplate.goals.firstOrNull { it.predicate.kind == GoalKind.DESTINATION_OPENED }
        transfer = if (destination == null) SemanticTransferDiagnostic() else SemanticTransferDiagnostic(
            ai = if (grounder == null) "UNAVAILABLE" else "PENDING",
            learnedGoal = "DESTINATION_OPENED (demonstrated: ${exemplar(destination) ?: "?"})",
            transfer = "${flow.sourcePackage} -> ${session.targetPackage}", grounding = "WAITING_FOR_SCREEN", execution = "NOT_STARTED")
        message = "Semantic transfer to ${session.targetPackage}"
    }
    private fun exemplar(goal: GoalNode) = (goal.predicate.value as? SelectorValue.Literal)?.value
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
        if (next.predicate.kind == GoalKind.DESTINATION_OPENED) { destination(next, snapshot); return }
        // A completion terminal whose whole learned task is verified destination goals is itself verified.
        if (next.id == flow!!.taskTemplate.terminalGoalId && next.predicate.kind == GoalKind.TASK_COMPLETE &&
            next.dependencies.isNotEmpty() && next.dependencies.all { id -> goals.find { it.id == id }?.predicate?.kind == GoalKind.DESTINATION_OPENED }) {
            end(TerminalState.COMPLETED, null, "Semantic transfer verified"); return
        }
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
    /**
     * One AI proposal per run: settle on a usable screen, ask for a supplied candidate ID, then act only on a
     * fresh, uniquely reacquired, SafetyGate-approved (tick) descriptor. Unknown or pending state only waits.
     */
    private fun destination(goal: GoalNode, snapshot: AccessibilitySnapshot) {
        val s = session!!
        destinationWait?.let { w ->
            if (!transportAccepted || w.before.snapshotId == snapshot.snapshotId) return
            val effect = com.echoflow.recording.TeachingEffectVerifier.verify(ActionType.CLICK, listOf(w.node), w.before, snapshot, false, false)
            if (effect.result == com.echoflow.recording.TeachingEffectResult.VERIFIED) {
                completed.add(goal.id); destinationWait = null
                transfer = transfer.copy(execution = "VERIFIED (${effect.evidence})")
                logs.add(RunStepLog("${goal.id}#$actions", actionEpoch, epoch(), StepState.COMPLETED, goalId = goal.id,
                    skill = GenericSkill.OPEN_SEMANTIC_DESTINATION, redactedMessage = "Semantic transfer verified: ${w.role} " +
                        "source=${flow!!.sourcePackage} target=${s.targetPackage}"))
                skill = null
            } else if (now() - w.at >= 5_000) end(TerminalState.ASKED_USER, StopReason.UI_DIVERGENCE,
                "The grounded control was activated but the destination was not verified. Please inspect the screen.")
            return
        }
        chosen?.let { c ->
            // Fresh reacquisition: exactly one current descriptor with the same identity and a still-safe click action.
            val matches = snapshot.nodes.filter { n -> n.packageName == c.node.packageName && n.className == c.node.className &&
                n.viewIdResourceName == c.node.viewIdResourceName && n.text == c.node.text && n.contentDescription == c.node.contentDescription &&
                n.visibleToUser && n.enabled && n.clickable && !n.editable && !n.password &&
                !SnapshotPrivacy.isSensitive(n.password, n.inputType) && n.accessibilityDataSensitive != true && 16 in n.supportedActions.orEmpty() }
            val node = matches.singleOrNull() ?: matches.singleOrNull { it.childIndexPath == c.node.childIndexPath } ?: run {
                transfer = transfer.copy(execution = "NOT_DISPATCHED (candidate not reacquired)")
                end(TerminalState.ASKED_USER, StopReason.UI_DIVERGENCE, "The chosen control changed or disappeared; no action was taken."); return
            }
            chosen = null
            if (node.selected == true) {
                completed.add(goal.id); transfer = transfer.copy(execution = "VERIFIED (already selected)")
                logs.add(RunStepLog("${goal.id}#$actions", epoch(), epoch(), StepState.COMPLETED, goalId = goal.id,
                    skill = GenericSkill.OPEN_SEMANTIC_DESTINATION, redactedMessage = "Semantic destination already open: ${c.role}"))
                return
            }
            if (actions >= 20) { end(TerminalState.STUCK, StopReason.TIMEOUT, "Semantic action budget exhausted"); return }
            actions++; transportAccepted = false; skill = GenericSkill.OPEN_SEMANTIC_DESTINATION; actionEpoch = epoch()
            destinationWait = DestinationWait(goal, snapshot, node, c.role, now())
            transfer = transfer.copy(execution = "DISPATCHED")
            val generation = token!!
            port.dispatchChecked(ActionRequest(generation, s.sessionId, s.targetPackage, snapshot.snapshotId, ActionType.CLICK, node)) { result ->
                if (generation != token) return@dispatchChecked
                when (result) {
                    ActionDispatchResult.Accepted -> transportAccepted = true
                    ActionDispatchResult.Rejected -> { transfer = transfer.copy(execution = "BLOCKED")
                        end(TerminalState.FAILED, StopReason.SAFETY_BLOCK, "Skill action was blocked") }
                    is ActionDispatchResult.CredentialBlocked -> tick(result.snapshot)
                }
            }
            return
        }
        if (groundingRequest != null) return
        val g = grounder ?: run {
            transfer = transfer.copy(ai = "UNAVAILABLE")
            end(TerminalState.ASKED_USER, StopReason.USER_CLARIFICATION, "AI unavailable: cross-app semantic grounding needs Gemini. Open the destination yourself or teach this app."); return
        }
        if (groundingRequests >= 1) return
        val set = com.echoflow.ai.SemanticGrounding.candidates(snapshot, epoch())
        // Launch screens settle first: wait for a stable, populated candidate set before the single model call.
        if (set.candidates.size < 3) { settleFrom = null; return }
        val from = settleFrom ?: now().also { settleFrom = it }
        if (now() - from < 1_000) return
        val exemplar = exemplar(goal) ?: run { end(TerminalState.ASKED_USER, StopReason.USER_CLARIFICATION, goal.clarification); return }
        val request = com.echoflow.ai.ResolveSemanticGoalRequest(com.echoflow.ai.LearnedGoalView(GoalKind.DESTINATION_OPENED.name, exemplar,
            com.echoflow.ai.PrivacyProjection.safeText(flow!!.canonicalUtterance) ?: exemplar), flow!!.sourcePackage, s.targetPackage,
            command?.let(com.echoflow.ai.PrivacyProjection::safeText), set.candidates)
        val id = UUID.randomUUID().toString(); val generation = token!!
        groundingRequest = id to set; groundingRequests++
        transfer = transfer.copy(ai = "REQUESTED", grounding = "REQUESTED (${set.candidates.size} candidates)")
        g.ground(request) { result -> grounded(generation, id, result) }
    }
    private fun grounded(generation: String, id: String, result: com.echoflow.ai.SemanticGoalResolution) {
        if (generation != token || groundingRequest?.first != id) return
        val set = groundingRequest!!.second; groundingRequest = null
        when (result) {
            is com.echoflow.ai.SemanticGoalResolution.Match -> {
                val node = set.nodes[result.candidateId]
                if (node == null) {
                    transfer = transfer.copy(ai = "AVAILABLE", grounding = "INVALID_CANDIDATE_ID (candidateId out of range)")
                    end(TerminalState.ASKED_USER, StopReason.USER_CLARIFICATION, "AI grounding was invalid; no action was taken."); return
                }
                chosen = Chosen(node, result.candidateId, result.semanticRole)
                transfer = transfer.copy(ai = "AVAILABLE", learnedGoal = "${result.semanticRole} (demonstrated: " +
                    "${flow!!.taskTemplate.goals.firstOrNull { it.predicate.kind == GoalKind.DESTINATION_OPENED }?.let(::exemplar) ?: "?"})",
                    grounding = "SUCCESS: candidate ${result.candidateId} / semantic match")
            }
            is com.echoflow.ai.SemanticGoalResolution.NoMatch -> {
                transfer = transfer.copy(ai = "AVAILABLE", grounding = outcome(result))
                end(TerminalState.ASKED_USER, StopReason.USER_CLARIFICATION,
                    if (result.outcome == com.echoflow.ai.AiOutcome.AI_NO_MATCH) "No control on this screen matches the learned goal. Please open it yourself."
                    else "AI grounding rejected (${outcome(result)}); no action was taken.")
            }
            is com.echoflow.ai.SemanticGoalResolution.Unavailable -> {
                transfer = transfer.copy(ai = if (result.outcome in setOf(com.echoflow.ai.AiOutcome.FIREBASE_NOT_INITIALIZED,
                    com.echoflow.ai.AiOutcome.AI_PROVIDER_NOT_CONFIGURED)) "UNAVAILABLE" else "FAILED", grounding = outcome(result))
                end(TerminalState.ASKED_USER, StopReason.USER_CLARIFICATION, "AI unavailable (${outcome(result)}); no action was taken.")
            }
        }
    }
    private fun outcome(result: com.echoflow.ai.SemanticGoalResolution) =
        result.outcome.name + if (result.detail.isEmpty()) "" else ": ${result.detail}"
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
            goalId = currentGoal, skill = skill, redactedMessage = if ((waiting != null || destinationWait != null) && transportAccepted) "Transport accepted; effect unverified" else "No action dispatched"))
        finished(RunLog(id = id, flowId = flow!!.id, startedAtEpochMs = startEpoch, endedAtEpochMs = epoch(), terminalState = state,
            steps = logs.toList(), reason = reason, stoppedAtStepId = if (state == TerminalState.COMPLETED) null else stopped))
        waiting = null; destinationWait = null; chosen = null; groundingRequest = null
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
