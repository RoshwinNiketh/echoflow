package com.echoflow.v2

import com.echoflow.v2.model.VisualRect
import com.echoflow.v2.spatial.RectGeometry as G
import org.junit.Assert.*
import org.junit.Test

class RectGeometryTest {
    private val a = VisualRect(10, 20, 110, 70)
    @Test fun dimensionsCentersAndArea() {
        assertEquals(100, a.width); assertEquals(50, a.height)
        assertEquals(60.0, G.centerX(a), 0.0); assertEquals(45.0, G.centerY(a), 0.0)
        assertEquals(5000L, G.area(a))
    }
    @Test fun overlapRatiosUseSmallerDimension() {
        val b = VisualRect(60, 45, 260, 145)
        assertEquals(50, G.horizontalOverlapPx(a, b)); assertEquals(25, G.verticalOverlapPx(a, b))
        assertEquals(.5, G.horizontalOverlapRatio(a, b), 0.0); assertEquals(.5, G.verticalOverlapRatio(a, b), 0.0)
    }
    @Test fun gapsAreSymmetricAndZeroForOverlappingAxes() {
        val b = VisualRect(150, 100, 200, 130)
        assertEquals(40.0, G.horizontalGap(a, b), 0.0); assertEquals(30.0, G.verticalGap(a, b), 0.0)
        assertEquals(G.horizontalGap(a, b), G.horizontalGap(b, a), 0.0)
        assertEquals(0.0, G.horizontalGap(a, a), 0.0)
    }
    @Test fun touchingEdgesAreNotIntersection() {
        val b = VisualRect(110, 20, 210, 70)
        assertEquals(0, G.horizontalOverlapPx(a, b)); assertEquals(0.0, G.horizontalGap(a, b), 0.0)
        assertFalse(G.intersects(a, b)); assertTrue(G.intersects(a, VisualRect(109, 20, 210, 70)))
    }
    @Test fun unionAndContainment() {
        val b = VisualRect(50, 40, 200, 90)
        val union = G.union(a, b)
        assertEquals(VisualRect(10, 20, 200, 90), union)
        assertTrue(G.contains(union, a)); assertTrue(G.contains(union, b)); assertFalse(G.contains(a, b))
        assertTrue(a.contains(10f, 20f)); assertFalse(a.contains(110f, 30f))
    }
    @Test fun emptyAndInvalidRectanglesHaveNoOverlapOrContainment() {
        val empty = VisualRect(10, 20, 10, 30)
        assertEquals(0L, G.area(empty)); assertEquals(0.0, G.verticalOverlapRatio(a, empty), 0.0)
        assertFalse(G.intersects(a, empty)); assertFalse(G.contains(a, empty)); assertEquals(a, G.union(empty, a))
    }
    @Test fun physicalAndNormalizedDistance() {
        val b = VisualRect(310, 420, 410, 470)
        assertEquals(500.0, G.centerDistance(a, b), .000001)
        assertEquals(kotlin.math.hypot(.3, .2), G.normalizedCenterDistance(a, b, 1000, 2000), .000001)
    }
    @Test fun normalizedDistanceIsResolutionIndependent() {
        val a = VisualRect(10, 20, 20, 40); val b = VisualRect(50, 100, 60, 120)
        fun scaled(r: VisualRect) = VisualRect(r.left * 3, r.top * 3, r.right * 3, r.bottom * 3)
        assertEquals(G.normalizedCenterDistance(a, b, 100, 200), G.normalizedCenterDistance(scaled(a), scaled(b), 300, 600), 0.0)
    }
    @Test fun extremeGapsAndCentersDoNotOverflow() {
        val left = VisualRect(Int.MIN_VALUE, 0, Int.MIN_VALUE + 10, 10)
        val right = VisualRect(Int.MAX_VALUE - 10, 0, Int.MAX_VALUE, 10)
        assertTrue(G.horizontalGap(left, right) > Int.MAX_VALUE)
        assertTrue(G.centerDistance(left, right).isFinite())
        assertEquals(-.5, G.centerX(VisualRect(Int.MIN_VALUE, 0, Int.MAX_VALUE, 10)), 0.0)
    }
    @Test fun screenClampRetainsHalfOpenBounds() {
        assertEquals(VisualRect(0, 0, 100, 200), VisualRect(-10, -20, 200, 500).clamp(100, 200))
    }
}
