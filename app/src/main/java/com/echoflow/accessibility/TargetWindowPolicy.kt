package com.echoflow.accessibility

internal enum class WindowKind { APPLICATION, INPUT_METHOD, ACCESSIBILITY_OVERLAY, OTHER }
internal enum class WindowPackage { TARGET, OTHER, UNKNOWN }
internal data class WindowMetadata(val id: Int, val kind: WindowKind, val active: Boolean, val focused: Boolean)
internal data class ActiveRootMetadata(val id: Int, val owner: WindowPackage)
internal enum class TargetContext { CURRENT, DEPARTED, UNCERTAIN }
internal data class TargetWindowDecision(val context: TargetContext, val windowId: Int? = null, val recovered: Boolean = false)

/** Only active-root identity proves foreground; other listed applications cannot override it. */
internal object TargetWindowPolicy {
    fun recoveryWindowId(active: ActiveRootMetadata?, windows: List<WindowMetadata>, cachedId: Int?): Int? {
        if (active == null || active.id < 0 || active.owner != WindowPackage.OTHER || cachedId == null || cachedId < 0) return null
        val foreground = windows.singleOrNull { it.id == active.id } ?: return null
        if (foreground.kind != WindowKind.INPUT_METHOD && foreground.kind != WindowKind.ACCESSIBILITY_OVERLAY) return null
        return windows.singleOrNull { it.id == cachedId && it.kind == WindowKind.APPLICATION }?.id
            ?.takeIf { windows.count { window -> window.id == it } == 1 && it != active.id }
    }
    fun select(active: ActiveRootMetadata?, windows: List<WindowMetadata>, cachedId: Int? = null,
               recoveredRoot: ActiveRootMetadata? = null): TargetWindowDecision {
        if (active == null || active.id < 0) return TargetWindowDecision(TargetContext.UNCERTAIN)
        if (active.owner == WindowPackage.TARGET) return TargetWindowDecision(TargetContext.CURRENT, active.id)
        if (active.owner != WindowPackage.OTHER) return TargetWindowDecision(TargetContext.UNCERTAIN)
        val foreground = windows.singleOrNull { it.id == active.id } ?: return TargetWindowDecision(TargetContext.UNCERTAIN)
        if (foreground.kind == WindowKind.APPLICATION && (foreground.active || foreground.focused))
            return TargetWindowDecision(TargetContext.DEPARTED)
        val candidateId = recoveryWindowId(active, windows, cachedId)
        if (candidateId != null && recoveredRoot?.id == candidateId && recoveredRoot.owner == WindowPackage.TARGET)
            return TargetWindowDecision(TargetContext.CURRENT, candidateId, recovered = true)
        return TargetWindowDecision(TargetContext.UNCERTAIN)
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
