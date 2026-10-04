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
 * The existing canonical walker is reused separately for post-OCR content permission, never pre-capture permission.
 * No platform handles or tree text leave this synchronous adapter.
 */
internal class ServiceCaptureGate(private val service: AccessibilityService,
    private val v1Active: () -> Boolean, private val isProtected: (String) -> Boolean = { false }) {
    private val sessions = AccessibilitySessionController()
    private val engine = AccessibilitySnapshotEngine(sessions)

    /** Explicit DEBUG diagnosis only: reuses canonical engine; never authorizes actions/capture. */
    fun debugProbeCurrentTarget(requested: String? = null, allowNodeText: Boolean = false) {
        if (!com.echoflow.BuildConfig.DEBUG || v1Active()) return
        val active = try { service.rootInActiveWindow } catch (_: RuntimeException) { null }
        var target = requested
        if (active != null) try {
            V2CaptureDiagnostics.activeRoot(active.windowId, active.packageName?.toString(), active.className?.toString(), active.childCount)
            if (target == null) target = active.packageName?.toString()
        } finally { TargetWindowOwner.release(active) }
        else V2CaptureDiagnostics.activeRoot(null, null, null, null)
        val pkg = target ?: return
        if (pkg == service.packageName || service.packageManager.getLaunchIntentForPackage(pkg) == null) return
        inspect(pkg) // Window/root inventory, including non-application roots as diagnostic metadata only.
        if (requested == null) return // Service-connect probe is metadata only.
        val windows = service.windows
        try {
            windows.take(8).forEach { window ->
                val root = try { window.root } catch (_: RuntimeException) { null } ?: return@forEach
                val owned = try { root.windowId == window.id && root.packageName?.toString() == pkg }
                    finally { TargetWindowOwner.release(root) }
                if (!owned) return@forEach
                val session = sessions.start(pkg)
                try {
                    val result = engine.capture(pkg, SnapshotTrigger.MANUAL_REQUEST, expectedSession = session) {
                        window.root?.let(::AndroidSnapshotNode)
                    }
                    val safety = CaptureSafetyGate.evaluate(result.snapshot, session.sessionId, pkg, System.currentTimeMillis())
                    V2CaptureDiagnostics.canonical(window.id, result.snapshot, safety, false)
                } finally { sessions.stop() }
            }
        } catch (_: RuntimeException) { /* Diagnostic failures grant nothing. */ }
        finally { if (Build.VERSION.SDK_INT < 33) { @Suppress("DEPRECATION") windows.forEach { it.recycle() } } }
    }

    fun inspect(targetPackage: String, expected: CapturePermission? = null, rejectCovering: Boolean = false): CaptureGateResult =
        inspectWindows(targetPackage, expected, checkPrivacy = false, rejectCovering = rejectCovering)

    fun check(targetPackage: String, expected: CapturePermission? = null, rejectCovering: Boolean = false): CaptureGateResult =
        inspectWindows(targetPackage, expected, checkPrivacy = false, rejectCovering = rejectCovering)

    /** Optional post-OCR metadata. Content refusals block projection, never local perception. */
    fun contentMetadata(target: String, expected: CapturePermission): CaptureGateResult =
        inspectWindows(target, expected, checkPrivacy = true, rejectCovering = true)

    /** Service-owned root ownership only; no event content and no additional tree traversal. */
    fun foregroundPackage(): String? {
        val windows = try { service.windows } catch (_: RuntimeException) { return null }
        return try {
            val owned = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                (it.isActive || it.isFocused) }.mapNotNull { window ->
                val root = try { window.root } catch (_: RuntimeException) { null } ?: return@mapNotNull null
                try { if (root.windowId == window.id) root.packageName?.toString() else null }
                finally { TargetWindowOwner.release(root) }
            }.distinct()
            owned.singleOrNull()
        } catch (_: RuntimeException) { null }
        finally { if (Build.VERSION.SDK_INT < 33) { @Suppress("DEPRECATION") windows.forEach { it.recycle() } } }
    }

    /** Fresh privacy capture plus scalar window inventory for the manual display transaction. */
    @androidx.annotation.RequiresApi(34)
    fun manualDisplayState(target: String, expected: CapturePermission, epoch: Long): ManualDisplayState {
        val checked = check(target, expected, rejectCovering = true)
        if (checked !is CaptureGateResult.Allowed) {
            val reason = when {
                checked.diagnostics.rejectionReason == CaptureRejection.DISPLAY_OCCLUSION_CHANGED -> PerceptionFailure.CAPTURE_OCCLUDED
                checked is CaptureGateResult.Rejected && checked.reason != PerceptionFailure.TARGET_NOT_READY -> checked.reason
                else -> PerceptionFailure.TARGET_CHANGED
            }
            throw ManualCaptureRefusal(reason)
        }
        if (checked.permission != expected) throw ManualCaptureRefusal(PerceptionFailure.TARGET_CHANGED)
        val display = service.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
            ?: throw ManualCaptureRefusal(PerceptionFailure.DISPLAY_CAPTURE_GEOMETRY_UNAVAILABLE)
        val metrics = try { service.getSystemService(android.view.WindowManager::class.java).maximumWindowMetrics.bounds }
            catch (_: RuntimeException) { throw ManualCaptureRefusal(PerceptionFailure.DISPLAY_CAPTURE_GEOMETRY_UNAVAILABLE) }
        if (VisualRect(metrics.left, metrics.top, metrics.right, metrics.bottom) != expected.displayBounds)
            throw ManualCaptureRefusal(PerceptionFailure.DISPLAY_CAPTURE_GEOMETRY_UNAVAILABLE)
        val windows = service.windows
        val chosen = windows.singleOrNull { it.id == expected.windowId && it.displayId == Display.DEFAULT_DISPLAY }
            ?: throw ManualCaptureRefusal(PerceptionFailure.TARGET_CHANGED)
        val bounds = Rect().also(chosen::getBoundsInScreen)
        if (VisualRect(bounds.left, bounds.top, bounds.right, bounds.bottom) != expected.bounds)
            throw ManualCaptureRefusal(PerceptionFailure.TARGET_CHANGED)
        val root = chosen.root ?: throw ManualCaptureRefusal(PerceptionFailure.TARGET_NOT_READY)
        try {
            if (root.windowId != chosen.id || root.packageName?.toString() != target)
                throw ManualCaptureRefusal(PerceptionFailure.TARGET_CHANGED)
        } finally { TargetWindowOwner.release(root) }
        val region = android.graphics.Region().also(chosen::getRegionInScreen)
        val inventory = windows.filter { it.displayId == Display.DEFAULT_DISPLAY }.map { w ->
            val b = Rect().also(w::getBoundsInScreen)
            var knownUi = false
            if (w.type == AccessibilityWindowInfo.TYPE_SYSTEM) {
                val r = w.root
                if (r != null) try {
                    val pkg = r.packageName?.toString()
                    knownUi = r.windowId == w.id && pkg == "com.android.systemui" &&
                        service.packageManager.checkSignatures("android", pkg) == android.content.pm.PackageManager.SIGNATURE_MATCH &&
                        VerifiedSystemBar.matches(w.type, w.isActive, w.isFocused, w.displayId, true, true,
                            VisualRect(b.left, b.top, b.right, b.bottom), platformBarRegions(expected.displayBounds))
                } finally { TargetWindowOwner.release(r) }
            }
            ManualDisplayWindow(w.id, w.type, w.layer, VisualRect(b.left, b.top, b.right, b.bottom), knownUi)
        }.sortedBy { it.id }
        return ManualDisplayState(expected, display.rotation, chosen.layer, inventory, epoch,
            chosen.transitionTimeMillis, region.isRect && region.bounds == bounds, checked.clickables)
            .also { ManualDisplayPolicy.maskContributors(it) }
    }

    private fun inspectWindows(targetPackage: String, expected: CapturePermission?, checkPrivacy: Boolean, rejectCovering: Boolean): CaptureGateResult {
        var diagnostic = CaptureDiagnostics(targetPackage, Build.VERSION.SDK_INT)
        fun reject(reason: PerceptionFailure, detail: CaptureRejection) =
            CaptureGateResult.Rejected(reason, diagnostic.copy(rejectionReason = detail, localCaptureAllowed = false))
        if (com.echoflow.v2.privacy.CapturePackagePolicy.rejection(targetPackage, foregroundPackage(), isProtected) != null) {
            diagnostic = diagnostic.copy(protectedApp = true)
            return reject(PerceptionFailure.PROTECTED_APP, CaptureRejection.PROTECTED_APP)
        }
        try {
            val windows = service.windows
            try {
                val display = displayBounds()
                val metadata = windows.map { window ->
                    val bounds = Rect().also(window::getBoundsInScreen)
                    var observedPackage: String? = null
                    var rootAvailable = false
                    var rootMatches = false
                    var rootClass: String? = null
                    var childCount: Int? = null
                    // Non-application ownership is diagnostic only; it never authorizes capture.
                    if (window.type == AccessibilityWindowInfo.TYPE_APPLICATION || window.type == AccessibilityWindowInfo.TYPE_SYSTEM || com.echoflow.BuildConfig.DEBUG) {
                        val root = try { window.root } catch (_: RuntimeException) { null }
                        rootAvailable = root != null
                        if (root != null) try {
                            rootMatches = root.windowId == window.id
                            rootClass = root.className?.toString()
                            childCount = root.childCount
                            if (rootMatches) observedPackage = root.packageName?.take(256)?.toString()
                        } catch (_: RuntimeException) { /* incomplete ownership fails closed */ }
                        finally { TargetWindowOwner.release(root) }
                    }
                    val metadataWindow = TargetWindowMetadata(window.id, window.type,
                        observedPackage.takeIf { window.type == AccessibilityWindowInfo.TYPE_APPLICATION },
                        window.isActive, window.isFocused,
                        VisualRect(bounds.left, bounds.top, bounds.right, bounds.bottom), window.layer,
                        if (Build.VERSION.SDK_INT >= 30) window.displayId else Display.DEFAULT_DISPLAY,
                        window.isInPictureInPictureMode,
                        VerifiedSystemBar.matches(window.type, window.isActive, window.isFocused,
                            if (Build.VERSION.SDK_INT >= 30) window.displayId else Display.DEFAULT_DISPLAY,
                            rootMatches, observedPackage?.let {
                                service.packageManager.checkSignatures("android", it) == android.content.pm.PackageManager.SIGNATURE_MATCH
                            } == true, VisualRect(bounds.left, bounds.top, bounds.right, bounds.bottom), platformBarRegions(display)))
                    V2CaptureDiagnostics.window(metadataWindow, observedPackage, rootAvailable, rootMatches,
                        window.isAccessibilityFocused, targetPackage, rootClass, childCount)
                    metadataWindow
                }
                val selected = TargetWindowSelector.select(targetPackage, service.packageName,
                    Build.VERSION.SDK_INT, metadata, display, expected, rejectCovering)
                diagnostic = selected.diagnostics.copy(localCaptureAllowed = selected is CaptureGateResult.Allowed)
                V2CaptureDiagnostics.selection(diagnostic, selected is CaptureGateResult.Allowed)
                if (selected !is CaptureGateResult.Allowed) return selected
                // The benchmark accepts installed launcher apps only. System UI is not a launcher
                // target; avoid app-specific package lists and private platform APIs.
                if (service.packageManager.getLaunchIntentForPackage(targetPackage) == null)
                    return reject(PerceptionFailure.INVALID_TARGET, CaptureRejection.INVALID_TARGET)
                if (v1Active()) return reject(PerceptionFailure.V1_SESSION_ACTIVE, CaptureRejection.V1_SESSION_ACTIVE)
                if (!checkPrivacy) return selected.copy(diagnostics = diagnostic)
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
                            metadataComplete = com.echoflow.v2.privacy.V2MetadataCompleteness.complete(snapshot, result.status.name),
                            safetyMetadataFinalComplete = com.echoflow.v2.privacy.V2MetadataCompleteness.complete(snapshot, result.status.name))
                    diagnostic = diagnostic.copy(captureSafety = safety)
                    val clickables = snapshot?.nodes.orEmpty().filter { it.visibleToUser &&
                        (it.clickable || it.supportedActions?.contains(16) == true) }.map {
                        CaptureClickableGeometry(VisualRect(it.bounds.left, it.bounds.top, it.bounds.right, it.bounds.bottom))
                    }
                    return selected.copy(diagnostics = diagnostic, clickables = clickables)
                } finally { sessions.stop() }
            } finally {
                if (Build.VERSION.SDK_INT < 33) { @Suppress("DEPRECATION") windows.forEach { it.recycle() } }
            }
        } catch (_: RuntimeException) {
            return reject(PerceptionFailure.TARGET_NOT_READY, CaptureRejection.PLATFORM_METADATA_UNAVAILABLE)
        }
    }

    /** Insets are queried from Android, not inferred from window size/title/class or UI labels. */
    private fun platformBarRegions(display: VisualRect?): List<VisualRect> {
        if (Build.VERSION.SDK_INT < 30 || display == null) return emptyList()
        return try {
            val metrics = service.getSystemService(android.view.WindowManager::class.java).currentWindowMetrics
            val b = metrics.bounds
            if (VisualRect(b.left, b.top, b.right, b.bottom) != display) return emptyList()
            val insets = metrics.windowInsets
            listOf(android.view.WindowInsets.Type.statusBars(), android.view.WindowInsets.Type.navigationBars()).flatMap { type ->
                val i = insets.getInsetsIgnoringVisibility(type)
                listOfNotNull(
                    if (i.top > 0) VisualRect(0, 0, display.right, i.top) else null,
                    if (i.bottom > 0) VisualRect(0, display.bottom - i.bottom, display.right, display.bottom) else null,
                    if (i.left > 0) VisualRect(0, 0, i.left, display.bottom) else null,
                    if (i.right > 0) VisualRect(display.right - i.right, 0, display.right, display.bottom) else null)
            }
        } catch (_: RuntimeException) { emptyList() }
    }

    @Suppress("DEPRECATION")
    private fun displayBounds(): VisualRect? {
        val display = service.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY) ?: return null
        val size = Point().also(display::getRealSize)
        return if (size.x > 0 && size.y > 0) VisualRect(0, 0, size.x, size.y) else null
    }
}
