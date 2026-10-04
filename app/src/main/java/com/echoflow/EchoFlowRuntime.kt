package com.echoflow

import android.content.Context
import android.os.SystemClock
import com.echoflow.replay.*
import com.echoflow.recording.*
import com.echoflow.storage.FlowRepository
import com.echoflow.accessibility.AccessibilityObservation
import com.echoflow.accessibility.ObservationDiagnostics
import com.echoflow.reporting.HandoffSignal
import com.echoflow.reporting.HandoffSignalPort
import com.echoflow.ai.AiProvider
import com.echoflow.ai.GeminiAiProvider
import com.echoflow.ai.SemanticGoalResolution
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/** Shared domain state. A new process restores flows/reports, never observation or automation. */
class EchoFlowRuntime private constructor(context: Context) {
    val protectedApps = com.echoflow.v2.privacy.ProtectedAppsRepository(
        com.echoflow.v2.privacy.PreferenceProtectedAppsStore(context))
    val visualPerception = com.echoflow.v2.runtime.VisualPerceptionRuntime(protectedApps::isProtected, context.packageName)
    val diagnostics = ObservationDiagnostics()
    val repository = FlowRepository(File(context.filesDir, "flows-v3.json"))
    var actionPort: PlatformActionPort? = null
    var teachingPort: TeachingRelayPort? = null
    var handoffPort: HandoffSignalPort? = null
    var wake: (() -> Unit)? = null
    var persistenceError: String? = null; private set
    /** Depends on AiProvider only; missing Firebase configuration yields explicit Unavailable results. */
    val ai: AiProvider = GeminiAiProvider(context)
    private val aiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val replay = ReplayCoordinator(object : PlatformActionPort {
        override fun dispatch(request: ActionRequest, complete: (Boolean) -> Unit) {
            actionPort?.dispatch(request, complete) ?: complete(false)
        }
        override fun dispatchChecked(request: ActionRequest, complete: (ActionDispatchResult) -> Unit) {
            actionPort?.dispatchChecked(request, complete) ?: complete(ActionDispatchResult.Rejected)
        }
    }, SystemClock::elapsedRealtime, System::currentTimeMillis) { log ->
        HandoffSignal.notify(log, handoffPort)
        try { repository.record(log) } catch (_: Exception) { persistenceError = "Run report could not be stored" }
        finally { AccessibilityObservation.sessions.stop() }
    }
    val semantic = SemanticCoordinator(object : PlatformActionPort {
        override fun dispatch(request: ActionRequest, complete: (Boolean) -> Unit) {
            actionPort?.dispatch(request, complete) ?: complete(false)
        }
        override fun dispatchChecked(request: ActionRequest, complete: (ActionDispatchResult) -> Unit) {
            actionPort?.dispatchChecked(request, complete) ?: complete(ActionDispatchResult.Rejected)
        }
    }, SystemClock::elapsedRealtime, System::currentTimeMillis, SemanticGoalGrounder { request, result ->
        // Result is delivered on the main thread, like every snapshot tick; the coordinator validates generation.
        aiScope.launch {
            result(try { ai.resolveSemanticGoal(request) } catch (e: CancellationException) { throw e }
                catch (_: Exception) { SemanticGoalResolution.Unavailable("AI request failed; no action authorized") })
        }
    }) { log ->
        HandoffSignal.notify(log, handoffPort)
        try { repository.record(log) } catch (_: Exception) { persistenceError = "Run report could not be stored" }
        finally { AccessibilityObservation.sessions.stop() }
    }
    val teaching = TeachingCoordinator(object : TeachingRelayPort {
        override fun removeOverlay(): Boolean = teachingPort?.removeOverlay() ?: true
        override fun relay(token: String, gesture: PhysicalGesture, completed: (Boolean) -> Unit) {
            teachingPort?.relay(token, gesture, completed) ?: completed(false)
        }
    }, SystemClock::elapsedRealtime, System::currentTimeMillis, diagnostics)
    val v2Click = com.echoflow.v2.execution.V2ClickExecutor(
        { visualPerception.lastResult() as? com.echoflow.v2.model.VisualPerceptionResult.Success },
        visualPerception::plannerProjection,
        { replay.active || semantic.active || teaching.active || visualPerception.isProcessing() ||
            AccessibilityObservation.sessions.state() is com.echoflow.accessibility.AccessibilitySessionState.Active })
    init { visualPerception.addPreviewListener { v2Click.invalidate() } }
    val v2AgentPort = com.echoflow.v2.agent.V2AgentRuntimePort(this, com.echoflow.v2.planner.V2GeminiPlanner(context))
    val v2Agent = com.echoflow.v2.agent.V2AgentController(v2AgentPort) { com.echoflow.v2.agent.V2AgentDiagnostics.event(it) }
    init {
        protectedApps.addListener(visualPerception::protectionChanged)
        val privacyHandler = android.os.Handler(android.os.Looper.getMainLooper())
        visualPerception.privacyInvalidated = { reason ->
            val cancel = Runnable { v2Agent.privacyStop(reason); v2AgentPort.cancelWork() }
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) cancel.run()
            else privacyHandler.post(cancel)
        }
    }
    companion object {
        private var instance: EchoFlowRuntime? = null
        @Synchronized fun get(context: Context) = instance ?: EchoFlowRuntime(context.applicationContext).also { instance = it }
    }
}
