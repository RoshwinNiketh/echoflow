package com.echoflow.v2.agent

import com.echoflow.v2.execution.*
import com.echoflow.v2.model.*
import com.echoflow.v2.planner.*

enum class AgentState { IDLE, ARMED, PLANNING, WAITING_FOR_TARGET, EXECUTING, WAITING_FOR_STABILITY, PERCEIVING, COMPLETED, STOPPED, FAILED, CANCELLED }
enum class AgentReason { PROTECTED_APP, SENSITIVE_STATE, PROJECTION_PRIVACY_BLOCKED, DONE, ASK_USER, NEEDS_SCROLL, STEP_LIMIT_REACHED, PLANNER_CALL_LIMIT_REACHED, USER_CANCELLED,
    POST_ACTION_FOREIGN_WINDOW, POST_ACTION_UNSAFE_WINDOW, SESSION_CONFLICT, SERVICE_UNAVAILABLE, INVALID_INITIAL_SCREEN, INVALID_GOAL, STALE_RUN, STALE_GENERATION, STALE_WINDOW,
    PLANNER_FAILED, EXECUTION_FAILED, PERCEPTION_FAILED, STABILITY_TIMEOUT, PERCEPTION_TIMEOUT, PLANNER_TIMEOUT, EXECUTION_TIMEOUT, SESSION_TIMEOUT }
data class AgentScreen(val runId: Long, val generation: Long, val targetPackage: String, val windowId: Int)
data class AgentWindowSafety(val sameTargetPackage: Boolean, val coveringWindowSafe: Boolean, val privacySafe: Boolean? = null,
    val stack: WindowStackDiagnostics = WindowStackDiagnostics(), val canonicalWindowRebound: Boolean = false,
    val newWindowSafetyPassed: Boolean = false, val secureWindowDetected: Boolean = false,
    val windowReason: WindowTransitionReason? = null, val captureRejection: CaptureRejection? = null) {
    val accepted get() = sameTargetPackage && coveringWindowSafe && privacySafe != false && !secureWindowDetected
    companion object {
        fun fromCapture(d: CaptureDiagnostics, previousWindowId: Int?, windowAllowed: Boolean): AgentWindowSafety {
            val privacy = when (d.captureSafety.decision) {
                CaptureSafetyDecision.ALLOW_LOCAL_PERCEPTION -> true
                CaptureSafetyDecision.BLOCK -> false
                CaptureSafetyDecision.NOT_CHECKED -> null
            }
            val rebound = d.startup.targetWindowRebindCount > 0 ||
                (d.chosenWindowId != null && previousWindowId != null && d.chosenWindowId != previousWindowId)
            val safe = windowAllowed && privacy == true && !d.captureSafety.secureWindowDetected
            val reason = when {
                d.captureSafety.secureWindowDetected || d.rejectionReason == CaptureRejection.SECURE_WINDOW -> WindowTransitionReason.SECURE_WINDOW
                privacy == false -> WindowTransitionReason.PRIVACY_BLOCKED
                (!windowAllowed && d.windowStack.foreignCoveringCount > 0) || d.foregroundOwnership == ForegroundOwnership.FOREIGN -> WindowTransitionReason.FOREIGN_COVERING_WINDOW
                !windowAllowed && d.windowStack.unknownCoveringCount > 0 -> WindowTransitionReason.UNKNOWN_COVERING_WINDOW
                !windowAllowed -> WindowTransitionReason.SAME_TARGET_WINDOW_UNSAFE
                safe && rebound -> WindowTransitionReason.SAME_TARGET_MODAL_ACCEPTED
                else -> WindowTransitionReason.SAFE_TARGET_WINDOW
            }
            return AgentWindowSafety(d.foregroundOwnership == ForegroundOwnership.TARGET, windowAllowed, privacy,
                d.windowStack, rebound, safe, d.captureSafety.secureWindowDetected, reason, d.rejectionReason)
        }
    }
}
data class AgentTransition(val previousRunId: Long, val nextRunId: Long? = null, val windowIdentityMatch: Boolean? = null,
    val sameTargetPackage: Boolean? = null, val coveringWindowSafe: Boolean? = null, val privacySafe: Boolean? = null,
    val transitionAccepted: Boolean = false, val rejection: AgentReason? = null, val windowSafety: AgentWindowSafety? = null)
data class AgentPerception(val screen: AgentScreen? = null, val failure: PerceptionFailure? = null, val stabilityTimeout: Boolean = false, val safety: AgentWindowSafety? = null, val windowIdentityMatch: Boolean? = null)
data class AgentStep(val stepIndex: Int, val runId: Long, val generation: Long, val action: String,
    val elementId: Int? = null, val gesture: ClickGesture? = null, val nextRunId: Long? = null)
