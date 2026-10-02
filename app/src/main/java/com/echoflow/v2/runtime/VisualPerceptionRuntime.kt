package com.echoflow.v2.runtime

import com.echoflow.v2.model.*
import com.echoflow.v2.spatial.SpatialGraphFormatter

interface VisualPerceptionPort {
    /** Arms a bounded stability watch and OCRs its final frame. Does not start a V1 session. */
    fun captureOnce(targetPackage: String, callback: (VisualPerceptionResult) -> Unit)
    /** Parent run ties all stage payloads to one request. Legacy ports are adapted at this boundary. */
    fun captureOnce(targetPackage: String, runId: Long, callback: (VisualPerceptionResult) -> Unit) {
        captureOnce(targetPackage) { value ->
            callback(if (value.run.runId != 0L) value else when (value) {
                is VisualPerceptionResult.Success -> value.copy(run = PerceptionRunDiagnostics.completed(runId, value))
                is VisualPerceptionResult.Failure -> value.copy(run = PerceptionRunDiagnostics(runId).terminal(value.reason))
            })
        }
    }
    fun cancel()
    /** Transfers the approved small preview during completion; never exposes a full screenshot. */
    fun takePreview(): BenchmarkPreview? = null
}

/** Process-local, synchronized diagnostics. No persistence, logging or network consumer. */
class VisualPerceptionRuntime : AutoCloseable {
    @Volatile var port: VisualPerceptionPort? = null
    private var ticket = 0L
    private var runId = 0L
    private var processing = false
    private var closed = false
    private var result: VisualPerceptionResult? = null
    private val preview = MemoryPreviewSlot<BenchmarkPreview>()
    private val previewListeners = mutableSetOf<() -> Unit>()
    @Synchronized fun addPreviewListener(listener: () -> Unit) { previewListeners.add(listener) }
    @Synchronized fun removePreviewListener(listener: () -> Unit) { previewListeners.remove(listener) }
    @Synchronized fun clearPreview() {
        preview.clear()
        previewListeners.toList().forEach { it() }
    }
    /** A separate small UI copy, released on dialog dismissal; the runtime remains its own owner. */
    fun previewForDisplay(): android.graphics.Bitmap? = try { preview.read { it?.displayCopy() } }
        catch (_: RuntimeException) { null }
        catch (_: OutOfMemoryError) { null }
    @Synchronized fun isProcessing(): Boolean = processing
    @Synchronized fun lastResult(): VisualPerceptionResult? = result
    @Synchronized fun currentRunId(): Long = runId
    @Synchronized fun lastSpatialGraph(): SpatialUiGraph? = (result as? VisualPerceptionResult.Success)?.spatialGraph

    @Synchronized fun captureOnce(targetPackage: String): Boolean {
        if (processing || closed) return false
        runId = PerceptionRunIds.next()
        result = null
        processing = true
        clearPreview()
        val currentPort = port ?: run {
            processing = false
            result = VisualPerceptionResult.Failure(PerceptionFailure.SERVICE_NOT_CONNECTED,
                "Enable EchoFlow accessibility first", run = PerceptionRunDiagnostics(runId).terminal(PerceptionFailure.SERVICE_NOT_CONNECTED))
            return false
        }
        val currentTicket = ++ticket
        val currentRunId = runId
        currentPort.captureOnce(targetPackage, currentRunId) { value ->
            val receivedPreview = currentPort.takePreview()
            synchronized(this) {
                if (!closed && processing && ticket == currentTicket && value.run.runId == currentRunId) {
                    result = value; processing = false
                    if (BenchmarkPreviewPolicy.mayRetain(value) && BenchmarkPreviewPolicy.belongsToRun(currentRunId, receivedPreview?.runId)) preview.replace(receivedPreview)
                    else { receivedPreview?.close(); preview.clear() }
                    previewListeners.toList().forEach { it() }
                } else receivedPreview?.close()
            }
        }
        return true
    }

