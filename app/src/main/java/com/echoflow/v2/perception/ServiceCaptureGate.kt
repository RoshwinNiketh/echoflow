package com.echoflow.v2.perception

import android.accessibilityservice.AccessibilityService
import android.graphics.Point
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.accessibility.AccessibilityWindowInfo
import com.echoflow.accessibility.*
import com.echoflow.safety.SafetyGate
import com.echoflow.v2.model.*

/** Service-owned platform adapter. Selection reads only root package/window metadata.
 * The existing canonical walker is reused separately for credential permission, never perception.
 * No platform handles or tree text leave this synchronous adapter.
 */
internal class ServiceCaptureGate(private val service: AccessibilityService,
    private val v1Active: () -> Boolean) {
    private val sessions = AccessibilitySessionController()
    private val engine = AccessibilitySnapshotEngine(sessions)

    fun inspect(targetPackage: String, expected: CapturePermission? = null): CaptureGateResult =
        inspectWindows(targetPackage, expected, checkPrivacy = false)

    fun check(targetPackage: String, expected: CapturePermission? = null): CaptureGateResult =
        inspectWindows(targetPackage, expected, checkPrivacy = true)

    private fun inspectWindows(targetPackage: String, expected: CapturePermission?, checkPrivacy: Boolean): CaptureGateResult {
        var diagnostic = CaptureDiagnostics(targetPackage, Build.VERSION.SDK_INT)
        fun reject(reason: PerceptionFailure, detail: CaptureRejection) =
            CaptureGateResult.Rejected(reason, diagnostic.copy(rejectionReason = detail))
        try {
            val windows = service.windows
            try {
                val display = displayBounds()
                val metadata = windows.map { window ->
                    val bounds = Rect().also(window::getBoundsInScreen)
                    var pkg: String? = null
                    if (window.type == AccessibilityWindowInfo.TYPE_APPLICATION) {
                        val root = try { window.root } catch (_: RuntimeException) { null }
                        if (root != null) try {
                            if (root.windowId == window.id) pkg = root.packageName?.take(256)?.toString()
                        } catch (_: RuntimeException) { /* missing ownership stays unknown */ }
                        finally { TargetWindowOwner.release(root) }
                    }
                    TargetWindowMetadata(window.id, window.type, pkg, window.isActive, window.isFocused,
                        VisualRect(bounds.left, bounds.top, bounds.right, bounds.bottom), window.layer,
                        if (Build.VERSION.SDK_INT >= 30) window.displayId else Display.DEFAULT_DISPLAY,
                        window.isInPictureInPictureMode)
                }
                val selected = TargetWindowSelector.select(targetPackage, service.packageName,
                    Build.VERSION.SDK_INT, metadata, display, expected)
                diagnostic = selected.diagnostics
                if (selected !is CaptureGateResult.Allowed) return selected
                // The benchmark accepts installed launcher apps only. System UI is not a launcher
                // target; avoid app-specific package lists and private platform APIs.
                if (service.packageManager.getLaunchIntentForPackage(targetPackage) == null)
                    return reject(PerceptionFailure.INVALID_TARGET, CaptureRejection.INVALID_TARGET)
                if (v1Active()) return reject(PerceptionFailure.V1_SESSION_ACTIVE, CaptureRejection.V1_SESSION_ACTIVE)
                if (!checkPrivacy) return selected
                val chosen = windows.singleOrNull { it.id == selected.permission.windowId }
                    ?: return reject(PerceptionFailure.TARGET_NOT_READY, CaptureRejection.TARGET_WINDOW_DISAPPEARED)
                val session = try { sessions.start(targetPackage) } catch (_: IllegalArgumentException) {
                    return reject(PerceptionFailure.INVALID_TARGET, CaptureRejection.INVALID_TARGET)
                }
                try {
                    val result = engine.capture(targetPackage, SnapshotTrigger.MANUAL_REQUEST, expectedSession = session) {
                        chosen.root?.let { root ->
                            var transferred = false
                            try {
                                if (root.windowId == chosen.id && root.packageName?.toString() == targetPackage) {
                                    transferred = true
                                    AndroidSnapshotNode(root)
                                } else null
                            } finally { if (!transferred) TargetWindowOwner.release(root) }
                        }
                    }
                    val snapshot = result.snapshot
                    val now = System.currentTimeMillis()
                    val safety = CaptureSafetyGate.evaluate(snapshot, session.sessionId, targetPackage, now)
                        .copy(legacyActionDecision = SafetyGate.evaluate(snapshot, session.sessionId, targetPackage, now),
                            metadataCaptureStatus = result.status.name,
                            metadataIncompleteReasons = snapshot?.metrics?.incompleteReasons.orEmpty().map { it.name },
                            safetyMetadataFinalComplete = snapshot != null && !snapshot.incomplete && snapshot.nodes.isNotEmpty())
                    diagnostic = diagnostic.copy(captureSafety = safety)
                    if (safety.decision != CaptureSafetyDecision.ALLOW_LOCAL_PERCEPTION)
                        return reject(PerceptionFailure.SAFETY_REJECTED, safety.reason ?: CaptureRejection.PRIVACY_STATE_UNAVAILABLE)
                    return selected.copy(diagnostics = diagnostic)
                } finally { sessions.stop() }
            } finally {
                if (Build.VERSION.SDK_INT < 33) { @Suppress("DEPRECATION") windows.forEach { it.recycle() } }
            }
        } catch (_: RuntimeException) {
            return reject(PerceptionFailure.TARGET_NOT_READY, CaptureRejection.PLATFORM_METADATA_UNAVAILABLE)
        }
    }

    @Suppress("DEPRECATION")
    private fun displayBounds(): VisualRect? {
        val display = service.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY) ?: return null
        val size = Point().also(display::getRealSize)
        return if (size.x > 0 && size.y > 0) VisualRect(0, 0, size.x, size.y) else null
    }
}
