package com.echoflow.v2

import com.echoflow.v2.model.*
import com.echoflow.v2.runtime.*
import com.echoflow.v2.spatial.*
import org.junit.Assert.*
import org.junit.Test

class SpatialGraphRuntimeTest {
    @Test fun stageRecordsOnlySpatialDurationAndKeepsFlatOcrFields() {
        var clock = 100_000_000L
        val flat = SpatialGraphFixtures.observedMenu()
        val result = SpatialGraphStage({ clock.also { clock += 4_900_000 } }).build(flat)
        assertEquals(4L, result.graph.timings.spatialGraphMs)
        assertEquals(4L, result.spatialGraph!!.diagnostics.spatialGraphMs)
        assertEquals(flat.elements, result.graph.elements)
        assertEquals(flat.timings.ocrMs, result.graph.timings.ocrMs)
        assertEquals(flat.timings.graphMs, result.graph.timings.graphMs)
        assertEquals(result.graph, result.spatialGraph!!.visualGraph)
    }
    @Test fun finalTotalTimingsStayConsistentAcrossBothGraphs() {
        val result = SpatialGraphStage().build(SpatialGraphFixtures.observedMenu())
        val finalized = result.withTimings(result.graph.timings.copy(totalMs = 500))
        assertEquals(500L, finalized.graph.timings.totalMs)
        assertSame(finalized.graph, finalized.spatialGraph!!.visualGraph)
    }
    @Test fun spatialFailureDoesNotRelabelSuccessfulOcrOrExposeExceptionText() {
        val flat = SpatialGraphFixtures.observedMenu()
        val result = SpatialGraphStage(builder = { throw IllegalStateException("private text") }).build(flat)
        assertEquals(SpatialGraphFailure.BUILD_FAILED, result.spatialGraphFailure)
        assertNull(result.spatialGraph); assertEquals(flat.elements, result.graph.elements)
        assertFalse(result.toString().contains("private text"))
    }
    @Test fun invalidInputAndMemoryFailureRemainExplicitSpatialFailures() {
        assertEquals(SpatialGraphFailure.INVALID_INPUT,
            SpatialGraphStage().build(SpatialGraphFixtures.graph(emptyList(), width = 0)).spatialGraphFailure)
        assertEquals(SpatialGraphFailure.RESOURCE_LIMIT,
            SpatialGraphStage(builder = { throw OutOfMemoryError() }).build(SpatialGraphFixtures.observedMenu()).spatialGraphFailure)
    }
    @Test fun runtimeKeepsOnlyMostRecentSpatialGraphAndDropsItOnNewCaptureFailureAndClose() {
        var callback: ((VisualPerceptionResult) -> Unit)? = null
        val runtime = VisualPerceptionRuntime().apply { port = object : VisualPerceptionPort {
            override fun captureOnce(targetPackage: String, cb: (VisualPerceptionResult) -> Unit) { callback = cb }
            override fun cancel() = Unit
        } }
        val first = SpatialGraphStage().build(SpatialGraphFixtures.observedMenu())
        assertTrue(runtime.captureOnce("org.example.target")); callback!!(first)
        assertSame(first.spatialGraph, runtime.lastSpatialGraph())
        assertTrue(runtime.describe().contains("Spatial graph (physical screen coordinates"))
        assertTrue(runtime.describe().contains("Elements (first 40)"))
        assertTrue(runtime.captureOnce("org.example.target")); assertNull(runtime.lastSpatialGraph())
        callback!!(VisualPerceptionResult.Failure(PerceptionFailure.SAFETY_REJECTED, "Refused"))
        assertNull(runtime.lastSpatialGraph())
        assertTrue(runtime.captureOnce("org.example.target")); callback!!(first)
        runtime.close(); assertNull(runtime.lastSpatialGraph())
    }
    @Test fun staleRuntimeCompletionCannotReplaceTheCurrentSpatialGraph() {
        val callbacks = mutableListOf<(VisualPerceptionResult) -> Unit>()
        val runtime = VisualPerceptionRuntime().apply { port = object : VisualPerceptionPort {
            override fun captureOnce(targetPackage: String, callback: (VisualPerceptionResult) -> Unit) { callbacks.add(callback) }
            override fun cancel() = Unit
        } }
        runtime.captureOnce("org.example.target"); runtime.cancelLaunch(); runtime.captureOnce("org.example.target")
        val current = SpatialGraphStage().build(SpatialGraphFixtures.longGraph()); callbacks[1](current)
        callbacks[0](SpatialGraphStage().build(SpatialGraphFixtures.observedMenu()))
        assertSame(current.spatialGraph, runtime.lastSpatialGraph())
    }
    @Test fun benchmarkFormatterCapsGroupsAndContextsButLeavesFullGraphAvailable() {
        val isolated = SpatialGraphFixtures.graph((0 until 50).map {
            val x = if (it % 2 == 0) 10 else 980; val y = it / 2 * 500 + 10
            SpatialGraphFixtures.element(it, VisualRect(x, y, x + 10, y + 10))
        }, height = 12500)
        val graph = SpatialGraphBuilder.build(isolated)
        val summary = SpatialGraphFormatter.describe(graph)
        assertEquals(50, graph.contexts.size)
        assertEquals(50, graph.groups.size)
        assertEquals(40, Regex("(?m)^#\\d+ group=").findAll(summary).count())
        assertEquals(20, Regex("(?m)^Group #").findAll(summary).count())
        assertTrue(summary.contains("Contexts omitted=10"))
        assertTrue(graph.compactJson().contains("\"elementId\":49"))
    }
}
