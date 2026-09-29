package com.echoflow.accessibility

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/** Service-scoped access policy. Only package metadata is read before target ownership is established. */
internal class TargetWindowOwner(private val service: AccessibilityService) {
    private var sessionId: String? = null
    private var verifiedId: Int? = null
    var imeVisible = false; private set
    fun reset() { sessionId = null; verifiedId = null; imeVisible = false }
    fun root(session: AccessibilitySessionState.Active): AccessibilityNodeInfo? {
        if (sessionId != session.sessionId) { reset(); sessionId = session.sessionId }
        val windows = service.windows
        try {
            imeVisible = windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            val activeWindow = windows.firstOrNull { it.isActive }
            val root = service.rootInActiveWindow
            if (root != null) {
                if (activeWindow?.type == AccessibilityWindowInfo.TYPE_APPLICATION && activeWindow.id != root.windowId) { release(root); return null }
                if (root.packageName?.toString() == session.targetPackage) { verifiedId = root.windowId; return root }
                release(root)
            }
            // Recover only the already verified exact target window beneath a trusted window type.
            if (activeWindow?.type !in setOf(AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY, AccessibilityWindowInfo.TYPE_INPUT_METHOD)) return null
            val target = windows.firstOrNull { it.id == verifiedId && it.type == AccessibilityWindowInfo.TYPE_APPLICATION } ?: return null
            val recovered = target.root ?: return null
            if (recovered.packageName?.toString() == session.targetPackage) return recovered
            release(recovered); return null
        } finally {
            if (Build.VERSION.SDK_INT < 33) { @Suppress("DEPRECATION") windows.forEach { it.recycle() } }
        }
    }
    companion object {
        @Suppress("DEPRECATION") fun release(node: AccessibilityNodeInfo) { if (Build.VERSION.SDK_INT < 33) node.recycle() }
    }
}
