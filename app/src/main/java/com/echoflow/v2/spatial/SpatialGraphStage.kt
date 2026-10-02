package com.echoflow.v2.spatial

import com.echoflow.v2.model.*

/** Worker-side postprocessing. Spatial failure must not relabel successful OCR as OCR_FAILED. */
class SpatialGraphStage(private val nanoTime: () -> Long = System::nanoTime,
    private val builder: (VisualUiGraph) -> SpatialUiGraph = SpatialGraphBuilder::build) {
    fun build(graph: VisualUiGraph, runId: Long = 0): VisualPerceptionResult.Success {
        val started = nanoTime()
        var failure: SpatialGraphFailure? = null
        val spatial = try { builder(graph) }
            catch (_: IllegalArgumentException) { failure = SpatialGraphFailure.INVALID_INPUT; null }
            catch (_: RuntimeException) { failure = SpatialGraphFailure.BUILD_FAILED; null }
            catch (_: OutOfMemoryError) { failure = SpatialGraphFailure.RESOURCE_LIMIT; null }
        val duration = ((nanoTime() - started) / 1_000_000).coerceAtLeast(0)
        val timedGraph = graph.copy(timings = graph.timings.copy(spatialGraphMs = duration))
        val result = VisualPerceptionResult.Success(timedGraph,
            spatialGraph = spatial?.copy(visualGraph = timedGraph, diagnostics = spatial.diagnostics.copy(spatialGraphMs = duration)),
            spatialGraphFailure = failure)
        return result.copy(run = PerceptionRunDiagnostics.completed(runId, result))
    }
}
