package com.echoflow.v2

import com.echoflow.v2.runtime.*
import com.echoflow.v2.model.*
import org.junit.Assert.*
import org.junit.Test

class V2AgentPerceptionRuntimeTest {
    private class Port : VisualPerceptionPort {
        var ordinary = 0; var strict = 0; var cancelled = 0
        var id = 0L
        var callback: ((VisualPerceptionResult) -> Unit)? = null
        override fun captureOnce(targetPackage: String, callback: (VisualPerceptionResult) -> Unit) { ordinary++; this.callback = callback }
        override fun captureForAgent(targetPackage: String, runId: Long, expected: CaptureDiagnostics,
            phase: (Boolean) -> Unit, callback: (VisualPerceptionResult) -> Unit) {
            strict++; id = runId; this.callback = callback; phase(false)
        }
        override fun cancel() { cancelled++ }
        fun result() = VisualPerceptionResult.Failure(PerceptionFailure.SAFETY_REJECTED, "No private evidence",
            run = PerceptionRunDiagnostics(id).terminal(PerceptionFailure.SAFETY_REJECTED))
    }
    @Test fun agentReusesOneRuntimeRunAndStrictPortProfileWithoutOrdinaryCapture() {
        val runtime = VisualPerceptionRuntime(); val port = Port(); runtime.port = port
        var received: VisualPerceptionResult? = null
        assertTrue(runtime.captureForAgent("org.example.target", CaptureDiagnostics("org.example.target", 35), {}, { received = it }))
        assertEquals(1, port.strict); assertEquals(0, port.ordinary); assertEquals(port.id, runtime.currentRunId())
        assertFalse(runtime.captureForAgent("org.example.target", CaptureDiagnostics("org.example.target", 35), {}, {}))
        port.callback!!(port.result()); assertNotNull(received); assertFalse(runtime.isProcessing())
        val first = port.id
        assertTrue(runtime.captureForAgent("org.example.target", CaptureDiagnostics("org.example.target", 35), {}, {}))
        assertTrue(port.id > first)
        runtime.close()
    }
    @Test fun cancelledRunRejectsLatePerceptionCallbackAndDoesNotPublishHistory() {
        val runtime = VisualPerceptionRuntime(); val port = Port(); runtime.port = port
        var callbacks = 0
        runtime.captureForAgent("org.example.target", CaptureDiagnostics("org.example.target", 35), {}, { callbacks++ })
        val stale = port.callback!!; val value = port.result()
        runtime.cancelCapture(); stale(value)
        assertEquals(0, callbacks); assertEquals(1, port.cancelled); assertNull(runtime.lastResult())
        runtime.close()
    }
}
