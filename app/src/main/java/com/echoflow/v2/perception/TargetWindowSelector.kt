package com.echoflow.v2.perception

import com.echoflow.v2.model.*

/** Current window metadata only. A root package is supplied only when its window ID matches. */
internal data class TargetWindowMetadata(val id: Int, val type: Int, val packageName: String?,
    val active: Boolean, val focused: Boolean, val bounds: VisualRect, val layer: Int = 0,
    val displayId: Int = 0, val pictureInPicture: Boolean = false, val verifiedSystemBar: Boolean = false)

internal data class CapturePermission(val windowId: Int, val bounds: VisualRect,
    val displayBounds: VisualRect, val mode: CaptureMode, val maskedBounds: List<VisualRect> = emptyList())

internal sealed class CaptureGateResult {
    abstract val diagnostics: CaptureDiagnostics
    data class Allowed(val permission: CapturePermission, override val diagnostics: CaptureDiagnostics,
        val clickables: List<CaptureClickableGeometry> = emptyList()) : CaptureGateResult()
    data class Rejected(val reason: PerceptionFailure, override val diagnostics: CaptureDiagnostics) : CaptureGateResult()
}

/** Pure readiness policy. No platform node, tree text, selectors or display-ownership requirement. */
internal object TargetWindowSelector {
    const val APPLICATION = 1 // AccessibilityWindowInfo.TYPE_APPLICATION
    private fun area(w: TargetWindowMetadata): Long = w.bounds.width.toLong() * w.bounds.height
    private fun intersects(a: VisualRect, b: VisualRect) = !a.isEmpty && !b.isEmpty &&
        a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    fun select(requested: String, ownPackage: String, sdkInt: Int, windows: List<TargetWindowMetadata>,
        displayBounds: VisualRect?, expected: CapturePermission? = null, rejectCovering: Boolean = false): CaptureGateResult {
        val onDisplay = windows.filter { it.displayId == 0 }
        val apps = onDisplay.filter { it.type == APPLICATION }
        val matching = apps.filter { it.packageName == requested && requested != ownPackage }
        val front = when {
            apps.any { it.active } -> apps.filter { it.active }
            apps.any { it.focused } -> apps.filter { it.focused }
            else -> apps.filter { !it.bounds.isEmpty && !it.pictureInPicture }.let { visible ->
                visible.filter { it.layer == visible.maxOfOrNull { w -> w.layer } }
            }
        }
        val ownership = when {
            front.any { it.packageName != null && it.packageName != requested && it.packageName != ownPackage } -> ForegroundOwnership.FOREIGN
            front.any { it.packageName == ownPackage } -> ForegroundOwnership.ECHOFLOW
            front.any { it.packageName == null } -> ForegroundOwnership.UNKNOWN
            front.isNotEmpty() -> ForegroundOwnership.TARGET
            else -> ForegroundOwnership.NONE
        }
        var diagnostic = CaptureDiagnostics(requested, sdkInt, totalWindowCount = windows.size,
            applicationWindowCount = apps.size, matchingTargetWindowCount = matching.size,
            displayBounds = displayBounds, foregroundOwnership = ownership)
        fun reject(reason: CaptureRejection) = CaptureGateResult.Rejected(PerceptionFailure.TARGET_NOT_READY,
            diagnostic.copy(rejectionReason = reason))
        if (requested == ownPackage) return CaptureGateResult.Rejected(PerceptionFailure.INVALID_TARGET,
            diagnostic.copy(rejectionReason = CaptureRejection.INVALID_TARGET))
        if (expected != null && onDisplay.none { it.id == expected.windowId })
            return reject(CaptureRejection.TARGET_WINDOW_DISAPPEARED)
        if (windows.isEmpty()) return reject(CaptureRejection.NO_WINDOWS)
        if (matching.isEmpty()) return reject(CaptureRejection.NO_TARGET_PACKAGE_WINDOW)
        if (displayBounds == null || displayBounds.isEmpty || displayBounds.left != 0 || displayBounds.top != 0)
            return reject(CaptureRejection.DISPLAY_GEOMETRY_UNAVAILABLE)
        val visible = apps.filter { !it.bounds.isEmpty && intersects(it.bounds, displayBounds) && !it.pictureInPicture }
        val targets = visible.filter { it.packageName == requested }
        if (targets.isEmpty()) return reject(CaptureRejection.INVALID_WINDOW_GEOMETRY)
        // Foreground evidence is evaluated across application windows, not system/IME/overlay flags.
        // Unknown ownership of an active/focused application fails closed too.
        val active = apps.filter { it.active }
        val focused = apps.filter { it.focused }
        val foreground = when {
            active.isNotEmpty() -> active
            focused.isNotEmpty() -> focused
            else -> visible.filter { it.layer == visible.maxOf { w -> w.layer } }
        }
        if (foreground.any { it.packageName != requested }) return reject(CaptureRejection.TARGET_NOT_FOREGROUND)
        var candidates = foreground.filter { it in targets }
        if (candidates.isEmpty()) return reject(CaptureRejection.INVALID_WINDOW_GEOMETRY)
        if (candidates.any { it.focused }) candidates = candidates.filter { it.focused }
        // A higher application layer is a current platform ordering signal (e.g. a target dialog).
        candidates = candidates.filter { it.layer == candidates.maxOf { w -> w.layer } }
        candidates = candidates.filter { area(it) == candidates.maxOf(::area) }
        val underlying = candidates.singleOrNull() ?: return reject(CaptureRejection.MULTIPLE_UNRESOLVED_TARGET_WINDOWS)
        // Post-action observation resolves a higher verified target application window.
        // Exact pre-action validation resolves it too, then requires it to equal the planned binding.
        // Active/focused foreground ownership was checked above; a foreign foreground never qualifies.
        val topTargets = targets.filter { it.layer == targets.maxOf { w -> w.layer } }
        val chosen = if ((rejectCovering || expected != null) && topTargets.any { it.layer > underlying.layer })
            topTargets.singleOrNull() ?: return reject(CaptureRejection.MULTIPLE_UNRESOLVED_TARGET_WINDOWS)
        else underlying
        val covers = onDisplay.filter { it.id != underlying.id && !it.verifiedSystemBar && it.layer >= underlying.layer &&
            intersects(it.bounds, underlying.bounds) }
        val visibleStack = onDisplay.filter { !it.verifiedSystemBar && intersects(it.bounds, chosen.bounds) }
        val topLayer = visibleStack.maxOfOrNull { it.layer }
        diagnostic = diagnostic.copy(windowStack = WindowStackDiagnostics(
            topWindowSameTargetApp = visibleStack.filter { it.layer == topLayer }.let { top ->
                top.filterNot { it.verifiedSystemBar }.let { content -> content.isNotEmpty() && content.all { it.type == APPLICATION && it.packageName == requested } } },
            coveringWindowCount = covers.size,
            sameTargetCoveringCount = covers.count { it.type == APPLICATION && it.packageName == requested },
            foreignCoveringCount = covers.count { it.packageName != null && it.packageName != requested },
            unknownCoveringCount = covers.count { it.packageName == null || (it.type != APPLICATION && it.packageName == requested) }))
        if (visible.any { it.layer > chosen.layer && it.packageName != requested }) {
            diagnostic = diagnostic.copy(foregroundOwnership = ForegroundOwnership.FOREIGN)
            return reject(CaptureRejection.TARGET_NOT_FOREGROUND)
        }
        diagnostic = diagnostic.copy(chosenWindowId = chosen.id, chosenWindowType = chosen.type,
            chosenWindowActive = chosen.active, chosenWindowFocused = chosen.focused,
            chosenWindowBounds = chosen.bounds, selectionReason = when {
                chosen.active -> "ACTIVE_TARGET_WINDOW"
                chosen.focused -> "FOCUSED_TARGET_WINDOW"
                else -> "TOP_LAYER_TARGET_WINDOW"
            })
        if (expected != null && chosen.id != expected.windowId) return reject(CaptureRejection.TARGET_WINDOW_CHANGED)
        if (expected != null && (chosen.bounds != expected.bounds || displayBounds != expected.displayBounds))
            return reject(CaptureRejection.TARGET_GEOMETRY_CHANGED)
        // Agent observation rejects foreign/unknown covering UI, including window-capture APIs.
        if (rejectCovering && onDisplay.any { it.id != chosen.id && it.layer >= chosen.layer &&
                !it.verifiedSystemBar && (it.type != APPLICATION || it.packageName != requested) && intersects(it.bounds, chosen.bounds) })
            return reject(CaptureRejection.DISPLAY_OCCLUSION_CHANGED)
        val mode = CaptureMode.forSdk(sdkInt) ?: return CaptureGateResult.Rejected(PerceptionFailure.UNSUPPORTED_API, diagnostic)
        // Display capture must positively identify the foreground target: a guessed background
        // window cannot win against another app. System/IME/overlay windows themselves aren't targets.
        // API 30Ã¢â‚¬â€œ33 hides visible foreign pixels using window metadata, never root-node bounds.
        val masks = if (mode == CaptureMode.DISPLAY_API_30_33) onDisplay.filter {
            it.id != chosen.id && it.layer >= chosen.layer && intersects(it.bounds, chosen.bounds)
        }.map { it.bounds }.distinct().sortedWith(compareBy({ it.top }, { it.left }, { it.bottom }, { it.right })) else emptyList()
        if (expected != null && expected.maskedBounds != masks) return reject(CaptureRejection.DISPLAY_OCCLUSION_CHANGED)
        return CaptureGateResult.Allowed(CapturePermission(chosen.id, chosen.bounds, displayBounds, mode,
            java.util.Collections.unmodifiableList(masks)), diagnostic.copy(maskedWindowCount = masks.size))
    }
}

/** Poll readiness only; Android screenshot errors and privacy rejection are never retried. */
internal object TargetReadinessWait {
    /** Manual arming may cross Recents before observing any target; metadata only, bounded by launch deadline. */
    fun initialMetadataWait(reason: PerceptionFailure, hasEverBound: Boolean): Boolean =
        reason == PerceptionFailure.TARGET_NOT_READY && !hasEverBound
    const val INITIAL_DELAY_MS = 1000L
    const val MAX_WAIT_MS = 3000L
    const val POLL_INTERVAL_MS = 200L
    fun nextDelayMs(reason: PerceptionFailure, elapsedSinceArmMs: Long): Long? =
        if (reason == PerceptionFailure.TARGET_NOT_READY && elapsedSinceArmMs in 0 until MAX_WAIT_MS)
            minOf(POLL_INTERVAL_MS, MAX_WAIT_MS - elapsedSinceArmMs) else null
}
