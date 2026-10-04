package com.echoflow.v2.execution

import android.util.Log
import com.echoflow.v2.model.CaptureRejection

/** Fixed codes/counts only: no node labels, paths, bounds, coordinates, tokens or exception prose. */
internal object V2ClickDiagnostics {
    fun event(stage: String, failure: ClickFailure?, ticket: ClickTicket, elapsedMs: Long,
        grounding: ClickGrounding? = null, windowReason: CaptureRejection? = null, visual: VisualClickState? = null) {
        try { Log.d("EchoFlowV2Click", text(stage, failure, ticket, elapsedMs, grounding, windowReason, visual)) } catch (_: Exception) { }
    }

    internal fun text(stage: String, failure: ClickFailure?, ticket: ClickTicket, elapsedMs: Long,
        grounding: ClickGrounding? = null, windowReason: CaptureRejection? = null, visual: VisualClickState? = null): String =
            "stage=$stage failure=${failure ?: "NONE"} elementId=${ticket.elementId} " +
            "runId=${ticket.request.runId} generation=${ticket.request.generation} elapsedMs=$elapsedMs " +
            "authorityMode=VISUAL diagnosticOnly=${grounding != null} " +
            "visualBboxValid=${visual?.visualBboxValid ?: "UNKNOWN"} visualCenterValid=${visual?.visualCenterValid ?: "UNKNOWN"} " +
            "runCurrent=${visual?.runCurrent ?: "UNKNOWN"} generationCurrent=${visual?.generationCurrent ?: "UNKNOWN"} " +
            "windowSafe=${visual?.windowSafe ?: "UNKNOWN"} privacySafe=${visual?.privacySafe ?: "UNKNOWN"} serviceReady=${visual?.serviceReady ?: "UNKNOWN"} " +
            "gestureDispatchAttempted=${visual?.gestureDispatchAttempted ?: false} gestureCallbackOutcome=${visual?.gestureCallbackOutcome ?: "NONE"} " +
            (if (grounding == null) "" else
            "labelCount=${grounding?.labelCount ?: 0} candidateCount=${grounding?.candidateCount ?: 0} " +
            "anchorCount=${grounding?.anchorCount ?: 0} matchedAnchorCount=${grounding?.matchedAnchorCount ?: 0} " +
            "selectedGroupId=${grounding?.groupId ?: "NONE"} rawMatchingCount=${grounding?.rawMatchingCount ?: 0} " +
            "remainingCandidateCount=${grounding?.remainingCandidateCount ?: 0} usableAnchorCount=${grounding?.usableAnchorCount ?: 0} " +
            "duplicatesCoalesced=${grounding?.duplicatesCoalesced ?: false} refusal=${grounding?.refusal ?: "NONE"} " +
            "groundingMode=${if (grounding?.geometry != null) "GEOMETRIC" else "SEMANTIC"} " +
            "geometryCenterCount=${grounding?.geometry?.centerCount ?: 0} geometryOverlapCount=${grounding?.geometry?.overlapCount ?: 0} " +
            "geometryFinalCount=${grounding?.geometry?.finalCount ?: 0} groupRegionContributed=${grounding?.geometry?.groupRegionContributed ?: false} " +
            "geometryUniqueWinner=${grounding?.geometry?.uniqueWinner ?: false} geometryReason=${grounding?.geometry?.reason ?: "NONE"} " +
            "groundedCandidateCount=${if (grounding?.overlap != null) 1 else 0} overlappingNodeCount=${grounding?.overlap?.overlappingNodeCount ?: 0} " +
            "canonicalOverlappingActionCount=${grounding?.overlap?.canonicalOverlappingActionCount ?: 0} " +
            "sameOwnerOverlapCount=${grounding?.overlap?.sameOwnerOverlapCount ?: 0} distinctOwnerOverlapCount=${grounding?.overlap?.distinctOwnerOverlapCount ?: 0} " +
            "ancestorDescendantCoalescedCount=${grounding?.overlap?.ancestorDescendantCoalescedCount ?: 0} " +
            "duplicateDescriptorPathCoalescedCount=${grounding?.overlap?.duplicateDescriptorPathCoalescedCount ?: 0} " +
            "finalDistinctActionableOverlapCount=${grounding?.overlap?.finalDistinctActionableOverlapCount ?: 0} overlapReason=${grounding?.overlap?.reason ?: "NONE"} " +
            "distinctAncestorActionCount=${grounding?.overlap?.distinctAncestorActionCount ?: 0} " +
            "distinctDescendantActionCount=${grounding?.overlap?.distinctDescendantActionCount ?: 0} distinctOtherActionCount=${grounding?.overlap?.distinctOtherActionCount ?: 0} ") +
            "windowReason=${windowReason ?: "NONE"}"
}
