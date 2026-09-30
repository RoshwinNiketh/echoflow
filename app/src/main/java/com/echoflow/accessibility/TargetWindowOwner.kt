package com.echoflow.accessibility

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/** Service-scoped access policy. Only package metadata is read before target ownership is established. */
internal class TargetWindowOwner(private val service: AccessibilityService, private val diagnostics: ObservationDiagnostics) {
    private var sessionId: String? = null
    private var verifiedId: Int? = null
    var imeVisible = false; private set
    /** Last root() observed a present foreground root of another package; a missing root never sets this. */
    var foregroundChanged = false; private set
    fun reset() { sessionId = null; verifiedId = null; imeVisible = false; foregroundChanged = false }
    fun root(session: AccessibilitySessionState.Active): AccessibilityNodeInfo? {
        if (sessionId != session.sessionId) { reset(); sessionId = session.sessionId }
        foregroundChanged = false
        val windows = service.windows
        try {
            imeVisible = windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            val activeWindow = windows.firstOrNull { it.isActive }
            val root = service.rootInActiveWindow
            var diagnostic = TargetWindowDiagnostic(activeWindow?.type, activeWindow?.id, root != null,
                packageMatches = if (root == null) false else null,
                verifiedWindowPresent = verifiedId != null)
            fun report(outcome: TargetRootOutcome) {
                diagnostics.targetWindow = diagnostic.copy(verifiedWindowPresent = verifiedId != null, outcome = outcome)
            }
            if (root != null) {
                if (activeWindow?.type == AccessibilityWindowInfo.TYPE_APPLICATION && activeWindow.id != root.windowId) {
                    report(TargetRootOutcome.ACTIVE_WINDOW_MISMATCH); release(root); return null
                }
                diagnostic = diagnostic.copy(packageMatches = root.packageName?.toString() == session.targetPackage)
                if (diagnostic.packageMatches == true) { verifiedId = root.windowId; report(TargetRootOutcome.ACTIVE_TARGET); return root }
                release(root)
            }
            // Recover only the already verified exact target window beneath a trusted window type.
            if (activeWindow?.type !in setOf(AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY, AccessibilityWindowInfo.TYPE_INPUT_METHOD)) {
                foregroundChanged = root != null
                report(if (root == null) TargetRootOutcome.NO_ROOT else TargetRootOutcome.PACKAGE_MISMATCH); return null
            }
            val target = windows.firstOrNull { it.id == verifiedId && it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                ?: run { report(TargetRootOutcome.VERIFIED_WINDOW_MISSING); return null }
            val recovered = target.root ?: run { report(TargetRootOutcome.NO_ROOT); return null }
            if (recovered.packageName?.toString() == session.targetPackage) {
                diagnostic = diagnostic.copy(recoveredVerifiedWindow = true)
                report(TargetRootOutcome.RECOVERED_TARGET); return recovered
            }
            foregroundChanged = true
            report(TargetRootOutcome.PACKAGE_MISMATCH)
            release(recovered); return null
        } finally {
            if (Build.VERSION.SDK_INT < 33) { @Suppress("DEPRECATION") windows.forEach { it.recycle() } }
        }
    }
    companion object {
        @Suppress("DEPRECATION") fun release(node: AccessibilityNodeInfo) { if (Build.VERSION.SDK_INT < 33) node.recycle() }
    }
}
