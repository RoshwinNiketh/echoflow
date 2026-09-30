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
import java.io.File

/** Shared domain state. A new process restores flows/reports, never observation or automation. */
class EchoFlowRuntime private constructor(context: Context) {
    val diagnostics = ObservationDiagnostics()
    val repository = FlowRepository(File(context.filesDir, "flows-v3.json"))
    var actionPort: PlatformActionPort? = null
    var teachingPort: TeachingRelayPort? = null
    var handoffPort: HandoffSignalPort? = null
    var wake: (() -> Unit)? = null
    var persistenceError: String? = null; private set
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
    }, SystemClock::elapsedRealtime, System::currentTimeMillis) { log ->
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
    companion object {
        private var instance: EchoFlowRuntime? = null
        @Synchronized fun get(context: Context) = instance ?: EchoFlowRuntime(context.applicationContext).also { instance = it }
    }
}
