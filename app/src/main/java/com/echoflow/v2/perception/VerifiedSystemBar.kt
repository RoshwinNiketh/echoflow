package com.echoflow.v2.perception

import com.echoflow.v2.model.VisualRect

/** Positive platform evidence, never a guessed small overlay or package allowlist. */
internal object VerifiedSystemBar {
    fun matches(type: Int, active: Boolean, focused: Boolean, displayId: Int, rootMatches: Boolean,
        platformSigned: Boolean, bounds: VisualRect, platformBarRegions: List<VisualRect>): Boolean =
        type == 3 && !active && !focused && displayId == 0 && rootMatches && platformSigned &&
            !bounds.isEmpty && platformBarRegions.any { !it.isEmpty && it == bounds }
}
