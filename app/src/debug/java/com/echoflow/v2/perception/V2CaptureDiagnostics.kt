package com.echoflow.v2.perception

import android.util.Log
import com.echoflow.v2.model.*

/** DEBUG metadata only. Never titles, node content, pixels, credentials or raw model data. */
internal object V2CaptureDiagnostics {
    fun window(w: TargetWindowMetadata, observedPackage: String?, rootAvailable: Boolean,
        rootWindowMatches: Boolean, accessibilityFocused: Boolean, target: String, rootClass: String? = null, childCount: Int? = null) {
        val pkg = observedPackage?.takeIf { it.length <= 255 && it.matches(Regex("[A-Za-z0-9_.]+")) } ?: "UNKNOWN"
        emit("window id=${w.id} package=$pkg type=${w.type} layer=${w.layer} display=${w.displayId} " +
            "active=${w.active} focused=${w.focused} accessibilityFocused=$accessibilityFocused " +
            "visibleBounds=${!w.bounds.isEmpty} bounds=${w.bounds.left},${w.bounds.top},${w.bounds.right},${w.bounds.bottom} " +
            "rootAvailable=$rootAvailable rootWindowMatches=$rootWindowMatches sameTarget=${observedPackage == target} " +
            "rootClass=${rootClass?.take(120) ?: "NONE"} childCount=${childCount ?: -1} verifiedSystemBar=${w.verifiedSystemBar}")
    }
    fun activeRoot(windowId: Int?, packageName: String?, rootClass: String?, childCount: Int?) =
        emit("activeRoot windowId=${windowId ?: -1} package=${packageName ?: "UNKNOWN"} rootClass=${rootClass ?: "NONE"} childCount=${childCount ?: -1}")
    fun canonical(windowId: Int, snapshot: com.echoflow.accessibility.AccessibilitySnapshot?, safety: CaptureSafetyDiagnostics, allowNodeText: Boolean = false) {
        emit("canonical diagnosticOnly=true windowId=$windowId nodeCount=${snapshot?.nodes?.size ?: 0} textNodeCount=${snapshot?.nodes?.count { !it.text.isNullOrBlank() } ?: 0} resourceIdCount=${snapshot?.nodes?.count { !it.viewIdResourceName.isNullOrBlank() } ?: 0} privacy=${safety.decision} rejection=${safety.reason ?: "NONE"}")
    }
    fun selection(d: CaptureDiagnostics, allowed: Boolean) = emit("selection allowed=$allowed " +
        "windowId=${d.chosenWindowId ?: "NONE"} owner=${d.foregroundOwnership} mode=${d.captureMode} " +
        "rejection=${d.rejectionReason ?: "NONE"} coveringCount=${d.windowStack.coveringWindowCount} " +
        "sameTargetCovering=${d.windowStack.sameTargetCoveringCount} unknownCovering=${d.windowStack.unknownCoveringCount} " +
        "foreignCovering=${d.windowStack.foreignCoveringCount} privacy=${d.captureSafety.decision} protected=${d.protectedApp} localCaptureAllowed=${d.localCaptureAllowed}")
    fun screenshot(runId: Long, generation: Long, windowId: Int, outcome: String, code: Int? = null) =
        emit("screenshot runId=$runId generation=$generation windowId=$windowId outcome=$outcome errorCode=${code ?: "NONE"}")
    fun completed(result: VisualPerceptionResult) = emit("completed runId=${result.run.runId} " +
        "failure=${(result as? VisualPerceptionResult.Failure)?.reason ?: "NONE"} " +
        "screenshot=${result.run.screenshot.status} ocr=${result.run.ocr.status} " +
        "flatGraph=${result.run.flatGraph.status} spatialGraph=${result.run.spatialGraph.status} " +
        "postCaptureFailure=${when (result) { is VisualPerceptionResult.Success -> result.diagnostics; is VisualPerceptionResult.Failure -> result.diagnostics }?.contentSafetyFailure ?: "NONE"}")
    private fun emit(text: String) { try { Log.d("EchoFlowV2Capture", text) } catch (_: Exception) {} }
}
