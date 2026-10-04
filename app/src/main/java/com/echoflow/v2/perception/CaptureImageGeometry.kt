package com.echoflow.v2.perception

import com.echoflow.v2.model.*

/** Never guess the relationship between window-local pixels and original-screen coordinates. */
internal object CaptureImageGeometry {
    fun classify(width: Int, height: Int, permission: CapturePermission): CaptureGeometryDiagnostics {
        val display = permission.displayBounds
        val window = permission.bounds
        val unresolved = CaptureGeometryDiagnostics(width, height, display.width, display.height, window,
            geometryReason = "CAPTURE_MATCHES_NEITHER_DISPLAY_NOR_WINDOW")
        if (width <= 0 || height <= 0) return unresolved.copy(geometryReason = "INVALID_CAPTURE_DIMENSIONS")
        if (display.isEmpty || display.left != 0 || display.top != 0)
            return unresolved.copy(geometryReason = "INVALID_DISPLAY_GEOMETRY")
        if (window.isEmpty || window.clamp(display.width, display.height).isEmpty)
            return unresolved.copy(geometryReason = "INVALID_WINDOW_GEOMETRY")
        if (width == display.width && height == display.height)
            return unresolved.copy(coordinateSpace = ScreenshotCoordinateSpace.DISPLAY_SPACE,
                geometryReason = "CAPTURE_MATCHES_DISPLAY")
        // API 30–33 transport captures the display: a window-sized payload has no verified mapping.
        if (permission.mode == CaptureMode.WINDOW_API_34_PLUS && width == window.width && height == window.height)
            return unresolved.copy(coordinateSpace = ScreenshotCoordinateSpace.WINDOW_LOCAL_SPACE,
                coordinateOffsetX = window.left, coordinateOffsetY = window.top,
                geometryReason = "CAPTURE_MATCHES_WINDOW")
        return unresolved
    }
    fun forImage(width: Int, height: Int, permission: CapturePermission): ImageGeometry? {
        val classification = classify(width, height, permission)
        if (classification.coordinateSpace == ScreenshotCoordinateSpace.UNRESOLVED) return null
        val resized = ImageGeometry.forScreen(width, height)
        return resized.copy(screenWidth = permission.displayBounds.width, screenHeight = permission.displayBounds.height,
            originX = classification.coordinateOffsetX, originY = classification.coordinateOffsetY)
    }
}
