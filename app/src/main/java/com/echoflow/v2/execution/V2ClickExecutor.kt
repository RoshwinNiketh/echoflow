package com.echoflow.v2.execution

import com.echoflow.accessibility.*
import com.echoflow.safety.*
import com.echoflow.v2.model.*
import com.echoflow.v2.perception.CaptureSafetyGate
import com.echoflow.v2.planner.*
import java.util.Collections
import java.util.UUID

enum class ClickFailure { NO_PROPOSAL, UNSUPPORTED_ACTION, STALE_RUN, TARGET_MISSING, INVALID_BOUNDS,
    SERVICE_UNAVAILABLE, SAFETY_BLOCKED, EXECUTION_CONFLICT, TARGET_UNVERIFIED, CANCELLED, DISPATCH_FAILED,
    TARGET_UNVERIFIED_AMBIGUOUS, TARGET_UNVERIFIED_NO_MATCH, TARGET_NOT_CLICKABLE,
    STALE_RUN_ID, STALE_GENERATION, STALE_WINDOW, DEADLINE_EXPIRED }
enum class ClickGesture { ARMED, DISPATCHED, COMPLETED, CANCELLED, FAILED }
data class ClickReport(val failure: ClickFailure? = null, val gesture: ClickGesture? = null,
    val elementId: Int? = null, val runId: Long? = null, val generation: Long? = null) {
    fun describe(): String = "V2 CLICK EXECUTION\n" +
        (failure?.let { "failure=$it\n" } ?: "") + (gesture?.let { "gesture=$it\n" } ?: "") +
        (elementId?.let { "elementId=$it\nrunId=$runId\ngeneration=$generation\n" } ?: "") +
        "App effect NOT VERIFIED"
}

/** Local authority only. Never serialized, persisted, logged or sent to a model. */
class ClickTicket internal constructor(val request: PlannerScreenRequest, val elementId: Int,
    val graph: VisualUiGraph, val diagnostics: CaptureDiagnostics) {
    internal val token = UUID.randomUUID().toString()
}
interface V2ClickPort {
    fun arm(ticket: ClickTicket, report: (ClickReport) -> Unit)
    fun cancel()
}

/** Ephemeral center point is created only at the local action boundary. */
internal data class LocalClickPoint(val x: Float, val y: Float)
internal object V2ClickGuard {
    fun resolve(ticket: ClickTicket, current: VisualPerceptionResult.Success?,
        projection: PlannerProjectionResult): ClickFailure? {
        if (current != null && current.run.runId != ticket.request.runId) return ClickFailure.STALE_RUN_ID
        if (current?.diagnostics?.startup?.targetWindowGeneration?.let { it != ticket.request.generation } == true)
            return ClickFailure.STALE_GENERATION
        if (current?.diagnostics?.chosenWindowId?.let { it != ticket.diagnostics.chosenWindowId } == true)
            return ClickFailure.STALE_WINDOW
        val ready = projection as? PlannerProjectionResult.Ready ?: return ClickFailure.STALE_RUN
        if (ready.view.runId != ticket.request.runId) return ClickFailure.STALE_RUN_ID
        if (ready.view.generation != ticket.request.generation) return ClickFailure.STALE_GENERATION
        if (current == null ||
            ready.view.compactJson() != ticket.request.projectionJson || current.graph != ticket.graph ||
            current.diagnostics != ticket.diagnostics) return ClickFailure.STALE_RUN
        if (ticket.elementId !in ticket.request.elementIds) return ClickFailure.TARGET_MISSING
        val element = current.graph.elements.singleOrNull { it.id == ticket.elementId } ?: return ClickFailure.TARGET_MISSING
        return if (point(element.bounds, current.graph) == null) ClickFailure.INVALID_BOUNDS else null
    }

    fun point(bounds: VisualRect, graph: VisualUiGraph): LocalClickPoint? {
        if (bounds.isEmpty || graph.screenWidth <= 0 || graph.screenHeight <= 0 || bounds.left < 0 || bounds.top < 0 ||
            bounds.right > graph.screenWidth || bounds.bottom > graph.screenHeight ||
            bounds.left < graph.captureBounds.left || bounds.top < graph.captureBounds.top ||
            bounds.right > graph.captureBounds.right || bounds.bottom > graph.captureBounds.bottom) return null
        val point = LocalClickPoint(bounds.centerX, bounds.centerY)
        return point.takeIf { bounds.contains(it.x, it.y) && it.x >= 0 && it.y >= 0 &&
            it.x < graph.screenWidth && it.y < graph.screenHeight }
    }

    /** Optional diagnostic/fixture helper. Production CLICK uses visual authority and privacy instead. */
    fun ground(ticket: ClickTicket, snapshot: AccessibilitySnapshot?, session: AccessibilitySessionState.Active,
        now: Long): ClickFailure? = grounding(ticket, snapshot, session, now).failure