data class AgentStatus(val sessionId: Long = 0, val state: AgentState = AgentState.IDLE, val steps: Int = 0,
    val plannerCalls: Int = 0, val lastAction: String? = null, val lastElementId: Int? = null,
    val lastRunId: Long? = null, val generation: Long? = null, val lastGesture: ClickGesture? = null,
    val reason: AgentReason? = null, val plannerFailure: PlannerFailure? = null,
    val executionFailure: ClickFailure? = null, val perceptionFailure: PerceptionFailure? = null,
    val question: String? = null, val nextRunId: Long? = null, val elapsedMs: Long = 0, val transition: AgentTransition? = null) {
    fun describe() = "V2 AGENT\nstate=$state\nsteps=$steps/3\nplannerCalls=$plannerCalls/3" +
        "\nlastAction=${lastAction ?: "NONE"}\nlastElementId=${lastElementId ?: "NONE"}\nlastRunId=${lastRunId ?: "NONE"}" +
        "\ngeneration=${generation ?: "NONE"}\nlastGesture=${lastGesture ?: "NONE"}" +
        (reason?.let { "\nreason=$it" } ?: "") + (plannerFailure?.let { "\nfailure=$it" } ?: "") +
        (executionFailure?.let { "\nfailure=$it" } ?: "") + (perceptionFailure?.let { "\nfailure=$it" } ?: "") +
        (question?.let { "\n$it" } ?: "") + "\nApp effect NOT VERIFIED"
}

/** Main-thread application/runtime boundary. No nodes, screenshots, projections or history storage. */
interface V2AgentPort {
    fun privacyFailure(): AgentReason? = null
    fun initialPerceive(target: String, callback: (AgentPerception) -> Unit) {
        callback(AgentPerception(failure = PerceptionFailure.SERVICE_NOT_CONNECTED))
    }
    fun screen(): AgentScreen?
    fun available(): Boolean
    fun conflict(): Boolean
    fun targetSafe(): Boolean
    fun postActionSafety(): AgentWindowSafety
    fun plan(goal: String, callback: (ScreenPlannerResult) -> Unit)
    fun execute(result: ScreenPlannerResult, callback: (ClickReport) -> Unit)
    fun perceive(target: String, phase: (Boolean) -> Unit, callback: (AgentPerception) -> Unit)
    fun timeout(ms: Long, callback: () -> Unit): () -> Unit
    fun cancelWork()
    fun now(): Long
}

/** Explicit bounded transitions, one operation at a time. Transport remains the existing V2 executor. */
class V2AgentController(private val port: V2AgentPort, private val changed: (AgentStatus) -> Unit = {}) {
    var status = AgentStatus(); private set
    val active get() = status.state in setOf(AgentState.ARMED, AgentState.PLANNING, AgentState.WAITING_FOR_TARGET,
        AgentState.EXECUTING, AgentState.WAITING_FOR_STABILITY, AgentState.PERCEIVING)
    private val observingTransition get() = status.state in setOf(AgentState.WAITING_FOR_STABILITY, AgentState.PERCEIVING)
    val requiresTarget get() = active && status.steps > 0 && !observingTransition && status.state != AgentState.EXECUTING
    private var serial = 0L
    private var operation = 0L
    private var goal: String? = null
    private var screen: AgentScreen? = null
    private var started = 0L
    private var deadlineCancel: (() -> Unit)? = null
    private val records = mutableListOf<AgentStep>()
    fun records(): List<AgentStep> = records.toList()
    private fun publish(value: AgentStatus) { status = value.copy(elapsedMs = (port.now() - started).coerceAtLeast(0)); changed(status) }
    private fun state(value: AgentState) = publish(status.copy(state = value))

