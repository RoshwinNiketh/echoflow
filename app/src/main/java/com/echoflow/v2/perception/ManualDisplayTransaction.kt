package com.echoflow.v2.perception

import com.echoflow.v2.model.*

/** Service-local scalar evidence; no platform handles, content, storage or network codec. */
internal data class ManualDisplayState(val permission: CapturePermission, val rotation: Int,
    val layer: Int, val windows: List<ManualDisplayWindow>, val eventEpoch: Long,
    val transitionTime: Long, val rectangular: Boolean = true,
    val clickables: List<CaptureClickableGeometry> = emptyList(),
    val diagnosticRunId: Long = 0, val diagnosticTarget: String? = null, val diagnosticGeneration: Long = 0)
internal data class ManualDisplayWindow(val id: Int, val type: Int, val layer: Int,
    val bounds: VisualRect, val knownSystemUi: Boolean = false)
internal class ManualCaptureRefusal(val reason: PerceptionFailure) : RuntimeException()

internal object ManualDisplayPolicy {
    fun enabledFor(sdk: Int, agent: Boolean) = sdk >= 34 && !agent
    fun masks(state: ManualDisplayState): List<VisualRect> {
        val regions = maskContributors(state).map { it.region }.distinct()
        if (regions.any { mask -> state.clickables.any { MaskedClickablePolicy.hidden(it.bounds, mask, state.permission.bounds) } })
            refuse(PerceptionFailure.CAPTURE_MASKED_CLICKABLE)
        return regions
    }
    fun maskContributors(state: ManualDisplayState): List<CaptureMaskContributor> {
        val p = state.permission
        val d = p.displayBounds
        val b = p.bounds
        if (d.isEmpty || d.left != 0 || d.top != 0) refuse(PerceptionFailure.DISPLAY_CAPTURE_GEOMETRY_UNAVAILABLE)
        if (!state.rectangular || b.isEmpty || b.left < 0 || b.top < 0 || b.right > d.right || b.bottom > d.bottom)
            refuse(PerceptionFailure.TARGET_CROP_OUT_OF_DISPLAY)
        return state.windows.filter { it.id != p.windowId && it.layer >= state.layer }.mapNotNull { w ->
            val r = intersection(w.bounds, b) ?: return@mapNotNull null
            val edge = w.bounds.left == d.left || w.bounds.top == d.top ||
                w.bounds.right == d.right || w.bounds.bottom == d.bottom
            if (w.type != 3 || !w.knownSystemUi || !edge) refuse(PerceptionFailure.CAPTURE_OCCLUDED)
            CaptureMaskContributor(w.id, r)
        }.distinct()
    }
    fun verify(before: ManualDisplayState, after: ManualDisplayState) {
        val a = before.permission; val b = after.permission
        if (a.windowId != b.windowId) refuse(PerceptionFailure.TARGET_CHANGED)
        if (a.displayBounds != b.displayBounds || before.rotation != after.rotation)
            refuse(PerceptionFailure.DISPLAY_CAPTURE_GEOMETRY_CHANGED)
        if (a.bounds != b.bounds) refuse(PerceptionFailure.TARGET_CHANGED)
        masks(after)
        if (before.layer != after.layer || before.windows != after.windows) refuse(PerceptionFailure.CAPTURE_OCCLUDED)
        // Notifications are best-effort corroboration; exact metadata equality is mandatory.
        if (before.eventEpoch != after.eventEpoch || before.transitionTime != after.transitionTime) {
            val source = if (before.eventEpoch != after.eventEpoch) "WINDOW_EVENT_EPOCH_CHANGED" else "WINDOW_TRANSITION_TIME_CHANGED"
            if (com.echoflow.BuildConfig.DEBUG) com.echoflow.v2.runtime.V2LifecycleDiagnostics.emit(com.echoflow.v2.runtime.V2LifecycleEvent(
                "CAPTURE_WINDOW_EVENT", "ManualDisplayPolicy.verify:$source", after.diagnosticRunId,
                after.diagnosticTarget, after.diagnosticTarget, after.diagnosticGeneration, false, false,
                PerceptionFailure.CAPTURE_WINDOW_EVENT.name, PerceptionFailure.CAPTURE_WINDOW_EVENT.name))
            refuse(PerceptionFailure.CAPTURE_WINDOW_EVENT)
        }
    }
    fun intersection(a: VisualRect, b: VisualRect): VisualRect? =
        VisualRect(maxOf(a.left, b.left), maxOf(a.top, b.top), minOf(a.right, b.right), minOf(a.bottom, b.bottom))
            .takeUnless { it.isEmpty }
    private fun refuse(reason: PerceptionFailure): Nothing = throw ManualCaptureRefusal(reason)
}