    fun grounding(ticket: ClickTicket, snapshot: AccessibilitySnapshot?, session: AccessibilitySessionState.Active,
        now: Long): ClickGrounding {
        privacy(ticket, snapshot, session, now)?.let { return ClickGrounding(failure = it) }
        return V2TargetGrounding.resolve(ticket, snapshot!!)
    }

    /** Mandatory safety evidence, independent of OCR/accessibility semantic identity. */
    fun privacy(ticket: ClickTicket, snapshot: AccessibilitySnapshot?, session: AccessibilitySessionState.Active,
        now: Long): ClickFailure? {
        val pkg = ticket.graph.targetPackage ?: return ClickFailure.SAFETY_BLOCKED
        if (SafetyGate.evaluate(snapshot, session.sessionId, pkg, now) != SafetyDecision.ALLOW)
            return ClickFailure.SAFETY_BLOCKED
        val privacy = CaptureSafetyGate.evaluate(snapshot, session.sessionId, pkg, now)
        if (privacy.decision != CaptureSafetyDecision.ALLOW_LOCAL_PERCEPTION || privacy.editableNodeCount != 0 ||
            privacy.sensitiveNodeCount != 0 || privacy.dataSensitiveNodeCount != 0)
            return ClickFailure.SAFETY_BLOCKED
        return null
    }

    fun visual(ticket: ClickTicket, snapshot: AccessibilitySnapshot?, session: AccessibilitySessionState.Active,
        now: Long): VisualClickCheck = privacy(ticket, snapshot, session, now)?.let { VisualClickCheck(failure = it) }
        ?: V2VisualClickAuthority.locate(ticket)
}

/** Main-thread coordinator. Only a real validated CLICK can create a one-use authority ticket. */
class V2ClickExecutor(private val current: () -> VisualPerceptionResult.Success?,
    private val projection: () -> PlannerProjectionResult, private val conflict: () -> Boolean) {
    var port: V2ClickPort? = null
    private var pending: ClickTicket? = null
    private var active: ClickTicket? = null
    private var lastOffered: ScreenPlannerResult? = null
    var report: ClickReport? = null; private set
    val busy: Boolean get() = active != null

    fun offer(value: ScreenPlannerResult) {
        invalidate()
        report = null
        if (value === lastOffered) return
        lastOffered = value
        val click = (value.result as? PlannerResult.Validated)?.proposal as? PlannerProposal.Click ?: return
        val request = value.request ?: return
        val source = current() ?: return
        val diagnostic = source.diagnostics ?: return
        val ticket = ClickTicket(request, click.elementId,
            source.graph.copy(elements = Collections.unmodifiableList(ArrayList(source.graph.elements))), diagnostic)
        if (V2ClickGuard.resolve(ticket, source, projection()) == null) pending = ticket
    }
    fun canExecute(): Boolean = pending?.let { V2ClickGuard.resolve(it, current(), projection()) == null } == true && !busy
    fun authorized(ticket: ClickTicket): Boolean = active === ticket
    internal fun identityState(ticket: ClickTicket): Pair<Boolean?, Boolean?> {
        val source = current()
        return source?.run?.runId?.let { it == ticket.request.runId } to
            source?.diagnostics?.startup?.targetWindowGeneration?.let { it == ticket.request.generation }
    }
    fun check(ticket: ClickTicket): ClickFailure? = if (!authorized(ticket)) ClickFailure.CANCELLED
        else if (conflict()) ClickFailure.EXECUTION_CONFLICT else V2ClickGuard.resolve(ticket, current(), projection())

    fun execute() {
        if (busy) return // A repeated button event cannot cancel or replay an already armed attempt.
        val ticket = pending
        pending = null // Consume before every check, including failures and a missing service.
        if (ticket == null) { report = ClickReport(failure = ClickFailure.NO_PROPOSAL); return }
        active = ticket
        val failure = check(ticket) ?: if (port == null) ClickFailure.SERVICE_UNAVAILABLE else null
        if (failure != null) {
            val (run, generation) = identityState(ticket)
            V2ClickDiagnostics.event("PRECHECK", failure, ticket, 0, visual = VisualClickState(
                runCurrent = run, generationCurrent = generation, serviceReady = if (port == null) false else null))
            report = result(ticket, failure = failure); active = null; return
        }
        report = result(ticket, gesture = ClickGesture.ARMED)
        try {
            port!!.arm(ticket) { value ->
                if (active === ticket) {
                    report = value
                    if (value.gesture != ClickGesture.DISPATCHED) active = null
                }
            }
        } catch (_: RuntimeException) { report = result(ticket, failure = ClickFailure.DISPATCH_FAILED); active = null; port?.cancel() }
    }
    fun invalidate() {
        pending = null
        if (active != null) {
            report = result(active!!, failure = ClickFailure.CANCELLED)
            active = null; port?.cancel()
        }
    }
    internal fun result(ticket: ClickTicket, failure: ClickFailure? = null, gesture: ClickGesture? = null) =
        ClickReport(failure, gesture, ticket.elementId, ticket.request.runId, ticket.request.generation)
}
