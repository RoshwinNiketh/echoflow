package com.echoflow.v2.model

import java.util.concurrent.atomic.AtomicLong

enum class PerceptionStageStatus { NOT_RUN, SUCCESS, FAILED }

/** Each stage, including its payload, belongs to this process-local parent run. No codec. */
data class PerceptionStageDiagnostics(
    val status: PerceptionStageStatus = PerceptionStageStatus.NOT_RUN,
    val reason: String = "NOT_STARTED",
    val count: Int = 0,
    val durationMs: Long = 0,
    val relationCount: Int = 0,
    val contextCount: Int = 0,
)

data class PerceptionRunDiagnostics(
    val runId: Long = 0,
    val screenshot: PerceptionStageDiagnostics = PerceptionStageDiagnostics(),
    val ocr: PerceptionStageDiagnostics = PerceptionStageDiagnostics(),
    val flatGraph: PerceptionStageDiagnostics = PerceptionStageDiagnostics(),
    val spatialGraph: PerceptionStageDiagnostics = PerceptionStageDiagnostics(),
) {
    fun terminal(reason: PerceptionFailure): PerceptionRunDiagnostics {
        val why = when (reason) {
            PerceptionFailure.SAFETY_REJECTED -> "SAFETY_REJECTED"
            PerceptionFailure.OCR_FAILED, PerceptionFailure.PREPROCESS_FAILED -> "OCR_FAILED"
            PerceptionFailure.EMPTY_RESULT -> "NO_VISUAL_ELEMENTS"
            PerceptionFailure.CANCELLED, PerceptionFailure.LAUNCH_FAILED -> "RUN_CANCELLED"
            else -> reason.name
        }
        fun stopped(stage: PerceptionStageDiagnostics) = if (stage.status == PerceptionStageStatus.NOT_RUN)
            stage.copy(status = if (stage.reason == "IN_PROGRESS") PerceptionStageStatus.FAILED
                else PerceptionStageStatus.NOT_RUN, reason = why) else stage
        return copy(screenshot = stopped(screenshot), ocr = stopped(ocr),
            flatGraph = stopped(flatGraph), spatialGraph = stopped(spatialGraph))
    }

    fun describe(): String {
        fun stage(label: String, idLabel: String, value: PerceptionStageDiagnostics): String =
            "$label:\nstatus=${value.status} $idLabel=$runId runId=$runId reason=${value.reason}"
        return "Run:\nrunId=$runId\ncaptureSafetyRunId=$runId startupRunId=$runId stabilityRunId=$runId previewRunId=$runId" +
            "\n\n${stage("Screenshot", "screenshotRunId", screenshot)}" +
            "\n\n${stage("OCR", "ocrRunId", ocr)}" +
            "\n\n${stage("Flat graph", "flatGraphRunId", flatGraph)}\nelementCount=${flatGraph.count}" +
            "\n\n${stage("Spatial graph", "spatialGraphRunId", spatialGraph)}" +
            "\nspatialStageStatus=${spatialGraph.status} spatialGraphMs=${spatialGraph.durationMs}" +
            " groups=${spatialGraph.count} relations=${spatialGraph.relationCount} contexts=${spatialGraph.contextCount}"
    }

    companion object {
        fun completed(runId: Long, result: VisualPerceptionResult.Success): PerceptionRunDiagnostics {
            val succeeded = PerceptionStageDiagnostics(PerceptionStageStatus.SUCCESS, "NONE")
            val spatial = result.spatialGraph
            return PerceptionRunDiagnostics(runId, screenshot = succeeded, ocr = succeeded,
                flatGraph = succeeded.copy(count = result.graph.elements.size),
                spatialGraph = when {
                    spatial != null -> succeeded.copy(count = spatial.groups.size, relationCount = spatial.relations.size,
                        contextCount = spatial.contexts.size, durationMs = result.graph.timings.spatialGraphMs)
                    result.spatialGraphFailure != null -> PerceptionStageDiagnostics(PerceptionStageStatus.FAILED,
                        result.spatialGraphFailure.name, durationMs = result.graph.timings.spatialGraphMs)
                    else -> PerceptionStageDiagnostics(reason = "FLAT_GRAPH_ONLY")
                })
        }
    }
}

/** Shared by runtime and direct service callers; resets only with the process. */
object PerceptionRunIds {
    private val sequence = AtomicLong()
    fun next(): Long = sequence.incrementAndGet()
}