/** Payload.crop must release full-display software resources in finally; this owner closes hardware. */
internal interface ManualDisplayPayload<P : AutoCloseable> : AutoCloseable {
    val width: Int
    val height: Int
    fun crop(bounds: VisualRect, masks: List<VisualRect>): P
}
/** The tested ownership boundary used by the Android full-display payload. */
internal abstract class ReleasingDisplayPayload<P : AutoCloseable, F : AutoCloseable>(
    private val hardware: AutoCloseable) : ManualDisplayPayload<P> {
    private var closed = false
    protected abstract fun copyFull(): F
    protected abstract fun cropFull(full: F, bounds: VisualRect, masks: List<VisualRect>): P
    final override fun crop(bounds: VisualRect, masks: List<VisualRect>): P {
        var full: F? = null
        var output: P? = null
        try { full = copyFull(); output = cropFull(full, bounds, masks); return output }
        finally {
            try { full?.close() }
            catch (e: RuntimeException) { output?.close(); throw e }
        }
    }
    final override fun close() { if (!closed) { closed = true; hardware.close() } }
}
internal interface ManualDisplayPort<P : AutoCloseable> {
    fun current(): Boolean
    fun read(): ManualDisplayState
    fun probe(windowId: Int, afterDisplay: Boolean, callback: (Boolean) -> Unit)
    fun display(callback: (ManualDisplayPayload<P>?, PerceptionFailure?) -> Unit)
}

/** One bounded transaction: probe -> display/crop -> probe. Never retries or owns platform nodes. */
internal class ManualDisplayTransaction<P : AutoCloseable>(private val port: ManualDisplayPort<P>,
    private val done: (P?, ManualDisplayState?, List<VisualRect>, PerceptionFailure?) -> Unit) {
    private var terminal = false
    private var stage = 0
    private var crop: P? = null
    private var before: ManualDisplayState? = null
    private var masks = emptyList<VisualRect>()
    fun start() = guarded {
        val initial = port.read()
        ManualDisplayPolicy.masks(initial)
        stage = 1
        port.probe(initial.permission.windowId, false) { ok ->
            if (terminal || stage != 1) return@probe
            guarded {
                if (!ok) { port.read(); throw ManualCaptureRefusal(PerceptionFailure.CAPTURE_SECURE_PROBE_FAILED) }
                val ready = port.read()
                ManualDisplayPolicy.verify(initial, ready)
                before = ready; masks = ManualDisplayPolicy.masks(ready); stage = 2
                port.display(::displayed)
            }
        }
    }
    private fun displayed(payload: ManualDisplayPayload<P>?, failure: PerceptionFailure?) {
        try {
            if (terminal || stage != 2) return
            guarded {
                if (failure != null || payload == null)
                    throw ManualCaptureRefusal(failure ?: PerceptionFailure.SCREENSHOT_INTERNAL_ERROR)
                val state = before!!
                ManualDisplayPolicy.verify(state, port.read())
                val d = state.permission.displayBounds
                if (payload.width != d.width || payload.height != d.height)
                    throw ManualCaptureRefusal(PerceptionFailure.BITMAP_GEOMETRY_MISMATCH)
                crop = payload.crop(state.permission.bounds, masks)
                if (!port.current()) throw ManualCaptureRefusal(PerceptionFailure.CANCELLED)
                stage = 3
            }
        } finally {
            try { payload?.close() }
            catch (_: RuntimeException) { cancel(PerceptionFailure.BITMAP_CONVERSION_FAILED) }
        }
        // Hardware/full software buffers have been released before requesting the second probe.
        if (!terminal && stage == 3) guarded {
            port.probe(before!!.permission.windowId, true) { ok ->
                if (terminal || stage != 3) return@probe
                guarded {
                    if (!ok) { port.read(); throw ManualCaptureRefusal(PerceptionFailure.CAPTURE_SECURE_PROBE_FAILED) }
                    ManualDisplayPolicy.verify(before!!, port.read())
                    val value = crop; crop = null; terminal = true
                    done(value, before, masks, null)
                }
            }
        }
    }
    fun cancel(reason: PerceptionFailure = PerceptionFailure.CANCELLED) {
        if (terminal) return
        terminal = true
        try { crop?.close() } finally { crop = null; done(null, before, emptyList(), reason) }
    }
    private inline fun guarded(block: () -> Unit) {
        if (terminal) return
        try {
            if (!port.current()) throw ManualCaptureRefusal(PerceptionFailure.CANCELLED)
            block()
        } catch (e: ManualCaptureRefusal) { cancel(e.reason) }
        catch (_: RuntimeException) { cancel(PerceptionFailure.SCREENSHOT_INTERNAL_ERROR) }
        catch (_: OutOfMemoryError) { cancel(PerceptionFailure.BITMAP_CONVERSION_FAILED) }
    }
}
