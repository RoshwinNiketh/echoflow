package com.echoflow.v2

import com.echoflow.v2.model.*
import com.echoflow.v2.perception.*
import org.junit.Assert.*
import org.junit.Test

class CaptureImageGeometryTest {
    private val display = VisualRect(0, 0, 1272, 2800)
    private val localWindow = VisualRect(100, 200, 1100, 2200)
    private fun permission(window: VisualRect = localWindow, mode: CaptureMode = CaptureMode.WINDOW_API_34_PLUS) =
        CapturePermission(10, window, display, mode)
    private fun local() = CaptureImageGeometry.forImage(1000, 2000, permission())!!

    @Test fun exactDisplayWithInsetWindowUsesZeroOrigin() {
        val permission = permission(VisualRect(3, 6, 1269, 2793))
        val classified = CaptureImageGeometry.classify(1272, 2800, permission)
        assertEquals(ScreenshotCoordinateSpace.DISPLAY_SPACE, classified.coordinateSpace)
        assertEquals(0, classified.coordinateOffsetX); assertEquals(0, classified.coordinateOffsetY)
        assertEquals("CAPTURE_MATCHES_DISPLAY", classified.geometryReason)
        assertEquals(display, CaptureImageGeometry.forImage(1272, 2800, permission)!!.captureBounds)
    }
    @Test fun exactWindowMatchUsesItsPhysicalOrigin() {
        val classified = CaptureImageGeometry.classify(1000, 2000, permission())
        assertEquals(ScreenshotCoordinateSpace.WINDOW_LOCAL_SPACE, classified.coordinateSpace)
        assertEquals(100, classified.coordinateOffsetX); assertEquals(200, classified.coordinateOffsetY)
        assertEquals("CAPTURE_MATCHES_WINDOW", classified.geometryReason)
        assertEquals(localWindow, local().captureBounds)
    }
    @Test fun fullscreenMatchDeterministicallyPrefersDisplaySpace() {
        assertEquals(ScreenshotCoordinateSpace.DISPLAY_SPACE,
            CaptureImageGeometry.classify(1272, 2800, permission(display)).coordinateSpace)
    }
    @Test fun neitherMatchFailsWithoutToleranceOrGuessedScaling() {
        for ((width, height) in listOf(1266 to 2788, 1267 to 2787, 636 to 1400)) {
            val permission = permission(VisualRect(3, 6, 1269, 2793))
            assertEquals(ScreenshotCoordinateSpace.UNRESOLVED,
                CaptureImageGeometry.classify(width, height, permission).coordinateSpace)
            assertNull(CaptureImageGeometry.forImage(width, height, permission))
        }
    }
    @Test fun paddedSurfaceBufferCannotInferInsetsOrTransitionTransform() {
        // Physical metadata: the buffer exceeds the display by 224 pixels on both axes.
        // A later shell observation of surface insets is not capture-time app authority.
        for (window in listOf(VisualRect(2, 33, 1244, 2768), display)) {
            val permission = permission(window)
            val classified = CaptureImageGeometry.classify(1496, 3024, permission)
            assertEquals(ScreenshotCoordinateSpace.UNRESOLVED, classified.coordinateSpace)
            assertEquals("CAPTURE_MATCHES_NEITHER_DISPLAY_NOR_WINDOW", classified.geometryReason)
            assertEquals(0, classified.coordinateOffsetX)
            assertEquals(0, classified.coordinateOffsetY)
            assertNull(CaptureImageGeometry.forImage(1496, 3024, permission))
        }
    }
    @Test fun unscaledWindowLocalRectAddsOrigin() {
        val geometry = local().copy(processedWidth = 1000, processedHeight = 2000)
        assertEquals(VisualRect(150, 300, 350, 400), geometry.toOriginal(VisualRect(50, 100, 250, 200)))
    }
    @Test fun unscaledDisplayRectRemainsInPhysicalCoordinates() {
        val geometry = CaptureImageGeometry.forImage(1272, 2800, permission())!!
            .copy(processedWidth = 1272, processedHeight = 2800)
        val rect = VisualRect(50, 100, 250, 200)
        assertEquals(rect, geometry.toOriginal(rect))
    }
    @Test fun roundedProcessedScalingPrecedesWindowOffsetWithOutwardRounding() {
        val geometry = local() // 900×1800: .9 on each axis
        assertEquals(VisualRect(150, 300, 350, 400), geometry.toOriginal(VisualRect(45, 90, 225, 180)))
        assertEquals(VisualRect(101, 201, 103, 203), geometry.toOriginal(VisualRect(1, 1, 2, 2)))
    }
    @Test fun negativeAndExcessOcrBoundsClampToCapturedExtentAndDisplay() {
        assertEquals(localWindow, local().toOriginal(VisualRect(-100, -200, 5000, 6000)))
        val geometry = CaptureImageGeometry.forImage(1272, 2800, permission())!!
        assertEquals(display, geometry.toOriginal(VisualRect(-100, -200, 5000, 6000)))
        assertTrue(geometry.toOriginal(VisualRect(5000, 6000, 6000, 7000)).isEmpty)
    }
    @Test fun graphNormalizesFinalPhysicalCoordinatesAgainstDisplay() {
        val graph = VisualGraphBuilder.build(sequenceOf(OcrLine("Label", VisualRect(45, 90, 225, 180))), local())
        val element = graph.elements.single()
        assertEquals(VisualRect(150, 300, 350, 400), element.bounds)
        assertEquals(150f / 1272, element.normalizedBounds.left, .000001f)
        assertEquals(300f / 2800, element.normalizedBounds.top, .000001f)
        assertEquals(350f / 1272, element.normalizedBounds.right, .000001f)
        assertEquals(400f / 2800, element.normalizedBounds.bottom, .000001f)
    }
    @Test fun invalidWindowDimensionsRejectEvenWithExactDisplayCapture() {
        for (window in listOf(VisualRect(3, 6, 3, 2793), VisualRect(100, 200, 50, 2200), VisualRect(0, 5, 100, 5))) {
            val permission = permission(window)
            assertNull(CaptureImageGeometry.forImage(1272, 2800, permission))
            assertEquals("INVALID_WINDOW_GEOMETRY", CaptureImageGeometry.classify(1272, 2800, permission).geometryReason)
        }
    }
    @Test fun displayFallbackRequiresExactDisplayAndPreservesMaskPermission() {
        val permission = permission(mode = CaptureMode.DISPLAY_API_30_33).copy(maskedBounds = listOf(VisualRect(100, 200, 300, 400)))
        assertNull(CaptureImageGeometry.forImage(1000, 2000, permission))
        assertEquals(ScreenshotCoordinateSpace.DISPLAY_SPACE, CaptureImageGeometry.classify(1272, 2800, permission).coordinateSpace)
        assertEquals(1, permission.maskedBounds.size)
    }
    @Test fun invalidCaptureOrDisplayGeometryRejectsSafely() {
        assertNull(CaptureImageGeometry.forImage(0, 2800, permission()))
        assertNull(CaptureImageGeometry.forImage(1272, -1, permission()))
        assertNull(CaptureImageGeometry.forImage(1272, 2800, permission().copy(displayBounds = VisualRect(0, 0, 0, 2800))))
        assertNull(CaptureImageGeometry.forImage(1272, 2800, permission().copy(displayBounds = VisualRect(1, 0, 1273, 2800))))
    }
    @Test fun diagnosticsDescribeExplicitCoordinateSpaceAndAllExtents() {
        val text = CaptureImageGeometry.classify(1272, 2800, permission(VisualRect(3, 6, 1269, 2793))).describe()
        for (expected in listOf("capturedWidth=1272", "capturedHeight=2800", "displayWidth=1272", "displayHeight=2800",
            "targetWindowLeft=3", "targetWindowTop=6", "targetWindowRight=1269", "targetWindowBottom=2793",
            "targetWindowWidth=1266", "targetWindowHeight=2787", "coordinateSpace=DISPLAY_SPACE",
            "coordinateOffsetX=0", "coordinateOffsetY=0", "geometryReason=CAPTURE_MATCHES_DISPLAY")) assertTrue(text.contains(expected))
    }
}
