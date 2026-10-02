package com.echoflow.v2.model

enum class ScreenshotCoordinateSpace { DISPLAY_SPACE, WINDOW_LOCAL_SPACE, UNRESOLVED }

/** Memory-only scalar geometry; no pixels, text or platform handles. */
data class CaptureGeometryDiagnostics(
    val capturedWidth: Int, val capturedHeight: Int,
    val displayWidth: Int, val displayHeight: Int,
    val targetWindow: VisualRect,
    val coordinateSpace: ScreenshotCoordinateSpace = ScreenshotCoordinateSpace.UNRESOLVED,
    val coordinateOffsetX: Int = 0, val coordinateOffsetY: Int = 0,
    val geometryReason: String,
) {
    fun describe(): String = "Geometry:\ncapturedWidth=$capturedWidth capturedHeight=$capturedHeight" +
        "\ndisplayWidth=$displayWidth displayHeight=$displayHeight" +
        "\ntargetWindowLeft=${targetWindow.left} targetWindowTop=${targetWindow.top}" +
        " targetWindowRight=${targetWindow.right} targetWindowBottom=${targetWindow.bottom}" +
        "\ntargetWindowWidth=${targetWindow.width} targetWindowHeight=${targetWindow.height}" +
        "\ncoordinateSpace=$coordinateSpace coordinateOffsetX=$coordinateOffsetX coordinateOffsetY=$coordinateOffsetY" +
        "\ngeometryReason=$geometryReason"
}
