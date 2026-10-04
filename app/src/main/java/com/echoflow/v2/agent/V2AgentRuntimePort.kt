package com.echoflow.v2.agent

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.echoflow.accessibility.AccessibilityObservation
import com.echoflow.accessibility.AccessibilitySessionState
import com.echoflow.EchoFlowRuntime
import com.echoflow.v2.execution.*
import com.echoflow.v2.model.*
import com.echoflow.v2.planner.*
import kotlinx.coroutines.*

/** Application runtime-owned adapter. All callbacks delivered on main; no Activity/Android nodes retained. */
class V2AgentRuntimePort(private val runtime: EchoFlowRuntime, private val provider: V2Planner) : V2AgentPort {
    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var clickCallback: ((ClickReport) -> Unit)? = null
    private var expected: CaptureDiagnostics? = null
    private var initialListener: (() -> Unit)? = null
    private var capturing = false
    private var epoch = 0L
    var windowSafe: ((CaptureDiagnostics) -> Boolean)? = null
    var postWindowSafety: ((CaptureDiagnostics) -> AgentWindowSafety)? = null
    val readyToStart get() = job?.isCompleted != false && !capturing && !runtime.v2Click.busy && !runtime.visualPerception.isProcessing()
    private val planner = CurrentScreenPlanner(provider, runtime.visualPerception::plannerProjection)
    override fun now() = SystemClock.elapsedRealtime()
    override fun available() = runtime.v2Click.port != null && runtime.visualPerception.port != null
    override fun conflict() = runtime.replay.active || runtime.semantic.active || runtime.teaching.active ||
        AccessibilityObservation.sessions.state() is AccessibilitySessionState.Active
    override fun privacyFailure(): AgentReason? = when (
        (runtime.visualPerception.plannerProjection() as? PlannerProjectionResult.Unavailable)?.reason) {
        PlannerProjectionFailure.PROTECTED_APP -> AgentReason.PROTECTED_APP
        PlannerProjectionFailure.SENSITIVE_STATE -> AgentReason.SENSITIVE_STATE
        PlannerProjectionFailure.PROJECTION_PRIVACY_BLOCKED -> AgentReason.PROJECTION_PRIVACY_BLOCKED
        else -> null
    }
    /** Fresh startup reuses the working manual launch/binding/capture path exactly once. */
    override fun initialPerceive(target: String, callback: (AgentPerception) -> Unit) {
        val token = epoch
        val priorRun = runtime.visualPerception.currentRunId()
        capturing = true; expected = null
        val observe = {
            if (token == epoch && !runtime.visualPerception.isProcessing() &&
                runtime.visualPerception.currentRunId() > priorRun) {
                val value = runtime.visualPerception.lastResult()
                if (value != null) {
                    initialListener?.let(runtime.visualPerception::removePreviewListener); initialListener = null
                    capturing = false
                    if (value is VisualPerceptionResult.Failure) callback(AgentPerception(failure = value.reason))
                    else {
                        val success = value as VisualPerceptionResult.Success
                        expected = success.diagnostics
                        callback(AgentPerception(screen = screen(), failure = success.diagnostics?.contentSafetyFailure,
                            stabilityTimeout = success.diagnostics?.stability?.stabilityTimeout == true ||
                                success.diagnostics?.startup?.launchTimeout == true))
                    }
                }
            }
        }
        val listener: () -> Unit = {
            if (Looper.myLooper() == Looper.getMainLooper()) observe() else handler.post { observe() }
        }
        initialListener = listener
        runtime.visualPerception.addPreviewListener(listener)
        if (!runtime.visualPerception.captureOnce(target)) {
            initialListener?.let(runtime.visualPerception::removePreviewListener); initialListener = null
            capturing = false
            if (token == epoch) callback(AgentPerception(failure =
                (runtime.visualPerception.lastResult() as? VisualPerceptionResult.Failure)?.reason ?: PerceptionFailure.BUSY))
        }
    }
    override fun screen(): AgentScreen? {
        val projection = runtime.visualPerception.plannerProjection() as? PlannerProjectionResult.Ready ?: return null
        val result = runtime.visualPerception.lastResult() as? VisualPerceptionResult.Success ?: return null
        val d = result.diagnostics ?: return null
        if (!d.stability.stabilityReached || d.stability.stabilityTimeout || d.startup.launchTimeout) return null
        val pkg = result.graph.targetPackage ?: return null
        return AgentScreen(projection.view.runId, projection.view.generation, pkg, d.chosenWindowId ?: return null)
    }
    override fun targetSafe() = expected?.let { windowSafe?.invoke(it) } == true
    override fun postActionSafety() = expected?.let { postWindowSafety?.invoke(it) } ?: AgentWindowSafety(false, false)
    override fun plan(goal: String, callback: (ScreenPlannerResult) -> Unit) {
        if (job?.isActive == true || runtime.visualPerception.isProcessing() || runtime.v2Click.busy) {
            callback(ScreenPlannerResult(PlannerResult.Failed(PlannerFailure.STALE_RUN))); return
        }
        expected = (runtime.visualPerception.lastResult() as? VisualPerceptionResult.Success)?.diagnostics
        val token = epoch
        val task = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val result = try { withContext(Dispatchers.IO) { planner.plan(goal) } }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { ScreenPlannerResult(PlannerResult.Failed(PlannerFailure.BACKEND_UNAVAILABLE)) }
                if (token == epoch) callback(planner.revalidate(result))
            } finally { if (job === coroutineContext[Job]) job = null }
        }
        job = task; task.start()
    }
    /** Service transport decorator preserves the existing executor and callback ordering exactly. */
    fun observe(transport: V2ClickPort): V2ClickPort = object : V2ClickPort {
        override fun arm(ticket: ClickTicket, report: (ClickReport) -> Unit) {
            val token = epoch
            val receiver = clickCallback
            transport.arm(ticket) { value ->
                report(value)
                if (receiver != null) handler.post {
                    if (token == epoch && clickCallback === receiver) receiver(value)
                }
            }
        }
        override fun cancel() = transport.cancel()
    }
    override fun execute(result: ScreenPlannerResult, callback: (ClickReport) -> Unit) {
        val checked = planner.revalidate(result)
        if (checked.result is PlannerResult.Failed) {
            callback(ClickReport(failure = ClickFailure.STALE_RUN, elementId = (result.result as? PlannerResult.Validated)?.proposal.let {
                (it as? PlannerProposal.Click)?.elementId }, runId = result.request?.runId, generation = result.request?.generation)); return
        }
        clickCallback = callback
        runtime.v2Click.offer(checked)
        runtime.v2Click.execute()
        val report = runtime.v2Click.report ?: ClickReport(failure = ClickFailure.NO_PROPOSAL)
        callback(report)
    }
    override fun perceive(target: String, phase: (Boolean) -> Unit, callback: (AgentPerception) -> Unit) {
        clickCallback = null
        val d = expected ?: run { callback(AgentPerception(failure = PerceptionFailure.TARGET_CHANGED)); return }
        val token = epoch
        capturing = true
        val accepted = runtime.visualPerception.captureForAgent(target, d, { ocr ->
            if (token == epoch) phase(ocr)
        }) { value ->
            handler.post {
                if (token != epoch) return@post
                capturing = false
                if (value is VisualPerceptionResult.Failure) {
                    val diagnostics = value.diagnostics
                    callback(AgentPerception(failure = value.reason,
                        stabilityTimeout = diagnostics?.stability?.stabilityTimeout == true,
                        safety = diagnostics?.let { AgentWindowSafety.fromCapture(it, d.chosenWindowId,
                            it.chosenWindowId != null && it.rejectionReason == null) }, windowIdentityMatch = diagnostics?.chosenWindowId?.let { it == d.chosenWindowId }))
                }
                else {
                    val success = value as VisualPerceptionResult.Success
                    val timeout = success.diagnostics?.stability?.stabilityTimeout == true || success.diagnostics?.startup?.launchTimeout == true
                    if (timeout || success.diagnostics?.stability?.stabilityReached != true)
                        callback(AgentPerception(stabilityTimeout = true))
                    else { expected = success.diagnostics; callback(AgentPerception(screen = screen(),
                        failure = success.diagnostics?.contentSafetyFailure,
                        safety = success.diagnostics?.let { AgentWindowSafety.fromCapture(it, d.chosenWindowId, true) },
                        windowIdentityMatch = success.diagnostics?.chosenWindowId == d.chosenWindowId)) }
                }
            }
        }
        if (!accepted) { capturing = false; callback(AgentPerception(failure = PerceptionFailure.BUSY)) }
    }
    override fun timeout(ms: Long, callback: () -> Unit): () -> Unit {
        val task = Runnable { callback() }; handler.postDelayed(task, ms)
        return { handler.removeCallbacks(task) }
    }
    override fun cancelWork() {
        ++epoch; job?.cancel(); clickCallback = null; expected = null
        initialListener?.let(runtime.visualPerception::removePreviewListener); initialListener = null
        if (capturing) runtime.visualPerception.cancelCapture()
        capturing = false
        runtime.v2Click.invalidate()
    }
}
