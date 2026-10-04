package com.echoflow.v2

import com.echoflow.v2.model.*

internal object SpatialGraphFixtures {
    fun element(id: Int, bounds: VisualRect, text: String = "Text $id") =
        VisualElement(id, VisualElementKind.TEXT, text, bounds, NormalizedRect(0f, 0f, 0f, 0f))
    fun graph(elements: List<VisualElement>, width: Int = 1000, height: Int = 2000) = VisualUiGraph(
        capturedAtEpochMs = 1, targetPackage = "org.example.target", screenWidth = width, screenHeight = height,
        processedWidth = width / 2, processedHeight = height / 2, scaleX = .5, scaleY = .5,
        elements = elements, timings = PerceptionTimings(ocrMs = 200, graphMs = 5, totalMs = 250))
    /** User-supplied physical geometry only. Neutral synthetic text; never executable app policy. */
    fun observedMenu(): VisualUiGraph {
        val coordinates = listOf(
            0 to VisualRect(214, 264, 509, 321), 2 to VisualRect(45, 446, 775, 495),
            3 to VisualRect(45, 642, 644, 690), 4 to VisualRect(45, 721, 581, 786),
            5 to VisualRect(43, 797, 380, 850), 6 to VisualRect(206, 878, 540, 928),
            7 to VisualRect(40, 975, 150, 1015), 8 to VisualRect(1114, 1036, 1143, 1066),
            9 to VisualRect(889, 1056, 1027, 1103), 10 to VisualRect(43, 1071, 576, 1114),
            11 to VisualRect(43, 1130, 613, 1166), 12 to VisualRect(825, 1171, 1105, 1206),
            14 to VisualRect(45, 1678, 644, 1727), 15 to VisualRect(45, 1765, 343, 1822),
            16 to VisualRect(206, 1849, 543, 1892), 17 to VisualRect(40, 1941, 150, 1978),
            18 to VisualRect(46, 2034, 504, 2079), 19 to VisualRect(43, 2087, 624, 2141),
            20 to VisualRect(889, 2093, 1027, 2141), 21 to VisualRect(45, 2154, 490, 2189),
            22 to VisualRect(825, 2208, 1105, 2244))
        return graph(coordinates.map { element(it.first, it.second) }, 1272, 2800)
    }
    fun longGraph(): VisualUiGraph = graph((0 until 200).map {
        val x = it % 5 * 190 + 10; val y = it / 5 * 45 + 10
        element(it, VisualRect(x, y, x + 130, y + 30))
    })
}
