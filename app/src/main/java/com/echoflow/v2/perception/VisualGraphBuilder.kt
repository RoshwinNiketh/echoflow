package com.echoflow.v2.perception

import com.echoflow.v2.model.*
import java.util.PriorityQueue

data class OcrLine(val text: String, val bounds: VisualRect?)
data class GraphElements(val elements: List<VisualElement>, val truncatedElements: Int,
    val rejectionCounts: OcrRejectionCounts)

/** Pure pixel-OCR normalization. No accessibility selectors or semantic roles. */
object VisualGraphBuilder {
    const val MAX_TEXT_CODE_POINTS = 160
    const val MAX_ELEMENTS = 200
    private data class Candidate(val text: String, val bounds: VisualRect)
    private val readingOrder = compareBy<Candidate>({ it.bounds.top }, { it.bounds.left },
        { it.bounds.bottom }, { it.bounds.right }, { it.text })

    fun boundedText(text: String): String? {
        val clean = text.trim()
        if (clean.isBlank()) return null
        val count = clean.codePointCount(0, clean.length)
        return if (count <= MAX_TEXT_CODE_POINTS) clean
            else clean.substring(0, clean.offsetByCodePoints(0, MAX_TEXT_CODE_POINTS))
    }

    fun build(lines: Sequence<OcrLine>, geometry: ImageGeometry): GraphElements {
        // Keep only the first 200 in reading order even if OCR returns a pathological screen.
        val retained = PriorityQueue(MAX_ELEMENTS, readingOrder.reversed())
        var useful = 0
        var inputCount = 0; var blank = 0; var noBounds = 0; var invalid = 0; var other = 0
        for (line in lines) {
            inputCount++
            val text = boundedText(line.text)
            if (text == null) { blank++; continue }
            val input = line.bounds
            if (input == null) { noBounds++; continue }
            if (input.isEmpty) { invalid++; continue }
            val bounds = geometry.toOriginal(input)
            if (bounds.isEmpty) { other++; continue }
            useful++
            retained.add(Candidate(text, bounds))
            if (retained.size > MAX_ELEMENTS) retained.poll()
        }
        val elements = retained.sortedWith(readingOrder).mapIndexed { id, c ->
            VisualElement(id, VisualElementKind.TEXT, c.text, c.bounds,
                c.bounds.normalized(geometry.screenWidth, geometry.screenHeight))
        }
        val truncated = useful - elements.size
        return GraphElements(java.util.Collections.unmodifiableList(elements), truncated,
            OcrRejectionCounts(inputCount, elements.size, blank, noBounds, invalid, other + truncated))
    }
}
