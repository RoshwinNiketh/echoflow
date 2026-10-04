package com.echoflow.v2.runtime

import com.echoflow.v2.model.*
import com.echoflow.v2.spatial.SpatialGraphFormatter

interface VisualPerceptionPort {
    fun inspectWindowsForDebug(targetPackage: String) = Unit
    /** Strict agent profile reuses the same detector/OCR pipeline; no recovery on timeout/failure. */
    fun captureForAgent(targetPackage: String, runId: Long, expected: CaptureDiagnostics,
        phase: (Boolean) -> Unit, callback: (VisualPerceptionResult) -> Unit) = captureOnce(targetPackage, runId, callback)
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
class VisualPerceptionRuntime(private val isProtected: (String) -> Boolean = { false },
    private val hostPackage: String? = null) : AutoCloseable {
    var privacyInvalidated: (PerceptionFailure) -> Unit = {}
    private var pendingTarget: String? = null
    private var observedTarget: String? = null
    private var pendingBound = false
    private var strictCapture = false
    private var lastCompleted: VisualPerceptionResult.Success? = null

    /** RAM-only review evidence. Never used by the planner or CLICK accessors. */
    @Synchronized fun lastCompletedPerception(): VisualPerceptionResult.Success? = lastCompleted
    private fun trace(event: String, source: String, reason: PerceptionFailure? = null,
        target: String? = null, generation: Long? = null) {
        if (!com.echoflow.BuildConfig.DEBUG) return
        val success = result as? VisualPerceptionResult.Success
        val value = lastCompleted ?: success
        V2LifecycleDiagnostics.emit(V2LifecycleEvent(event, source, runId,
            target ?: pendingTarget ?: value?.graph?.targetPackage, observedTarget,
            generation ?: value?.diagnostics?.startup?.targetWindowGeneration ?: 0,
            lastCompleted != null,
            com.echoflow.v2.planner.PlannerUiProjection.create(result, runId, processing || closed) is
                com.echoflow.v2.planner.PlannerProjectionResult.Ready,
            reason?.name ?: (result as? VisualPerceptionResult.Failure)?.reason?.name,
            if (lastCompleted != null) "SUCCESS" else (result as? VisualPerceptionResult.Failure)?.reason?.name))
    }

    @Synchronized fun protectionChanged() {
        val target = pendingTarget ?: (result as? VisualPerceptionResult.Success)?.graph?.targetPackage ?: lastCompleted?.graph?.targetPackage ?: observedTarget
        if (target != null) invalidatePrivacy(if (isProtected(target)) PerceptionFailure.PROTECTED_APP
            else PerceptionFailure.FRESH_PERCEPTION_REQUIRED, "PROTECTION_CHANGED", clearReview = true)
    }
    /** Scalar ownership supplied by the accessibility service. Host UI is a review control plane. */
    @Synchronized fun foregroundChanged(packageName: String?) {
        if (packageName == null) { trace("FOREGROUND_UNKNOWN", "SERVICE_WINDOW_ROOT"); return }
        observedTarget = packageName
        if (isProtected(packageName)) {
            invalidatePrivacy(PerceptionFailure.PROTECTED_APP, "PROTECTED_FOREGROUND", clearReview = true)
            return
        }
        if (packageName == hostPackage && !processing) {
            trace("HOST_REVIEW", "SERVICE_WINDOW_ROOT"); return
        }
        val target = (result as? VisualPerceptionResult.Success)?.graph?.targetPackage
        if (processing && pendingTarget != packageName && (pendingBound || strictCapture))
            invalidatePrivacy(PerceptionFailure.FRESH_PERCEPTION_REQUIRED, "ACTIVE_FOREIGN_FOREGROUND")
        else if (target != null && target != packageName && packageName != hostPackage)
            invalidatePrivacy(PerceptionFailure.FRESH_PERCEPTION_REQUIRED, "COMPLETED_FOREIGN_FOREGROUND")
        else if ((result as? VisualPerceptionResult.Failure)?.reason == PerceptionFailure.PROTECTED_APP)
            invalidatePrivacy(PerceptionFailure.FRESH_PERCEPTION_REQUIRED, "RETURN_FROM_PROTECTED")
        if (processing && pendingTarget == packageName) pendingBound = true
        trace("FOREGROUND_OBSERVED", "SERVICE_WINDOW_ROOT")
    }
    private fun invalidatePrivacy(reason: PerceptionFailure, source: String, clearReview: Boolean = reason == PerceptionFailure.PROTECTED_APP, targetOverride: String? = null) {
        val target = targetOverride ?: pendingTarget ?: lastCompleted?.graph?.targetPackage ?: (result as? VisualPerceptionResult.Success)?.graph?.targetPackage
        val generation = lastCompleted?.diagnostics?.startup?.targetWindowGeneration
        ++ticket; processing = false; pendingTarget = null; pendingBound = false; strictCapture = false
        result = VisualPerceptionResult.Failure(reason, "Fresh local perception required",
            run = PerceptionRunDiagnostics(runId).terminal(reason))
        if (clearReview) { lastCompleted = null; clearPreview() }
        else previewListeners.toList().forEach { it() }
        trace("INVALIDATE", source, reason, target, generation)
        port?.cancel(); privacyInvalidated(reason)
    }
    @Volatile var port: VisualPerceptionPort? = null
    private var ticket = 0L
    private var runId = 0L
    private var processing = false
    private var closed = false
    private var result: VisualPerceptionResult? = null
    private val fingerprintHistory = com.echoflow.v2.diagnostics.CaptureFingerprintHistory()
    private val preview = MemoryPreviewSlot<BenchmarkPreview>()
    private val previewListeners = mutableSetOf<() -> Unit>()
    @Synchronized fun addPreviewListener(listener: () -> Unit) { previewListeners.add(listener) }
    @Synchronized fun removePreviewListener(listener: () -> Unit) { previewListeners.remove(listener) }
    @Synchronized fun clearPreview() {
        preview.clear()
        trace("PREVIEW_CLEAR", "MEMORY_PREVIEW_SLOT")
        previewListeners.toList().forEach { it() }
    }
    /** A separate small UI copy, released on dialog dismissal; the runtime remains its own owner. */
    fun previewForDisplay(): android.graphics.Bitmap? = try { preview.read { it?.displayCopy() } }
        catch (_: RuntimeException) { null }
        catch (_: OutOfMemoryError) { null }
    @Synchronized fun isProcessing(): Boolean = processing
    /** Existing guarded planner/CLICK candidate. Review cache is deliberately excluded. */
    @Synchronized fun lastResult(): VisualPerceptionResult? = result
    /** DEBUG-only pure rendering of retained metadata; never captures, rewalks or executes. */
    @Synchronized fun debugMaskSummary(): String {
        if (!com.echoflow.BuildConfig.DEBUG) return "Mask summary unavailable in release"
        if (processing) return "Mask summary unavailable: capture in progress"
        val d = when (val value = lastCompleted ?: result) {
            is VisualPerceptionResult.Success -> value.diagnostics
            is VisualPerceptionResult.Failure -> value.diagnostics
            null -> null
        }
        return d?.maskSummary?.describe() ?: "Mask summary unavailable for this capture"
    }
    @Synchronized fun debugFingerprintComparison(calibrateProtocol: Boolean = false): String =
        if (processing) "Fingerprint comparison unavailable: capture in progress"
        else fingerprintHistory.describe(calibrateProtocol)
    @Synchronized fun clearDebugFingerprintHistory(): Boolean {
        if (processing) return false
        fingerprintHistory.clear(); return true
    }
    @Synchronized fun currentRunId(): Long = runId
    @Synchronized fun lastSpatialGraph(): SpatialUiGraph? = (result as? VisualPerceptionResult.Success)?.spatialGraph
    /** Atomic, local-only inspection of the latest completed run; never calls the perception port. */
    @Synchronized fun plannerProjection(): com.echoflow.v2.planner.PlannerProjectionResult {
        val pkg = (result as? VisualPerceptionResult.Success)?.graph?.targetPackage
        if (pkg != null && isProtected(pkg)) invalidatePrivacy(PerceptionFailure.PROTECTED_APP, "PROJECTION_PROTECTION_CHECK")
        return com.echoflow.v2.planner.PlannerUiProjection.create(result, runId, processing || closed)
    }

    @Synchronized fun captureOnce(targetPackage: String): Boolean = capture(targetPackage, null, {}, {})
    @Synchronized fun captureForAgent(targetPackage: String, expected: CaptureDiagnostics,
        phase: (Boolean) -> Unit, completed: (VisualPerceptionResult) -> Unit): Boolean = capture(targetPackage, expected, phase, completed)
    private fun capture(targetPackage: String, expected: CaptureDiagnostics?, phase: (Boolean) -> Unit,
        completed: (VisualPerceptionResult) -> Unit): Boolean {
        if (processing || closed) return false
        runId = PerceptionRunIds.next()
        if (isProtected(targetPackage)) { invalidatePrivacy(PerceptionFailure.PROTECTED_APP, "CAPTURE_REQUEST_PROTECTED", targetOverride = targetPackage); return false }
        pendingTarget = targetPackage; pendingBound = false; strictCapture = expected != null
        lastCompleted = null
        result = null
        processing = true
        clearPreview()
        trace("CAPTURE_START", "CAPTURE_REQUEST")
        val currentPort = port ?: run {
            processing = false
            result = VisualPerceptionResult.Failure(PerceptionFailure.SERVICE_NOT_CONNECTED,
                "Enable EchoFlow accessibility first", run = PerceptionRunDiagnostics(runId).terminal(PerceptionFailure.SERVICE_NOT_CONNECTED))
            trace("CAPTURE_REFUSED", "SERVICE_NOT_CONNECTED", PerceptionFailure.SERVICE_NOT_CONNECTED)
            if (expected == null) fingerprintHistory.record(result!!)
            return false
        }
        val currentTicket = ++ticket
        val currentRunId = runId
        val receive: (VisualPerceptionResult) -> Unit = { value ->
            val receivedPreview = currentPort.takePreview()
            synchronized(this) {
                if (!closed && processing && ticket == currentTicket && value.run.runId == currentRunId) {
                    if (isProtected(targetPackage)) {
                        receivedPreview?.close(); invalidatePrivacy(PerceptionFailure.PROTECTED_APP, "CAPTURE_CALLBACK_PROTECTED")
                        completed(result!!); return@synchronized
                    }
                    result = value; processing = false; pendingTarget = null; pendingBound = false; strictCapture = false
                    lastCompleted = value as? VisualPerceptionResult.Success
                    observedTarget = targetPackage
                    trace("CAPTURE_COMPLETE", "PORT_CALLBACK", (value as? VisualPerceptionResult.Failure)?.reason)
                    if (expected == null) fingerprintHistory.record(value)
                    com.echoflow.v2.perception.V2CaptureDiagnostics.completed(value)
                    if (BenchmarkPreviewPolicy.mayRetain(value) && BenchmarkPreviewPolicy.belongsToRun(currentRunId, receivedPreview?.runId)) preview.replace(receivedPreview)
                    else { receivedPreview?.close(); preview.clear() }
                    previewListeners.toList().forEach { it() }
                    completed(value)
                } else {
                    receivedPreview?.close(); trace("CALLBACK_DISCARDED", "TICKET_OR_RUN_MISMATCH")
                }
            }
        }
        if (expected == null) currentPort.captureOnce(targetPackage, currentRunId, receive)
        else currentPort.captureForAgent(targetPackage, currentRunId, expected, phase, receive)
        return true
    }

    @Synchronized fun cancelCapture() {
        ++ticket
        if (processing) { pendingTarget = null; pendingBound = false; processing = false; result = null; lastCompleted = null; clearPreview(); trace("RESULT_CLEAR", "CANCEL_CAPTURE"); port?.cancel() }
    }

    @Synchronized fun cancelLaunch() {
        lastCompleted = null
        clearPreview()
        ++ticket; processing = false
        result = VisualPerceptionResult.Failure(PerceptionFailure.LAUNCH_FAILED, "Could not launch the selected app",
            run = PerceptionRunDiagnostics(runId).terminal(PerceptionFailure.LAUNCH_FAILED))
        trace("RESULT_REPLACED", "CANCEL_LAUNCH", PerceptionFailure.LAUNCH_FAILED)
        port?.cancel()
    }

    @Synchronized override fun close() {
        closed = true; ++ticket; processing = false; result = null; lastCompleted = null; clearPreview(); preview.close()
        trace("RESULT_CLEAR", "RUNTIME_CLOSE")
        fingerprintHistory.clear()
        previewListeners.clear()
        port?.cancel(); port = null
    }

    @Synchronized fun describe(): String = describeValue(result)
    @Synchronized fun describeForReview(): String {
        trace("UI_REVIEW_RENDER", "MAIN_ACTIVITY_SHOW_LAST_GRAPH")
        return describeValue(lastCompleted ?: result) + if (lastCompleted != null)
            "\n\nLOCAL REVIEW: execution requires independent current target verification" +
                "\nactionState=${(result as? VisualPerceptionResult.Failure)?.reason ?: "CANDIDATE_ONLY"}" else ""
    }
    private fun describeValue(value: VisualPerceptionResult?): String = when (value) {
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