    fun start(text: String, targetPackage: String? = null): Boolean {
        if (active) return false
        records.clear()
        val initial = if (targetPackage == null) port.screen() else null
        val invalid = when {
            !port.available() -> AgentReason.SERVICE_UNAVAILABLE
            port.conflict() -> AgentReason.SESSION_CONFLICT
            text.isBlank() || text.length > 2048 || text.any(Char::isISOControl) || com.echoflow.ai.PrivacyProjection.safeText(text) == null -> AgentReason.INVALID_GOAL
            targetPackage == null && port.privacyFailure() != null -> port.privacyFailure()
            targetPackage == null && (initial == null || initial.runId <= 0 || initial.generation <= 0) -> AgentReason.INVALID_INITIAL_SCREEN
            targetPackage != null && !targetPackage.matches(Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+")) -> AgentReason.INVALID_INITIAL_SCREEN
            else -> null
        }
        started = port.now()
        publish(AgentStatus(sessionId = ++serial, state = AgentState.ARMED))
        if (invalid != null) { finish(AgentState.FAILED, invalid); return false }
        goal = text.trim(); screen = initial; started = port.now()
        if (targetPackage != null) {
            val key = begin(45_000)
            port.initialPerceive(targetPackage) { value ->
                if (!matches(key) || status.state != AgentState.ARMED) return@initialPerceive
                if (!environment()) return@initialPerceive
                val next = value.screen
                if (value.failure != null || next == null || value.stabilityTimeout) {
                    publish(status.copy(perceptionFailure = value.failure))
                    finish(AgentState.FAILED, when (value.failure) {
                        PerceptionFailure.PROTECTED_APP -> AgentReason.PROTECTED_APP
                        PerceptionFailure.SENSITIVE_STATE -> AgentReason.SENSITIVE_STATE
                        PerceptionFailure.PROJECTION_PRIVACY_BLOCKED -> AgentReason.PROJECTION_PRIVACY_BLOCKED
                        else -> if (value.stabilityTimeout) AgentReason.STABILITY_TIMEOUT else AgentReason.PERCEPTION_FAILED
                    }); return@initialPerceive
                }
                if (next.targetPackage != targetPackage || next.runId <= 0 || next.generation <= 0 || next.windowId < 0) {
                    finish(AgentState.FAILED, AgentReason.INVALID_INITIAL_SCREEN); return@initialPerceive
                }
                screen = next
                requestPlan()
            }
        } else requestPlan()
        return true
    }
    fun stop() { if (active) finish(AgentState.CANCELLED, AgentReason.USER_CANCELLED) }
    fun privacyStop(reason: PerceptionFailure) {
        if (active) finish(AgentState.FAILED, when (reason) {
            PerceptionFailure.PROTECTED_APP -> AgentReason.PROTECTED_APP
            PerceptionFailure.SENSITIVE_STATE -> AgentReason.SENSITIVE_STATE
            PerceptionFailure.PROJECTION_PRIVACY_BLOCKED -> AgentReason.PROJECTION_PRIVACY_BLOCKED
            else -> AgentReason.STALE_RUN
        })
    }
    fun serviceLost() { if (active) finish(AgentState.FAILED, AgentReason.SERVICE_UNAVAILABLE) }
    fun checkEnvironment() {
        if (!active) return
        if (port.privacyFailure() != null) finish(AgentState.FAILED, port.privacyFailure()!!)
        else if (port.conflict()) finish(AgentState.FAILED, AgentReason.SESSION_CONFLICT)
        else if (observingTransition) {
            val safety = port.postActionSafety()
            publish(status.copy(transition = status.transition?.copy(windowSafety = safety)))
            if (!safety.accepted) {
                val reason = if (!safety.sameTargetPackage) AgentReason.POST_ACTION_FOREIGN_WINDOW else AgentReason.POST_ACTION_UNSAFE_WINDOW
                publish(status.copy(transition = status.transition?.copy(sameTargetPackage = safety.sameTargetPackage,
                    coveringWindowSafe = safety.coveringWindowSafe, privacySafe = safety.privacySafe, rejection = reason)))
                finish(AgentState.FAILED, reason)
            }
        }
        else if (requiresTarget && !port.targetSafe()) finish(AgentState.FAILED, AgentReason.STALE_WINDOW)
    }
    private fun environment(): Boolean {
        checkEnvironment()
        if (!active) return false
        if (port.now() - started >= SESSION_TIMEOUT_MS) { finish(AgentState.FAILED, AgentReason.SESSION_TIMEOUT); return false }
        if (!port.available()) { finish(AgentState.FAILED, AgentReason.SERVICE_UNAVAILABLE); return false }
        return true
    }
    private fun begin(ms: Long): Pair<Long, Long> {
        deadlineCancel?.invoke()
        val key = status.sessionId to ++operation
        deadlineCancel = port.timeout(minOf(ms, (SESSION_TIMEOUT_MS - (port.now() - started)).coerceAtLeast(1))) {
            if (matches(key)) finish(AgentState.FAILED, when (status.state) {
                AgentState.ARMED -> AgentReason.PERCEPTION_TIMEOUT
                AgentState.PLANNING -> AgentReason.PLANNER_TIMEOUT
                AgentState.WAITING_FOR_STABILITY -> AgentReason.STABILITY_TIMEOUT
                AgentState.PERCEIVING -> AgentReason.PERCEPTION_TIMEOUT
                else -> AgentReason.EXECUTION_TIMEOUT
            })
        }
        return key
    }
    private fun matches(key: Pair<Long, Long>) = active && status.sessionId == key.first && operation == key.second
    private fun requestPlan() {
        if (!environment()) return
        if (status.plannerCalls >= MAX_PLANNER_CALLS) { finish(AgentState.STOPPED, AgentReason.PLANNER_CALL_LIMIT_REACHED); return }
        val expected = screen!!
        if (port.screen() != expected) { finish(AgentState.FAILED, AgentReason.STALE_RUN); return }
        publish(status.copy(state = AgentState.PLANNING, plannerCalls = status.plannerCalls + 1,
            lastRunId = expected.runId, generation = expected.generation))
        val key = begin(20_000)
        port.plan(goal!!) { result -> onPlan(key, expected, result) }
    }
    private fun onPlan(key: Pair<Long, Long>, expected: AgentScreen, result: ScreenPlannerResult) {
        if (!matches(key) || status.state != AgentState.PLANNING) return
        if (!environment()) return
        if (port.screen() != expected) { finish(AgentState.FAILED, AgentReason.STALE_RUN); return }
        val value = result.result
        if (value is PlannerResult.Failed) {
            publish(status.copy(plannerFailure = value.reason)); finish(AgentState.FAILED, when (value.reason) {
                PlannerFailure.PROTECTED_APP -> AgentReason.PROTECTED_APP
                PlannerFailure.SENSITIVE_STATE -> AgentReason.SENSITIVE_STATE
                PlannerFailure.PROJECTION_PRIVACY_BLOCKED -> AgentReason.PROJECTION_PRIVACY_BLOCKED
                else -> AgentReason.PLANNER_FAILED
            }); return
        }
        if (result.request?.runId != expected.runId) { finish(AgentState.FAILED, AgentReason.STALE_RUN); return }
        if (result.request.generation != expected.generation) { finish(AgentState.FAILED, AgentReason.STALE_GENERATION); return }
        val proposal = (value as PlannerResult.Validated).proposal
        val action = when (proposal) { is PlannerProposal.Click -> "CLICK"; PlannerProposal.Done -> "DONE";
            is PlannerProposal.AskUser -> "ASK_USER"; is PlannerProposal.Scroll -> "SCROLL" }
        publish(status.copy(lastAction = action, lastElementId = (proposal as? PlannerProposal.Click)?.elementId))
        records += AgentStep(status.plannerCalls, expected.runId, expected.generation, action, status.lastElementId)
        when (proposal) {
            PlannerProposal.Done -> finish(AgentState.COMPLETED, AgentReason.DONE)
            is PlannerProposal.AskUser -> {
                if (proposal.message.isBlank() || proposal.message.any(Char::isISOControl) ||
                    com.echoflow.ai.PrivacyProjection.safeText(proposal.message) == null) {
                    publish(status.copy(plannerFailure = PlannerFailure.INVALID_FIELDS)); finish(AgentState.FAILED, AgentReason.PLANNER_FAILED)
                } else { publish(status.copy(question = proposal.message)); finish(AgentState.STOPPED, AgentReason.ASK_USER) }
            }
            is PlannerProposal.Scroll -> finish(AgentState.STOPPED, AgentReason.NEEDS_SCROLL)
            is PlannerProposal.Click -> {
                if (proposal.elementId !in result.request.elementIds) {
                    publish(status.copy(plannerFailure = PlannerFailure.INVALID_ELEMENT_ID)); finish(AgentState.FAILED, AgentReason.PLANNER_FAILED); return
                }
                if (status.steps >= MAX_STEPS) { finish(AgentState.STOPPED, AgentReason.STEP_LIMIT_REACHED); return }
                state(AgentState.WAITING_FOR_TARGET)
                val execution = begin(15_000)
                port.execute(result) { report -> onExecution(execution, expected, report) }
            }
        }
    }
    private fun onExecution(key: Pair<Long, Long>, expected: AgentScreen, report: ClickReport) {
        if (!matches(key) || status.state !in setOf(AgentState.WAITING_FOR_TARGET, AgentState.EXECUTING)) return
        if (!environment()) return
        publish(status.copy(lastGesture = report.gesture, executionFailure = report.failure))
        if (report.failure != null || report.gesture in setOf(ClickGesture.CANCELLED, ClickGesture.FAILED)) {
            finish(AgentState.FAILED, AgentReason.EXECUTION_FAILED); return
        }
        if (report.runId != expected.runId || report.elementId != status.lastElementId) {
            finish(AgentState.FAILED, AgentReason.STALE_RUN); return
        }
        if (report.generation != expected.generation) { finish(AgentState.FAILED, AgentReason.STALE_GENERATION); return }
        when (report.gesture) {
            ClickGesture.ARMED -> state(AgentState.WAITING_FOR_TARGET)
            ClickGesture.DISPATCHED -> state(AgentState.EXECUTING)
            ClickGesture.COMPLETED -> {
                publish(status.copy(steps = status.steps + 1))
                records[records.lastIndex] = records.last().copy(gesture = ClickGesture.COMPLETED)
                if (status.steps >= MAX_STEPS) { finish(AgentState.STOPPED, AgentReason.STEP_LIMIT_REACHED); return }
                publish(status.copy(state = AgentState.WAITING_FOR_STABILITY, transition = AgentTransition(expected.runId)))
                if (!environment()) return
                val perception = begin(45_000)
                port.perceive(expected.targetPackage, { ocr ->
                    if (matches(perception) && ocr && status.state == AgentState.WAITING_FOR_STABILITY) state(AgentState.PERCEIVING)
                }) { value -> onPerception(perception, expected, value) }
            }
            else -> Unit
        }
    }
    private fun onPerception(key: Pair<Long, Long>, previous: AgentScreen, result: AgentPerception) {
        if (!matches(key) || status.state !in setOf(AgentState.WAITING_FOR_STABILITY, AgentState.PERCEIVING)) return
        if (!environment()) return
        publish(status.copy(transition = status.transition?.copy(nextRunId = result.screen?.runId,
            windowIdentityMatch = result.windowIdentityMatch, sameTargetPackage = result.safety?.sameTargetPackage,
            coveringWindowSafe = result.safety?.coveringWindowSafe, privacySafe = result.safety?.privacySafe, windowSafety = result.safety)))
        if (result.safety?.accepted == false) {
            publish(status.copy(perceptionFailure = result.failure))
            finish(AgentState.FAILED, if (result.safety.sameTargetPackage) AgentReason.POST_ACTION_UNSAFE_WINDOW else AgentReason.POST_ACTION_FOREIGN_WINDOW)
            return
        }
        if (result.stabilityTimeout) { finish(AgentState.FAILED, AgentReason.STABILITY_TIMEOUT); return }
        val next = result.screen
        if (result.failure != null || next == null) {
            publish(status.copy(perceptionFailure = result.failure)); finish(AgentState.FAILED, when (result.failure) {
                PerceptionFailure.PROTECTED_APP -> AgentReason.PROTECTED_APP
                PerceptionFailure.SENSITIVE_STATE -> AgentReason.SENSITIVE_STATE
                PerceptionFailure.PROJECTION_PRIVACY_BLOCKED -> AgentReason.PROJECTION_PRIVACY_BLOCKED
                else -> AgentReason.PERCEPTION_FAILED
            }); return
        }
        if (next.runId <= previous.runId) { finish(AgentState.FAILED, AgentReason.STALE_RUN); return }
        if (next.generation <= 0) { finish(AgentState.FAILED, AgentReason.STALE_GENERATION); return }
        if (next.targetPackage != previous.targetPackage) {
            finish(AgentState.FAILED, AgentReason.POST_ACTION_FOREIGN_WINDOW); return
        }
        records[records.lastIndex] = records.last().copy(nextRunId = next.runId)
        publish(status.copy(nextRunId = next.runId, transition = AgentTransition(previous.runId, next.runId,
            next.windowId == previous.windowId, sameTargetPackage = true, coveringWindowSafe = true,
            privacySafe = true, transitionAccepted = true, windowSafety = result.safety)))
        screen = next; requestPlan()
    }
    private fun finish(state: AgentState, reason: AgentReason) {
        publish(status.copy(state = state, reason = reason, transition = status.transition?.let {
            if (!it.transitionAccepted && state != AgentState.COMPLETED) it.copy(rejection = reason) else it
        }))
        ++operation; deadlineCancel?.invoke(); deadlineCancel = null
        goal = null; screen = null; records.clear()
        port.cancelWork()
    }
    companion object { const val MAX_STEPS = 3; const val MAX_PLANNER_CALLS = 3; const val SESSION_TIMEOUT_MS = 180_000L }
}
