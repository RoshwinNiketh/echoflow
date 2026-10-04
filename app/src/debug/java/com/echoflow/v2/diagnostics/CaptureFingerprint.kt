package com.echoflow.v2.diagnostics

import com.echoflow.v2.model.*
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale
import kotlin.math.roundToInt

/** Conservative generic vocabulary; not an app-specific selector or action policy. */
internal object StableAnchorClassifier {
    enum class Exclusion { DIGITS, CURRENCY, TIME_OR_COUNT, UNRECOGNIZED, LIMIT }
    data class Classification(val anchor: String? = null, val excluded: Exclusion? = null)
    private val anchors = setOf("add", "remove", "cancel", "done", "close", "back", "next", "continue",
        "apply", "clear", "reset", "save", "search", "filter", "sort", "select", "choose",
        "customize", "customise", "view cart", "add to cart", "cart", "offers", "menu", "checkout",
        "optional", "required", "select all", "clear all", "confirm")
    private val volatileWords = setOf("zero", "one", "two", "three", "four", "five", "six", "seven",
        "eight", "nine", "ten", "eleven", "twelve", "quantity", "qty", "count", "items", "item",
        "minute", "minutes", "min", "mins", "hour", "hours", "hrs", "second", "seconds", "sec",
        "am", "pm", "today", "tomorrow", "yesterday", "now", "usd", "inr", "eur", "rs", "rupees")
    fun classify(text: String): Classification {
        if (text.length > 160) return Classification(excluded = Exclusion.LIMIT)
        val n = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
            .trim().replace(Regex("\\s+"), " ")
        if (n.any { Character.isDigit(it) }) return Classification(excluded = Exclusion.DIGITS)
        if (n.any { Character.getType(it) == Character.CURRENCY_SYMBOL.toInt() || it == '%' })
            return Classification(excluded = Exclusion.CURRENCY)
        if (n.split(Regex("[^\\p{L}]+" )).any { it in volatileWords })
            return Classification(excluded = Exclusion.TIME_OR_COUNT)
        return if (n in anchors) Classification(anchor = n) else Classification(excluded = Exclusion.UNRECOGNIZED)
    }
}

/** History retains these scalars/hashes only, never graphs, OCR text or screenshots. */
internal data class CaptureFingerprint(val packageHash: String, val windowType: Int, val maskHash: String,
    val geometryHash: String, val anchorHash: String, val hash: String,
    val elements: Map<String, Int>, val groups: Map<String, Int>, val anchors: Map<String, Int>,
    val elementCount: Int, val groupCount: Int, val anchorCount: Int, val excludedCount: Int)
internal data class FingerprintComputation(val value: CaptureFingerprint? = null, val unavailable: String? = null)
internal data class FingerprintScore(val total: Double, val elements: Double, val groups: Double, val anchors: Double)

