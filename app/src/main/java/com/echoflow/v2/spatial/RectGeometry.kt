package com.echoflow.v2.spatial

import com.echoflow.v2.model.VisualRect
import kotlin.math.hypot

/** Physical-screen rectangles. Ratios divide by the smaller valid dimension; touching is not overlap. */
object RectGeometry {
    fun area(rect: VisualRect): Long = rect.width.toLong() * rect.height
    fun horizontalOverlapPx(a: VisualRect, b: VisualRect): Int =
        (minOf(a.right.toLong(), b.right.toLong()) - maxOf(a.left.toLong(), b.left.toLong())).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
    fun verticalOverlapPx(a: VisualRect, b: VisualRect): Int =
        (minOf(a.bottom.toLong(), b.bottom.toLong()) - maxOf(a.top.toLong(), b.top.toLong())).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
    fun horizontalOverlapRatio(a: VisualRect, b: VisualRect): Double =
        if (a.isEmpty || b.isEmpty) 0.0 else horizontalOverlapPx(a, b).toDouble() / minOf(a.width, b.width)
    fun verticalOverlapRatio(a: VisualRect, b: VisualRect): Double =
        if (a.isEmpty || b.isEmpty) 0.0 else verticalOverlapPx(a, b).toDouble() / minOf(a.height, b.height)
    fun horizontalGap(a: VisualRect, b: VisualRect): Double =
        maxOf(0L, a.left.toLong() - b.right, b.left.toLong() - a.right).toDouble()
    fun verticalGap(a: VisualRect, b: VisualRect): Double =
        maxOf(0L, a.top.toLong() - b.bottom, b.top.toLong() - a.bottom).toDouble()
    fun centerX(rect: VisualRect): Double = (rect.left.toDouble() + rect.right) / 2
    fun centerY(rect: VisualRect): Double = (rect.top.toDouble() + rect.bottom) / 2
    fun centerDistance(a: VisualRect, b: VisualRect): Double = hypot(centerX(a) - centerX(b), centerY(a) - centerY(b))
    fun normalizedCenterDistance(a: VisualRect, b: VisualRect, screenWidth: Int, screenHeight: Int): Double {
        require(screenWidth > 0 && screenHeight > 0)
        return hypot((centerX(a) - centerX(b)) / screenWidth, (centerY(a) - centerY(b)) / screenHeight)
    }
    fun union(a: VisualRect, b: VisualRect): VisualRect = when {
        a.isEmpty -> b
        b.isEmpty -> a
        else -> VisualRect(minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom))
    }
    fun contains(outer: VisualRect, inner: VisualRect): Boolean = !outer.isEmpty && !inner.isEmpty &&
        outer.left <= inner.left && outer.top <= inner.top && outer.right >= inner.right && outer.bottom >= inner.bottom
    fun intersects(a: VisualRect, b: VisualRect): Boolean = !a.isEmpty && !b.isEmpty &&
        horizontalOverlapPx(a, b) > 0 && verticalOverlapPx(a, b) > 0
}
