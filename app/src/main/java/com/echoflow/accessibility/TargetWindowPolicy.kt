package com.echoflow.accessibility

internal enum class WindowKind { APPLICATION, INPUT_METHOD, ACCESSIBILITY_OVERLAY, OTHER }
internal enum class WindowPackage { TARGET, OTHER, UNKNOWN }
internal data class WindowMetadata(val id: Int, val kind: WindowKind, val active: Boolean, val focused: Boolean)
internal data class ActiveRootMetadata(val id: Int, val owner: WindowPackage)
internal enum class TargetContext { CURRENT, DEPARTED, UNCERTAIN }
internal enum class TargetContextReason {
    CURRENT_ACTIVE_TARGET_ROOT, CURRENT_RECOVERED_CACHED_TARGET,
    UNCERTAIN_NO_ACTIVE_ROOT, UNCERTAIN_INVALID_ACTIVE_ROOT_ID, UNCERTAIN_UNKNOWN_ACTIVE_OWNER,
    UNCERTAIN_ACTIVE_WINDOW_NOT_LISTED, UNCERTAIN_OVERLAY_OR_IME_WITHOUT_CACHED_TARGET,
    UNCERTAIN_CACHED_TARGET_WINDOW_NOT_FOUND, UNCERTAIN_RECOVERED_ROOT_UNAVAILABLE,
    UNCERTAIN_RECOVERED_ROOT_NOT_TARGET, UNCERTAIN_NON_FOREGROUND_APPLICATION,
    UNCERTAIN_UNCLASSIFIED_ACTIVE_WINDOW, UNCERTAIN_TOO_MANY_WINDOWS,
    UNCERTAIN_PLATFORM_EXCEPTION, UNCERTAIN_SESSION_MISMATCH,
    DEPARTED_ACTIVE_FOREIGN_APPLICATION
}
internal data class TargetWindowDecision(val context: TargetContext, val windowId: Int? = null,
    val recovered: Boolean = false, val reason: TargetContextReason = when (context) {
        TargetContext.CURRENT -> if (recovered) TargetContextReason.CURRENT_RECOVERED_CACHED_TARGET else TargetContextReason.CURRENT_ACTIVE_TARGET_ROOT
        TargetContext.DEPARTED -> TargetContextReason.DEPARTED_ACTIVE_FOREIGN_APPLICATION
        TargetContext.UNCERTAIN -> TargetContextReason.UNCERTAIN_UNKNOWN_ACTIVE_OWNER
    }, val activeOwner: WindowPackage = WindowPackage.UNKNOWN, val activeWindowKind: WindowKind? = null)

/** The only form retained by proxy diagnostics; identifiers never cross this projection. */
internal data class TargetContextDiagnostic(val context: TargetContext, val reason: TargetContextReason,
    val activeOwner: WindowPackage, val activeWindowKind: WindowKind?, val trigger: SnapshotTrigger) {
    companion object {
        fun from(decision: TargetWindowDecision, trigger: SnapshotTrigger) =
            TargetContextDiagnostic(decision.context, decision.reason, decision.activeOwner, decision.activeWindowKind, trigger)
    }
}