    @Synchronized fun cancelLaunch() {
        clearPreview()
        ++ticket; processing = false
        result = VisualPerceptionResult.Failure(PerceptionFailure.LAUNCH_FAILED, "Could not launch the selected app",
            run = PerceptionRunDiagnostics(runId).terminal(PerceptionFailure.LAUNCH_FAILED))
        port?.cancel()
    }

    @Synchronized override fun close() {
        closed = true; ++ticket; processing = false; result = null; clearPreview(); preview.close()
        previewListeners.clear()
        port?.cancel(); port = null
    }

    @Synchronized fun describe(): String = when (val value = result) {
        null -> (if (processing) "V2 Perception: CURRENT RUN IN PROGRESS" else "V2 Perception: No capture yet") +
            "\n\n${PerceptionRunDiagnostics(runId).describe()}\n\n${CaptureSafetyDiagnostics().describe()}"
        is VisualPerceptionResult.Failure -> "V2 Perception: ${value.reason}\n${value.message}" +
            "\nStage statuses describe work performed in this run; no graph was published." +
            "\n\n${value.run.describe()}" +
            (if (value.diagnostics == null) "\n\n${CaptureSafetyDiagnostics().describe()}" else "") +
            describeFrameChoice(value.diagnostics) +
            (value.timings?.let { "\n${describeTimings(it)}" } ?: "") +
            (value.diagnostics?.let { "\n\n${it.describe()}" } ?: "")
        is VisualPerceptionResult.Success -> with(value.graph) {
            "V2 Perception: SUCCESS\nTarget: $targetPackage\nScreen: ${screenWidth}×${screenHeight}" +
                "\n\n${value.run.describe()}" +
                (if (value.diagnostics == null) "\n\n${CaptureSafetyDiagnostics().describe()}" else "") +
                describeFrameChoice(value.diagnostics) +
                "\nOCR: ${processedWidth}×${processedHeight}\nScale: $scaleX, $scaleY" +
                "\nElements: ${elements.size}\nTruncated: $truncatedElements\n\n${describeTimings(timings)}" +
                (value.diagnostics?.let { "\n\n${it.describe()}" } ?: "") +
                "\n\nElements (first 40):\n" + elements.take(40).joinToString("\n") {
                    "#${it.id} \"${it.text}\" [${it.bounds.left},${it.bounds.top} → ${it.bounds.right},${it.bounds.bottom}]"
                } + (value.spatialGraph?.takeIf { value.run.spatialGraph.status == PerceptionStageStatus.SUCCESS }
                    ?.let { "\n\n${SpatialGraphFormatter.describe(it)}" }
                    ?: value.spatialGraphFailure?.let { "\n\nSpatial graph: $it (flat OCR graph remains available)" } ?: "")
        }
    }
    private fun describeFrameChoice(diagnostics: CaptureDiagnostics?): String =
        if (diagnostics?.stability?.stabilityTimeout == true && diagnostics.ocr.primaryRaw != null)
            if (diagnostics.startup.launchTimeout) "\nOCR used the latest current-generation frame after launch timeout"
            else "\nOCR used the latest valid frame after stability timeout" else ""
    private fun describeTimings(t: PerceptionTimings) =
        "Timings:\ncapture=${t.captureMs}ms\npreprocess=${t.preprocessMs}ms\nocr=${t.ocrMs}ms\ngraph=${t.graphMs}ms\nspatialGraphMs=${t.spatialGraphMs}ms\ntotal=${t.totalMs}ms"
}

object BenchmarkPreviewPolicy {
    fun belongsToRun(currentRunId: Long, previewRunId: Long?): Boolean = currentRunId > 0 && currentRunId == previewRunId
    fun mayRetain(result: VisualPerceptionResult): Boolean = when (result) {
        is VisualPerceptionResult.Success -> true
        is VisualPerceptionResult.Failure -> result.reason in setOf(PerceptionFailure.EMPTY_RESULT,
            PerceptionFailure.OCR_FAILED, PerceptionFailure.PREPROCESS_FAILED)
    }
}
