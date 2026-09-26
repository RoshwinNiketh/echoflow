package com.echoflow.accessibility

internal enum class WindowKind { APPLICATION, INPUT_METHOD, ACCESSIBILITY_OVERLAY, OTHER }
internal enum class WindowPackage { TARGET, OTHER, UNKNOWN }
internal data class WindowMetadata(val id: Int, val kind: WindowKind, val active: Boolean,
                                   val focused: Boolean, val owner: WindowPackage = WindowPackage.UNKNOWN)
internal enum class TargetContext { CURRENT, DEPARTED, UNCERTAIN }
internal data class TargetWindowDecision(val context: TargetContext, val windowId: Int? = null, val recovered: Boolean = false)

/** No package allowlist. A foreground application wins over a background target window. */
internal object TargetWindowPolicy {
    fun select(activeTargetId: Int?, windows: List<WindowMetadata>, metadataComplete: Boolean = true): TargetWindowDecision {
        if (!metadataComplete || windows.any { it.id < 0 } || windows.map { it.id }.distinct().size != windows.size)
            return TargetWindowDecision(TargetContext.UNCERTAIN)
        val applications = windows.filter { it.kind == WindowKind.APPLICATION && (it.active || it.focused) }
        if (applications.any { it.owner == WindowPackage.OTHER }) return TargetWindowDecision(TargetContext.DEPARTED)
        if (applications.any { it.owner == WindowPackage.UNKNOWN } || applications.size > 1)
            return TargetWindowDecision(TargetContext.UNCERTAIN)
        val target = applications.singleOrNull()?.takeIf { it.owner == WindowPackage.TARGET }
        if (activeTargetId != null && target?.id == activeTargetId) return TargetWindowDecision(TargetContext.CURRENT, activeTargetId)
        val overlays = windows.filter { it.active || it.focused }.filter { it.kind != WindowKind.APPLICATION }
        if (target?.focused == true && overlays.isNotEmpty() && overlays.all {
            it.kind == WindowKind.INPUT_METHOD || it.kind == WindowKind.ACCESSIBILITY_OVERLAY
        }) return TargetWindowDecision(TargetContext.CURRENT, target.id, recovered = true)
        return TargetWindowDecision(TargetContext.UNCERTAIN)
    }
}
