package com.echoflow.v2.agent

import android.util.Log

internal object V2AgentDiagnostics {
    fun text(s: AgentStatus) = "sessionId=${s.sessionId} state=${s.state} step=${s.steps} plannerCalls=${s.plannerCalls} " +
        "runId=${s.lastRunId ?: "NONE"} generation=${s.generation ?: "NONE"} action=${s.lastAction ?: "NONE"} " +
        "elementId=${s.lastElementId ?: "NONE"} gesture=${s.lastGesture ?: "NONE"} reason=${s.reason ?: "NONE"} " +
        "nextRunId=${s.nextRunId ?: "NONE"} elapsedMs=${s.elapsedMs} " +
        "plannerFailure=${s.plannerFailure ?: "NONE"} executionFailure=${s.executionFailure ?: "NONE"} perceptionFailure=${s.perceptionFailure ?: "NONE"}" +
        (s.transition?.let { " previousRunId=${it.previousRunId} transitionNextRunId=${it.nextRunId ?: "NONE"}" +
            " windowIdentityMatch=${it.windowIdentityMatch ?: "NOT_CHECKED"} sameTargetPackage=${it.sameTargetPackage ?: "NOT_CHECKED"}" +
            " coveringWindowSafe=${it.coveringWindowSafe ?: "NOT_CHECKED"} privacySafe=${it.privacySafe ?: "NOT_CHECKED"}" +
            " transitionAccepted=${it.transitionAccepted} transitionRejection=${it.rejection ?: "NONE"}" +
            (it.windowSafety?.let { w -> " topWindowSameTargetApp=${w.stack.topWindowSameTargetApp}" +
                " coveringWindowCount=${w.stack.coveringWindowCount} sameTargetCoveringCount=${w.stack.sameTargetCoveringCount}" +
                " foreignCoveringCount=${w.stack.foreignCoveringCount} unknownCoveringCount=${w.stack.unknownCoveringCount}" +
                " canonicalWindowRebound=${w.canonicalWindowRebound} newWindowSafetyPassed=${w.newWindowSafetyPassed}" +
                " secureWindowDetected=${w.secureWindowDetected} windowReason=${w.windowReason ?: "NONE"}" +
                " captureRejection=${w.captureRejection ?: "NONE"}" } ?: "") } ?: "")
    fun event(s: AgentStatus) { try { Log.d("EchoFlowV2Agent", text(s)) } catch (_: Exception) {} }
}