internal object CaptureFingerprintComputer {
    private const val GRID = 32
    fun compute(result: VisualPerceptionResult): FingerprintComputation {
        val success = result as? VisualPerceptionResult.Success ?: return missing("CAPTURE_REFUSED")
        val graph = success.graph; val d = success.diagnostics ?: return missing("NO_CAPTURE_METADATA")
        val spatial = success.spatialGraph ?: return missing("NO_SPATIAL_GRAPH")
        if (d.transport != "DISPLAY_CROP_API_34_PLUS") return missing("UNSUPPORTED_TRANSPORT")
        if (d.captureSafety.decision != CaptureSafetyDecision.ALLOW_LOCAL_PERCEPTION || !d.captureSafety.metadataComplete)
            return missing("PRIVACY_INCOMPLETE")
        if (!d.hasConsistentMaskEvidence() || d.maskSummary?.refusalRequired != false) return missing("MASK_EVIDENCE_UNAVAILABLE")
        val pkg = graph.targetPackage?.takeIf { it.isNotBlank() } ?: return missing("NO_PACKAGE")
        val type = d.chosenWindowType?.takeIf { it > 0 } ?: return missing("NO_WINDOW_TYPE")
        if (graph.truncatedElements != 0 || graph.elements.isEmpty() || graph.elements.size > 200 ||
            graph.screenWidth <= 0 || graph.screenHeight <= 0 || spatial.visualGraph != graph ||
            spatial.groups.size > 200) return missing("INCOMPLETE_GRAPH")
        val ids = graph.elements.map { it.id }
        val members = spatial.groups.flatMap { it.memberIds }
        if (ids.distinct().size != ids.size || members.sorted() != ids.sorted() ||
            spatial.groups.map { it.id }.distinct().size != spatial.groups.size ||
            spatial.groups.any { it.memberIds.isEmpty() || it.memberIds.size > 32 }) return missing("INVALID_GROUPS")
        val rects = graph.elements.map { it.bounds } + spatial.groups.map { it.bounds } + d.maskedRegions
        if (rects.any { it.isEmpty || it.left < 0 || it.top < 0 || it.right > graph.screenWidth || it.bottom > graph.screenHeight })
            return missing("INVALID_GEOMETRY")
        fun geometry(r: VisualRect) = listOf(r.left.toDouble() / graph.screenWidth, r.top.toDouble() / graph.screenHeight,
            r.right.toDouble() / graph.screenWidth, r.bottom.toDouble() / graph.screenHeight)
            .joinToString(",") { (it * GRID).roundToInt().toString() }
        val elements = graph.elements.map { "${it.kind}:${geometry(it.bounds)}" }.groupingBy { it }.eachCount().toSortedMap()
        val groups = spatial.groups.map { "${geometry(it.bounds)}:${it.memberIds.size}" }.groupingBy { it }.eachCount().toSortedMap()
        val anchorTokens = graph.elements.mapNotNull { StableAnchorClassifier.classify(it.text).anchor?.let(::sha) }
        val anchors = anchorTokens.groupingBy { it }.eachCount().toSortedMap()
        val maskHash = sha(d.maskedRegions.map(::geometry).sorted().joinToString(";"))
        val geometryHash = sha("v1|$elements|$groups|$maskHash")
        val anchorHash = sha(anchors.toString())
        val packageHash = sha(pkg)
        return FingerprintComputation(CaptureFingerprint(packageHash, type, maskHash, geometryHash, anchorHash,
            sha("v1|$packageHash|$type|$geometryHash|$anchorHash"), elements, groups, anchors,
            graph.elements.size, spatial.groups.size, anchorTokens.size, graph.elements.size - anchorTokens.size))
    }
    fun score(a: CaptureFingerprint, b: CaptureFingerprint): FingerprintScore? {
        if (a.maskHash != b.maskHash) return null // Different hidden areas are not comparable evidence.
        if (a.packageHash != b.packageHash || a.windowType != b.windowType) return FingerprintScore(0.0, 0.0, 0.0, 0.0)
        val e = jaccard(a.elements, b.elements); val g = jaccard(a.groups, b.groups)
        val anchors = jaccard(a.anchors, b.anchors)
        return FingerprintScore(.45 * e + .30 * g + .25 * anchors, e, g, anchors)
    }
    private fun jaccard(a: Map<String, Int>, b: Map<String, Int>): Double {
        val keys = a.keys + b.keys
        val union = keys.sumOf { maxOf(a[it] ?: 0, b[it] ?: 0) }
        // No observed anchors is missing evidence, not perfect agreement.
        return if (union == 0) 0.0 else keys.sumOf { minOf(a[it] ?: 0, b[it] ?: 0) }.toDouble() / union
    }
    private fun missing(reason: String) = FingerprintComputation(unavailable = reason)
    private fun sha(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 255) }
}

/** Candidate threshold is diagnostic only and requires a gap larger than observed same-state spread. */
internal object FingerprintCalibration {
    data class Result(val same: List<Double>, val different: List<Double>, val status: String,
        val gap: Double? = null, val requiredMargin: Double? = null, val threshold: Double? = null)
    fun calibrate(same: List<Double>, different: List<Double>, complete: Boolean): Result {
        if (!complete || same.isEmpty() || different.isEmpty() || (same + different).any { !it.isFinite() || it !in 0.0..1.0 })
            return Result(same, different, "INCOMPLETE_NO_THRESHOLD")
        val gap = same.min() - different.max()
        val required = maxOf(0.000001, same.max() - same.min())
        return if (gap > required) Result(same, different, "PILOT_GAP_REQUIRES_HELD_OUT_VALIDATION", gap, required,
            (same.min() + different.max()) / 2)
        else Result(same, different, "INADEQUATE_NO_CLEAR_MARGIN", gap, required)
    }
}
