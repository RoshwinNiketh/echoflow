package com.echoflow.v2.diagnostics

import com.echoflow.v2.model.*
import java.util.Locale

/** User-declared labels only: 4/5 are never negative examples in either view. */
internal object FingerprintProtocolLabels {
    data class PairLabel(val first: Int, val second: Int, val same: Boolean)
    fun pairs(popupSlots: IntRange): List<PairLabel> {
        val slots = popupSlots.toList() + listOf(6, 7)
        return slots.flatMapIndexed { i, a -> slots.drop(i + 1).map { b ->
            PairLabel(a, b, a in popupSlots && b in popupSlots)
        } }
    }
}

/** Per-runtime bounded DEBUG history. No logging, codecs, disk, pixels or raw labels. */
internal class CaptureFingerprintHistory {
    companion object { const val CAPACITY = 12 }
    internal data class Entry(val slot: Int, val runId: Long, val outcome: String, val maskSummary: String,
        val fingerprint: FingerprintComputation)
    private val entries = ArrayDeque<Entry>()
    private var nextSlot = 1
    fun record(result: VisualPerceptionResult) {
        try {
            val d = when (result) { is VisualPerceptionResult.Success -> result.diagnostics; is VisualPerceptionResult.Failure -> result.diagnostics }
            val outcome = when (result) { is VisualPerceptionResult.Success -> "ACCEPT"; is VisualPerceptionResult.Failure -> "REFUSE:${result.reason.name}" }
            entries.addLast(Entry(nextSlot++, result.run.runId, outcome,
                d?.maskSummary?.describe() ?: "Mask summary UNAVAILABLE", CaptureFingerprintComputer.compute(result)))
            while (entries.size > CAPACITY) entries.removeFirst()
        } catch (_: RuntimeException) {
            // Diagnostics never affect the capture result. No exception text or request content retained.
            entries.addLast(Entry(nextSlot++, result.run.runId, "DIAGNOSTIC_UNAVAILABLE", "Mask summary UNAVAILABLE",
                FingerprintComputation(unavailable = "COMPUTATION_FAILED")))
            while (entries.size > CAPACITY) entries.removeFirst()
        }
    }
    fun clear() { entries.clear(); nextSlot = 1 }
    internal fun snapshot(): List<Entry> = entries.toList()
    fun describe(calibrateProtocol: Boolean = false): String {
        val values = snapshot()
        return buildString {
            append("V2 fingerprint DEBUG - RAM ONLY - READ ONLY\nNo execution/matching authority; history capacity=$CAPACITY\n")
            values.forEach { entry ->
                append("\nCapture ${entry.slot} runId=${entry.runId} ${entry.outcome}\n${entry.maskSummary}\n")
                val f = entry.fingerprint.value
                if (f == null) append("fingerprint=UNAVAILABLE:${entry.fingerprint.unavailable}\n")
                else append("fingerprint=${f.hash}\ngeometryHash=${f.geometryHash} anchorHash=${f.anchorHash}\n" +
                    "elementCount=${f.elementCount} groupCount=${f.groupCount} stableAnchorCount=${f.anchorCount} excludedTextCount=${f.excludedCount}\n")
            }
            append("\nPairwise score matrix (E=.45, G=.30, A=.25; NA=unavailable/mask changed)\n")
            append("slot " + values.joinToString(" ") { it.slot.toString() } + "\n")
            values.forEach { a -> append("${a.slot} " + values.joinToString(" ") { b ->
                pair(a, b)?.let { format(it.total) } ?: "NA"
            } + "\n") }
            append("\nPair components: element/group/anchor Jaccard\n")
            values.forEachIndexed { i, a -> values.drop(i + 1).forEach { b ->
                val s = pair(a, b)
                append("${a.slot}-${b.slot}: " + (s?.let { "${format(it.elements)}/${format(it.groups)}/${format(it.anchors)}" } ?: "NA") + "\n")
            } }
            if (!calibrateProtocol) { append("\nCalibration NOT REQUESTED. Complete the seven-slot protocol before scoring its labels.\n"); return@buildString }
            append("\nUSER-DECLARED SEPARATION CHECK n=7 (no automatic state inference)\n" +
                "PRIMARY: slots 1-5=same popup, including scroll/selection change; 6=menu; 7=different sheet.\n" +
                "Negatives: 6/7 versus popup slots, and 6 versus 7.\n")
            val complete = values.size == 7 && values.map { it.slot } == (1..7).toList() &&
                values.all { it.fingerprint.value?.anchorCount?.let { n -> n > 0 } == true }
            for ((name, popupSlots) in listOf("1-3-only view (4/5 excluded)" to (1..3),
                "1-5 view (PRIMARY; scroll/selection invariant)" to (1..5))) {
                val same = mutableListOf<Double>(); val different = mutableListOf<Double>()
                var viewComplete = complete
                val bySlot = values.associateBy { it.slot }
                FingerprintProtocolLabels.pairs(popupSlots).forEach { label ->
                    val a = bySlot[label.first]; val b = bySlot[label.second]
                    val score = if (a != null && b != null) pair(a, b) else null
                    if (score == null) viewComplete = false
                    else if (label.same) same += score.total else different += score.total
                }
                val c = FingerprintCalibration.calibrate(same, different, viewComplete)
                append("\n$name\n")
                append(distribution("same-state", c.same)); append(distribution("different-state", c.different))
                val verdict = when { c.threshold != null -> "PASS"; c.status == "INCOMPLETE_NO_THRESHOLD" -> "INCOMPLETE"; else -> "FAIL" }
                append("separationCheck=$verdict n=7 status=${c.status} gap=${c.gap?.let(::format)} requiredMargin=${c.requiredMargin?.let(::format)}\n")
                append("candidateThreshold=${c.threshold?.let(::format) ?: "NONE"} (provisional, n=7; no runtime authority)\n")
            }
            append("Overlapping distributions mean this fingerprint is inadequate. No planner/CLICK use.\n")
        }
    }
    private fun pair(a: Entry, b: Entry): FingerprintScore? {
        val x = a.fingerprint.value ?: return null; val y = b.fingerprint.value ?: return null
        return CaptureFingerprintComputer.score(x, y)
    }
    private fun distribution(label: String, values: List<Double>) = "$label n=${values.size} " +
        (if (values.isEmpty()) "UNAVAILABLE" else "min=${format(values.min())} max=${format(values.max())} mean=${format(values.average())} " +
            "sorted=${values.sorted().joinToString(",", "[", "]") { format(it) }}") + "\n"
    private fun format(value: Double) = String.format(Locale.ROOT, "%.6f", value)
}