/** Only active-root identity proves foreground; other listed applications cannot override it. */
internal object TargetWindowPolicy {
    fun tooManyWindows(owner: WindowPackage) = TargetWindowDecision(TargetContext.UNCERTAIN,
        reason = TargetContextReason.UNCERTAIN_TOO_MANY_WINDOWS, activeOwner = owner)
    fun platformException() = TargetWindowDecision(TargetContext.UNCERTAIN,
        reason = TargetContextReason.UNCERTAIN_PLATFORM_EXCEPTION)
    fun recoveryWindowId(active: ActiveRootMetadata?, windows: List<WindowMetadata>, cachedId: Int?): Int? {
        if (active == null || active.id < 0 || active.owner != WindowPackage.OTHER || cachedId == null || cachedId < 0) return null
        val foreground = windows.singleOrNull { it.id == active.id } ?: return null
        if (foreground.kind != WindowKind.INPUT_METHOD && foreground.kind != WindowKind.ACCESSIBILITY_OVERLAY) return null
        return windows.singleOrNull { it.id == cachedId && it.kind == WindowKind.APPLICATION }?.id
            ?.takeIf { windows.count { window -> window.id == it } == 1 && it != active.id }
    }
    fun select(active: ActiveRootMetadata?, windows: List<WindowMetadata>, cachedId: Int? = null,
               recoveredRoot: ActiveRootMetadata? = null): TargetWindowDecision {
        if (active == null) return TargetWindowDecision(TargetContext.UNCERTAIN,
            reason = TargetContextReason.UNCERTAIN_NO_ACTIVE_ROOT)
        if (active.id < 0) return TargetWindowDecision(TargetContext.UNCERTAIN,
            reason = TargetContextReason.UNCERTAIN_INVALID_ACTIVE_ROOT_ID, activeOwner = active.owner)
        if (active.owner == WindowPackage.TARGET) return TargetWindowDecision(TargetContext.CURRENT, active.id,
            reason = TargetContextReason.CURRENT_ACTIVE_TARGET_ROOT, activeOwner = active.owner)
        if (active.owner != WindowPackage.OTHER) return TargetWindowDecision(TargetContext.UNCERTAIN,
            reason = TargetContextReason.UNCERTAIN_UNKNOWN_ACTIVE_OWNER, activeOwner = active.owner)
        val foreground = windows.singleOrNull { it.id == active.id }
            ?: return TargetWindowDecision(TargetContext.UNCERTAIN,
                reason = TargetContextReason.UNCERTAIN_ACTIVE_WINDOW_NOT_LISTED, activeOwner = active.owner)
        if (foreground.kind == WindowKind.APPLICATION && (foreground.active || foreground.focused))
            return TargetWindowDecision(TargetContext.DEPARTED,
                reason = TargetContextReason.DEPARTED_ACTIVE_FOREIGN_APPLICATION,
                activeOwner = active.owner, activeWindowKind = foreground.kind)
        val candidateId = recoveryWindowId(active, windows, cachedId)
        if (candidateId != null && recoveredRoot?.id == candidateId && recoveredRoot.owner == WindowPackage.TARGET)
            return TargetWindowDecision(TargetContext.CURRENT, candidateId, recovered = true,
                reason = TargetContextReason.CURRENT_RECOVERED_CACHED_TARGET,
                activeOwner = active.owner, activeWindowKind = foreground.kind)
        val reason = when {
            foreground.kind == WindowKind.APPLICATION -> TargetContextReason.UNCERTAIN_NON_FOREGROUND_APPLICATION
            foreground.kind != WindowKind.INPUT_METHOD && foreground.kind != WindowKind.ACCESSIBILITY_OVERLAY ->
                TargetContextReason.UNCERTAIN_UNCLASSIFIED_ACTIVE_WINDOW
            cachedId == null || cachedId < 0 -> TargetContextReason.UNCERTAIN_OVERLAY_OR_IME_WITHOUT_CACHED_TARGET
            candidateId == null -> TargetContextReason.UNCERTAIN_CACHED_TARGET_WINDOW_NOT_FOUND
            recoveredRoot == null -> TargetContextReason.UNCERTAIN_RECOVERED_ROOT_UNAVAILABLE
            else -> TargetContextReason.UNCERTAIN_RECOVERED_ROOT_NOT_TARGET
        }
        return TargetWindowDecision(TargetContext.UNCERTAIN, reason = reason,
            activeOwner = active.owner, activeWindowKind = foreground.kind)
    }
}

/** One verified ID, no root handle or package history. Rebinding discards the previous observation. */
internal class VerifiedTargetWindowCache {
    private var sessionId: String? = null
    private var target: String? = null
    var windowId: Int? = null
        private set
    fun bind(sessionId: String?, target: String?) {
        if (this.sessionId != sessionId || this.target != target) { clear(); this.sessionId = sessionId; this.target = target }
    }
    fun remember(windowId: Int, owner: String?) {
        if (sessionId != null && owner == target && windowId >= 0) this.windowId = windowId
    }
    fun clear() { sessionId = null; target = null; windowId = null }
}
