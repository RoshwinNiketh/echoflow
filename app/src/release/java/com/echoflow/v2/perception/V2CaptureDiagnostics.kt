package com.echoflow.v2.perception

import com.echoflow.v2.model.*

internal object V2CaptureDiagnostics {
    fun window(w: TargetWindowMetadata, observedPackage: String?, rootAvailable: Boolean,
        rootWindowMatches: Boolean, accessibilityFocused: Boolean, target: String, rootClass: String? = null, childCount: Int? = null) = Unit
    fun activeRoot(windowId: Int?, packageName: String?, rootClass: String?, childCount: Int?) = Unit
    fun canonical(windowId: Int, snapshot: com.echoflow.accessibility.AccessibilitySnapshot?, safety: CaptureSafetyDiagnostics, allowNodeText: Boolean = false) = Unit
    fun selection(d: CaptureDiagnostics, allowed: Boolean) = Unit
    fun screenshot(runId: Long, generation: Long, windowId: Int, outcome: String, code: Int? = null) = Unit
    fun completed(result: VisualPerceptionResult) = Unit
}
