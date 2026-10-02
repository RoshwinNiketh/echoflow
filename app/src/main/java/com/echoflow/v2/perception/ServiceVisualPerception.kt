package com.echoflow.v2.perception

import android.accessibilityservice.AccessibilityService
import androidx.annotation.RequiresApi
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import com.echoflow.v2.model.*
import com.echoflow.v2.runtime.VisualPerceptionPort
import com.echoflow.v2.runtime.BenchmarkPreview
import com.echoflow.v2.runtime.BenchmarkPreviewPolicy
import com.echoflow.v2.runtime.MemoryPreviewSlot
import com.echoflow.v2.spatial.SpatialGraphStage
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Owned exclusively by AccessibilityService. Main thread owns transport/generation; the sole
 * worker owns bitmap conversion, preprocessing, ML Kit and graph building. No UI actions.
 */
class ServiceVisualPerception(private val service: AccessibilityService,
    private val connected: () -> Boolean, v1Active: () -> Boolean) : VisualPerceptionPort, AutoCloseable {
    private val handler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "EchoFlow-V2-OCR") }
    private val gate = ServiceCaptureGate(service, v1Active)
    private var recognizer: TextRecognizer? = null // worker only
    private val spatialStage = SpatialGraphStage() // consumes the completed flat graph only, on the worker
    private var closed = false // main only
    private var active: Operation? = null // main only
    private var lastScreenshotRequestNs = 0L // main only; spacing also covers manual reentry
    private val pendingPreview = MemoryPreviewSlot<BenchmarkPreview>()

    override fun takePreview(): BenchmarkPreview? = pendingPreview.take()

    private class Operation(val target: String, val token: Long, val callback: (VisualPerceptionResult) -> Unit) {
        val invalidated = AtomicBoolean(false)
        val currentGeneration = java.util.concurrent.atomic.AtomicLong(0)
        val measured = AtomicReference(PerceptionTimings())
        val diagnostics = AtomicReference<CaptureDiagnostics?>(null)
        val stages = AtomicReference(PerceptionRunDiagnostics(token))
        val safetyRetry = SafetyMetadataRetry() // main only; one budget across all privacy checks
        var safetyRetryPending = false
        var safetyResume: Runnable? = null
        val preview = MemoryPreviewSlot<BenchmarkPreview>()
        val candidate = MemoryPreviewSlot<CandidateFrame>()
        val launch = LaunchReadinessMachine(target, token) // main only
        val startedNs = now()
        val permission: CapturePermission? get() = launch.permission // main only
        val watching: Boolean get() = launch.watching
        var readinessChecks = 0
        var readinessWaitMs = 0L
        var delivered = false
        var pendingRequest: CaptureRequest? = null
        var sampleCaptureTotalMs = 0L
        var signatureTotalMs = 0L
        var capturedAtEpochMs = 0L
        var workerPending = false // retain local conversion/ML Kit resources until completion
        var nextSampleAtMs = 0L // metadata/event wakes must not preempt the aligned confirmation sample
        lateinit var poll: Runnable
        lateinit var sample: Runnable
        lateinit var launchDeadline: Runnable
        lateinit var timeout: Runnable
    }

    private data class CaptureRequest(val association: CaptureAssociation,
        val permission: CapturePermission, val startedNs: Long)
    private class CandidateFrame(val bitmap: Bitmap, val request: CaptureRequest,
        val capturedAtEpochMs: Long, val captureMs: Long,
        val captureHealth: BitmapPixelHealth?, val captureSamplingMs: Long) : AutoCloseable {
        override fun close() { if (!bitmap.isRecycled) bitmap.recycle() }
    }

    override fun captureOnce(targetPackage: String, callback: (VisualPerceptionResult) -> Unit) {
        captureOnce(targetPackage, PerceptionRunIds.next(), callback)
    }

    override fun captureOnce(targetPackage: String, runId: Long, callback: (VisualPerceptionResult) -> Unit) {
        handler.post {
            fun rejected(reason: PerceptionFailure) = callback(failure(reason).copy(run = PerceptionRunDiagnostics(runId).terminal(reason)))
            if (closed || !connected()) { rejected(PerceptionFailure.SERVICE_NOT_CONNECTED); return@post }
            if (active != null) { rejected(PerceptionFailure.BUSY); return@post }
            if (Build.VERSION.SDK_INT < 30) { rejected(PerceptionFailure.UNSUPPORTED_API); return@post }
            if (targetPackage == service.packageName || targetPackage.length > 255 || !PACKAGE.matches(targetPackage)) {
                rejected(PerceptionFailure.INVALID_TARGET); return@post
            }
            val op = Operation(targetPackage, runId, callback)
            op.diagnostics.set(CaptureDiagnostics(targetPackage, Build.VERSION.SDK_INT))
            active = op
            op.poll = Runnable { reevaluate(op) }
            op.sample = Runnable { if (Build.VERSION.SDK_INT >= 30) captureSample(op) }
            op.launchDeadline = Runnable { launchDeadline(op) }
            op.timeout = Runnable { stop(op, PerceptionFailure.TIMEOUT) }
            handler.post(op.poll)
            handler.postDelayed(op.launchDeadline, LaunchReadinessMachine.MAX_LAUNCH_READY_MS)
            handler.postDelayed(op.timeout, LaunchReadinessMachine.MAX_POSSIBLE_LAUNCH_READY_MS + OPERATION_TIMEOUT_MS)
        }
    }

    /** Events wake package re-resolution; only the OCR phase locks an exact window binding. */
    fun onWindowChanged() {
        val op = active ?: return
        if (op.invalidated.get()) return
        if (op.watching) reevaluate(op)
        else {
            val check = gate.inspect(op.target, op.permission)
            updateDiagnostics(op, check.diagnostics)
            if (check !is CaptureGateResult.Allowed || check.permission != op.permission)
                stop(op, if (check.diagnostics.foregroundOwnership in setOf(ForegroundOwnership.FOREIGN,
                    ForegroundOwnership.ECHOFLOW)) PerceptionFailure.TARGET_FOREGROUND_LOST else PerceptionFailure.TARGET_CHANGED)
        }
    }

    private fun reevaluate(op: Operation) {
        if (active !== op || op.invalidated.get() || !op.watching) return
        val ready = resolveTarget(op, privacy = false)
        if (active !== op || op.invalidated.get()) return
        if (op.safetyRetryPending) return // ownership still re-resolved above; no screenshot/extra privacy check
        if (elapsed(op.startedNs) >= op.launch.effectiveDeadlineMs) { launchDeadline(op); return }
        if (ready) scheduleSample(op, 0)
        schedulePoll(op)
    }

    /** Always resolve by requested package during launch, never by the first observed window ID. */
    private fun resolveTarget(op: Operation, privacy: Boolean, resume: (() -> Unit)? = null): Boolean {
        if (closed || !connected()) { stop(op, PerceptionFailure.SERVICE_NOT_CONNECTED); return false }
        val wait = elapsed(op.startedNs)
        op.readinessChecks++
        op.launch.touch(wait)
        val checked = if (privacy) gate.check(op.target) else gate.inspect(op.target)
        updateDiagnostics(op, checked.diagnostics)
        if (privacy && retryMetadata(op, checked, resume ?: { if (Build.VERSION.SDK_INT >= 30) captureSample(op) })) return false
        if (checked is CaptureGateResult.Allowed) {
            val change = op.launch.bind(op.target, checked.permission, wait)
            if (change == BindingChange.REJECTED) return false
            if (change != BindingChange.UNCHANGED) {
                op.currentGeneration.set(op.launch.generation)
                op.nextSampleAtMs = 0
                op.candidate.clear()
                op.stages.set(PerceptionRunDiagnostics(op.token))
                op.measured.set(PerceptionTimings())
                op.diagnostics.updateAndGet { it?.copy(capturedImageWidth = null, capturedImageHeight = null, geometry = null,
                    ocr = OcrDiagnostics(), captureSafety = if (privacy) it.captureSafety
                        else op.safetyRetry.annotate(CaptureSafetyDiagnostics())) }
            }
            op.readinessWaitMs = op.launch.diagnostics().firstTargetWindowAtMs ?: wait
            updateCurrentState(op)
            return true
        }
        checked as CaptureGateResult.Rejected
        val owner = checked.diagnostics.foregroundOwnership
        if (owner == ForegroundOwnership.FOREIGN ||
            (owner == ForegroundOwnership.ECHOFLOW && op.launch.hasEverBound)) {
            stop(op, PerceptionFailure.TARGET_FOREGROUND_LOST); return false
        }
        if (checked.reason != PerceptionFailure.TARGET_NOT_READY) { stop(op, checked.reason); return false }
        op.launch.waitForTarget(wait)
        op.currentGeneration.set(0)
        op.candidate.clear()
        op.readinessWaitMs = op.launch.diagnostics().firstTargetWindowAtMs ?: wait
        updateCurrentState(op)
        return false
    }

    private fun schedulePoll(op: Operation) {
        handler.removeCallbacks(op.poll)
        if (active === op && !op.invalidated.get() && op.watching && !op.safetyRetryPending) handler.postDelayed(op.poll,
            minOf(LaunchReadinessMachine.WINDOW_POLL_INTERVAL_MS,
                (op.launch.effectiveDeadlineMs - elapsed(op.startedNs)).coerceAtLeast(1)))
    }
    private fun scheduleSample(op: Operation, delay: Long) {
        handler.removeCallbacks(op.sample)
        if (active === op && !op.invalidated.get() && op.watching && !op.safetyRetryPending) handler.postDelayed(op.sample, delay)
    }

    @RequiresApi(30)
    private fun captureSample(op: Operation) {
        if (active !== op || !op.watching || op.invalidated.get() || op.pendingRequest != null || op.workerPending || op.safetyRetryPending) return
        if (elapsed(op.startedNs) >= op.launch.effectiveDeadlineMs) { launchDeadline(op); return }
        val untilSample = op.nextSampleAtMs - elapsed(op.startedNs)
        if (untilSample > 0) { scheduleSample(op, untilSample); return }
        if (lastScreenshotRequestNs != 0L) {
            val remaining = VisualStabilityWatcher.SAMPLE_INTERVAL_MS - elapsed(lastScreenshotRequestNs)
            if (remaining > 0) { scheduleSample(op, remaining); return }
        }
        if (!resolveTarget(op, privacy = true)) { schedulePoll(op); return }
        val association = op.launch.requestCapture(elapsed(op.startedNs)) ?: run { launchDeadline(op); return }
        val request = CaptureRequest(association, op.permission!!, now())
        op.pendingRequest = request
        op.stages.updateAndGet { if (it.screenshot.status == PerceptionStageStatus.NOT_RUN)
            it.copy(screenshot = PerceptionStageDiagnostics(reason = "IN_PROGRESS")) else it }
        lastScreenshotRequestNs = request.startedNs
        try {
            val callback = object : AccessibilityService.TakeScreenshotCallback {
                override fun onFailure(errorCode: Int) {
                    if (op.pendingRequest == request) op.pendingRequest = null
                    if (active !== op || op.invalidated.get()) return
                    val reason = screenshotFailure(errorCode)
                    val current = op.launch.currentRequest(request.association)
                    if (!current || (!op.watching && reason !in setOf(PerceptionFailure.SCREENSHOT_SECURE_WINDOW,
                            PerceptionFailure.SCREENSHOT_NO_ACCESS, PerceptionFailure.SCREENSHOT_INVALID_WINDOW))) {
                        discard(op); if (op.watching) reevaluate(op); return
                    }
                    val duration = elapsed(request.startedNs)
                    op.sampleCaptureTotalMs += duration
                    op.measured.updateAndGet { it.copy(captureMs = duration) }
                    if (reason == PerceptionFailure.SCREENSHOT_SECURE_WINDOW) {
                        op.diagnostics.updateAndGet { it?.copy(rejectionReason = CaptureRejection.SECURE_WINDOW,
                            captureSafety = it.captureSafety.copy(decision = CaptureSafetyDecision.BLOCK,
                                reason = CaptureRejection.SECURE_WINDOW, secureWindowDetected = true)) }
                        stop(op, reason); return
                    }
                    if (reason == PerceptionFailure.SCREENSHOT_INVALID_WINDOW &&
                        op.launch.invalidWindow(request.association, elapsed(op.startedNs))) {
                        op.currentGeneration.set(0); op.candidate.clear(); updateCurrentState(op)
                        reevaluate(op); return
                    }
                    if (op.watching && (!resolveTarget(op, privacy = false) || !op.launch.currentRequest(request.association))) {
                        if (!op.invalidated.get()) { discard(op); reevaluate(op) }; return
                    }
                    stop(op, reason)
                }
                override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                    if (op.pendingRequest == request) op.pendingRequest = null
                    if (active !== op || op.invalidated.get() || closed) { screenshot.hardwareBuffer.close(); return }
                    if (!op.watching || !op.launch.currentRequest(request.association)) {
                        screenshot.hardwareBuffer.close(); discard(op); if (op.watching) reevaluate(op); return
                    }
                    val duration = elapsed(request.startedNs)
                    op.sampleCaptureTotalMs += duration
                    op.measured.updateAndGet { it.copy(captureMs = duration) }
                    // Re-resolve BEFORE reading pixels: replacement is safe only as a new generation.
                    if (!resolveTarget(op, privacy = true) || !op.launch.currentRequest(request.association)) {
                        screenshot.hardwareBuffer.close()
                        if (!op.invalidated.get()) { discard(op); reevaluate(op) }
                        return
                    }
                    op.diagnostics.updateAndGet { it?.copy(ocr = it.ocr.copy(
                        hardwareBufferWidth = screenshot.hardwareBuffer.width, hardwareBufferHeight = screenshot.hardwareBuffer.height)) }
                    op.workerPending = true
                    op.candidate.clear() // drop old software frame before copying the new payload
                    val capturedAt = System.currentTimeMillis()
                    try { worker.execute { convertSample(op, request, screenshot, duration, capturedAt) } }
                    catch (_: RejectedExecutionException) {
                        screenshot.hardwareBuffer.close(); op.workerPending = false; stop(op, PerceptionFailure.CANCELLED)
                    }
                }
            }
            if (Build.VERSION.SDK_INT >= 34)
                service.takeScreenshotOfWindow(request.permission.windowId, service.mainExecutor, callback)
            else service.takeScreenshot(Display.DEFAULT_DISPLAY, service.mainExecutor, callback)
        } catch (_: SecurityException) { op.pendingRequest = null; stop(op, PerceptionFailure.SCREENSHOT_NO_ACCESS) }
        catch (_: RuntimeException) { op.pendingRequest = null; stop(op, PerceptionFailure.SCREENSHOT_INTERNAL_ERROR) }
    }

    private fun discard(op: Operation) { op.launch.discardCallback(); updateCurrentState(op) }
    private fun workerRequestCurrent(op: Operation, request: CaptureRequest): Boolean =
        !op.invalidated.get() && op.currentGeneration.get() == request.association.targetWindowGeneration

    @RequiresApi(30)
    @android.annotation.SuppressLint("UseKtx")
    private fun convertSample(op: Operation, request: CaptureRequest,
        screenshot: AccessibilityService.ScreenshotResult, captureMs: Long, capturedAt: Long) {
        var software: Bitmap? = null
        var wrapped: Bitmap? = null
        var converted = false
        try {
            val buffer = screenshot.hardwareBuffer
            if (workerRequestCurrent(op, request)) {
                wrapped = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                software = wrapped?.copy(Bitmap.Config.ARGB_8888, true)
                converted = software != null && software!!.config == Bitmap.Config.ARGB_8888 &&
                    software!!.width == buffer.width && software!!.height == buffer.height
            }
        } catch (_: RuntimeException) { /* No exception text/pixels in diagnostics. */ }
        catch (_: OutOfMemoryError) { /* Hardware cleanup still runs. */ }
        finally { try { wrapped?.recycle() } finally { screenshot.hardwareBuffer.close() } }
        if (!workerRequestCurrent(op, request)) {
            software?.recycle(); postConverted(op, request); return
        }
        if (!converted) {
            software?.recycle(); postConverted(op, request, error = PerceptionFailure.BITMAP_CONVERSION_FAILED); return
        }
        val original = software!!
        val healthStart = now()
        val health = sampleBitmap(original)
        val healthMs = elapsed(healthStart)
        val geometry = CaptureImageGeometry.classify(original.width, original.height, request.permission)
        if (geometry.coordinateSpace == ScreenshotCoordinateSpace.UNRESOLVED) {
            original.recycle(); postConverted(op, request, error = PerceptionFailure.BITMAP_GEOMETRY_MISMATCH,
                geometry = geometry); return
        }
        val signatureStart = now()
        val signature = try {
            ImagePreprocessor.maskForPrivacy(original, request.permission)
            FrameSignature.fromPixels(original.width, original.height) { x, y -> original.getPixel(x, y) }
        } catch (_: RuntimeException) {
            original.recycle(); postConverted(op, request, error = PerceptionFailure.PREPROCESS_FAILED); return
        } catch (_: OutOfMemoryError) {
            original.recycle(); postConverted(op, request, error = PerceptionFailure.PREPROCESS_FAILED); return
        }
        val frame = CandidateFrame(original, request, capturedAt, captureMs, health, healthMs)
        postConverted(op, request, frame, signature, elapsed(signatureStart), geometry = geometry)
    }

    /** Ownership crosses threads only here. Stale software frames never enter the candidate slot. */
    private fun postConverted(op: Operation, request: CaptureRequest, frame: CandidateFrame? = null,
        signature: FrameSignature? = null, signatureMs: Long = 0, error: PerceptionFailure? = null,
        geometry: CaptureGeometryDiagnostics? = null) {
        handler.post {
            op.workerPending = false
            if (active !== op || op.invalidated.get()) { frame?.close(); release(op); return@post }
            if (!op.launch.currentRequest(request.association) || !op.watching) {
                frame?.close(); discard(op); reevaluate(op); return@post
            }
            // Events may be missed. A final metadata re-resolution rejects old-generation workers.
            if (!resolveTarget(op, privacy = false) || !op.launch.currentRequest(request.association)) {
                frame?.close(); if (!op.invalidated.get()) { discard(op); reevaluate(op) }; return@post
            }
            if (geometry != null) op.diagnostics.updateAndGet { it?.copy(geometry = geometry,
                capturedImageWidth = geometry.capturedWidth, capturedImageHeight = geometry.capturedHeight) }
            if (error != null) { frame?.close(); stop(op, error); return@post }
            if (frame == null || signature == null) { frame?.close(); discard(op); reevaluate(op); return@post }
            op.stages.updateAndGet { it.copy(screenshot = PerceptionStageDiagnostics(PerceptionStageStatus.SUCCESS, "NONE")) }
            val decision = op.launch.observe(request.association, signature, elapsed(op.startedNs))
            if (decision == null) { frame.close(); updateCurrentState(op); scheduleSample(op, 0); return@post }
            op.signatureTotalMs += signatureMs
            op.candidate.replace(frame)
            op.diagnostics.updateAndGet { it?.copy(capturedImageWidth = frame.bitmap.width, capturedImageHeight = frame.bitmap.height) }
            updateCurrentState(op)
            when (decision) {
                StabilityDecision.USE_STABLE, StabilityDecision.USE_LATEST_ON_TIMEOUT -> finishLaunch(op)
                StabilityDecision.WAIT, StabilityDecision.PROVISIONAL -> {
                    val wait = elapsed(op.startedNs)
                    val delay = op.launch.nextSampleDelayMs(wait)
                    op.nextSampleAtMs = wait + delay
                    scheduleSample(op, delay)
                }
                StabilityDecision.CANCELLED -> stop(op, PerceptionFailure.CANCELLED)
            }
            schedulePoll(op)
        }
    }

    private fun updateCurrentState(op: Operation) {
        op.diagnostics.updateAndGet { it?.copy(startup = op.launch.diagnostics(),
            readinessChecks = op.readinessChecks, readinessWaitMs = op.readinessWaitMs,
            stability = op.launch.stability().copy(sampleCaptureTotalMs = op.sampleCaptureTotalMs,
                signatureTotalMs = op.signatureTotalMs)) }
    }

    private fun launchDeadline(op: Operation) {
        if (active !== op || op.invalidated.get() || !op.watching) return
        val remaining = op.launch.effectiveDeadlineMs - elapsed(op.startedNs)
        if (remaining > 0) { handler.postDelayed(op.launchDeadline, remaining); return }
        if (op.safetyRetryPending) {
            op.diagnostics.updateAndGet { it?.copy(rejectionReason = CaptureRejection.PRIVACY_STATE_UNAVAILABLE,
                captureSafety = it.captureSafety.copy(decision = CaptureSafetyDecision.BLOCK,
                    reason = CaptureRejection.PRIVACY_STATE_UNAVAILABLE, safetyMetadataRecovered = false)) }
            stop(op, PerceptionFailure.SAFETY_REJECTED); return
        }
        resolveTarget(op, privacy = false) // never authorize a stale generation at the deadline
        if (op.invalidated.get()) return
        val candidate = op.candidate.read { it?.request?.association }
        val decision = op.launch.deadline(candidate, elapsed(op.startedNs))
        updateCurrentState(op)
        if (decision == StabilityDecision.USE_LATEST_ON_TIMEOUT) finishLaunch(op)
        else if (decision == StabilityDecision.WAIT) handler.postDelayed(op.launchDeadline,
            (op.launch.effectiveDeadlineMs - elapsed(op.startedNs)).coerceAtLeast(1))
        else stop(op, op.launch.failure ?: PerceptionFailure.TARGET_WINDOW_TIMEOUT)
    }

    private fun finishLaunch(op: Operation) {
        if (active !== op || op.invalidated.get() || !op.watching || op.safetyRetryPending) return
        if (!resolveTarget(op, privacy = true, resume = { finishLaunch(op) })) { schedulePoll(op); return }
        val association = op.candidate.read { it?.request?.association }
        if (!op.launch.currentFrame(association)) {
            if (elapsed(op.startedNs) >= op.launch.effectiveDeadlineMs) launchDeadline(op)
            else { scheduleSample(op, 0); schedulePoll(op) }
            return
        }
        if (!op.launch.beginOcr(association!!, elapsed(op.startedNs))) return
        val frame = op.candidate.take() ?: run { stop(op, PerceptionFailure.TARGET_WINDOW_TIMEOUT); return }
        updateCurrentState(op)
        handler.removeCallbacks(op.poll); handler.removeCallbacks(op.sample); handler.removeCallbacks(op.launchDeadline)
        handler.removeCallbacks(op.timeout); handler.postDelayed(op.timeout, OPERATION_TIMEOUT_MS)
        op.capturedAtEpochMs = frame.capturedAtEpochMs
        op.measured.set(PerceptionTimings(captureMs = frame.captureMs))
        op.workerPending = true
        try { worker.execute { recognizeFinal(op, frame) } }
        catch (_: RejectedExecutionException) { frame.close(); op.workerPending = false; stop(op, PerceptionFailure.CANCELLED) }
    }

    private fun recognizeFinal(op: Operation, frame: CandidateFrame) {
        val original = frame.bitmap
        if (!workerRequestCurrent(op, frame.request)) { frame.close(); postComplete(op, failure(PerceptionFailure.CANCELLED)); return }
        val captureMs = frame.captureMs
        op.diagnostics.updateAndGet { it?.copy(capturedImageWidth = original.width, capturedImageHeight = original.height) }
        updateOcr(op) { it.copy(hardwareBufferWidth = original.width, hardwareBufferHeight = original.height,
            capturePixelHealth = frame.captureHealth, captureSamplingMs = frame.captureSamplingMs,
            captureSamplingFailed = frame.captureHealth == null) }
        if (frame.request.permission.mode == CaptureMode.WINDOW_API_34_PLUS) createPreview(op, original)
        val preprocessStart = now()
        val prepared = try { ImagePreprocessor.prepare(original, frame.request.permission) }
            catch (_: RuntimeException) {
                op.measured.set(PerceptionTimings(captureMs, elapsed(preprocessStart)))
                original.recycle(); postComplete(op, failure(PerceptionFailure.PREPROCESS_FAILED)); return
            }
            catch (_: OutOfMemoryError) {
                op.measured.set(PerceptionTimings(captureMs, elapsed(preprocessStart)))
                original.recycle(); postComplete(op, failure(PerceptionFailure.PREPROCESS_FAILED)); return
            }
        op.measured.set(PerceptionTimings(captureMs, elapsed(preprocessStart)))
        updateOcr(op) { it.copy(processedWidth = prepared.bitmap.width, processedHeight = prepared.bitmap.height,
            scaleX = prepared.geometry.scaleX, scaleY = prepared.geometry.scaleY, rotationDegrees = SCREENSHOT_ROTATION_DEGREES) }
        val processedSampleStart = now()
        val processedHealth = sampleBitmap(prepared.bitmap)
        updateOcr(op) { it.copy(processedPixelHealth = processedHealth, processedSamplingMs = elapsed(processedSampleStart),
            processedSamplingFailed = processedHealth == null) }
        if (frame.request.permission.mode == CaptureMode.DISPLAY_API_30_33) createPreview(op, original)
        runDiagnosticOcr(op, original, prepared)
    }

    @android.annotation.SuppressLint("UseKtx") // Keep the platform API without adding KTX.
    private fun sampleBitmap(bitmap: Bitmap): BitmapPixelHealth? = try {
        PixelHealthAnalyzer.measure(bitmap.width, bitmap.height, bitmap.config?.name ?: "UNKNOWN", bitmap.hasAlpha()) {
            x, y -> bitmap.getPixel(x, y)
        }.copy(colorSpace = bitmap.colorSpace?.name, premultiplied = bitmap.isPremultiplied)
    } catch (_: RuntimeException) { null }
    catch (_: OutOfMemoryError) { null }

    private fun createPreview(op: Operation, original: Bitmap) {
        val start = now()
        try {
            if (!op.invalidated.get()) op.preview.replace(BenchmarkPreview.from(original, op.token))
        } catch (_: RuntimeException) { /* Preview failure does not alter OCR input. */ }
        catch (_: OutOfMemoryError) { /* Original remains owned until OCR completes. */ }
        updateOcr(op) { it.copy(previewAvailable = op.preview.read { value -> value != null }, previewMs = elapsed(start)) }
    }

    /** Two serial Tasks at most. The original survives the primary Task solely for diagnosis.
     * Every exit releases original and any DISTINCT processed bitmap after Tasks finish.
     */
    private fun runDiagnosticOcr(op: Operation, original: Bitmap, prepared: PreparedImage) {
        var finished = false // sole worker owns this closure
        fun finish(result: VisualPerceptionResult) {
            if (finished) return
            finished = true
            try { if (prepared.bitmap !== original && !prepared.bitmap.isRecycled) prepared.bitmap.recycle() }
            finally { original.recycle() }
            postComplete(op, result)
        }
        fun phaseFailed(useOriginal: Boolean) {
            updateOcr(op) { it.copy(diagnosticReason = if (useOriginal) OcrDiagnosticReason.ORIGINAL_OCR_FAILED
                else OcrDiagnosticReason.PRIMARY_OCR_FAILED) }
        }
        fun buildGraph(text: com.google.mlkit.vision.text.Text, useOriginal: Boolean, raw: RawOcrCounts) {
            if (op.invalidated.get()) { finish(failure(PerceptionFailure.CANCELLED)); return }
            val graphStart = now()
            val geometry = if (useOriginal) prepared.geometry.copy(processedWidth = original.width,
                processedHeight = original.height) else prepared.geometry
            val lines = text.textBlocks.asSequence().flatMap { it.lines.asSequence() }.map { line ->
                OcrLine(line.text, line.boundingBox?.let { VisualRect(it.left, it.top, it.right, it.bottom) })
            }
            val built = try { VisualGraphBuilder.build(lines, geometry) }
                catch (_: RuntimeException) {
                    op.stages.updateAndGet { it.copy(flatGraph = PerceptionStageDiagnostics(PerceptionStageStatus.FAILED, "BUILD_FAILED")) }
                    finish(failure(PerceptionFailure.FLAT_GRAPH_FAILED)); return
                }
                catch (_: OutOfMemoryError) {
                    op.stages.updateAndGet { it.copy(flatGraph = PerceptionStageDiagnostics(PerceptionStageStatus.FAILED, "RESOURCE_LIMIT")) }
                    finish(failure(PerceptionFailure.FLAT_GRAPH_FAILED)); return
                }
            op.measured.updateAndGet { it.copy(graphMs = elapsed(graphStart)) }
            val reason = when {
                raw.rawLineCount > 0 && built.elements.isEmpty() -> OcrDiagnosticReason.GRAPH_FILTERING_DISCARDED_ALL_LINES
                useOriginal && raw.rawLineCount == 0 -> OcrDiagnosticReason.OCR_ZERO_ON_PROCESSED_AND_ORIGINAL
                useOriginal -> OcrDiagnosticReason.PREPROCESSING_LOST_TEXT
                else -> OcrDiagnosticReason.PRIMARY_OCR_HAS_LINES
            }
            updateOcr(op) { it.copy(graphOcrImage = if (useOriginal) "ORIGINAL" else "PROCESSED",
                rejectionCounts = built.rejectionCounts, diagnosticReason = reason) }
            val timings = op.measured.get().copy(totalMs = elapsed(op.startedNs))
            if (built.elements.isEmpty()) {
                op.stages.updateAndGet { it.copy(flatGraph = PerceptionStageDiagnostics(PerceptionStageStatus.FAILED, "NO_VISUAL_ELEMENTS")) }
                val message = if (reason == OcrDiagnosticReason.GRAPH_FILTERING_DISCARDED_ALL_LINES)
                    "ML Kit returned text lines; graph filtering discarded all lines"
                else "ML Kit returned zero text lines on processed and original images"
                finish(failure(PerceptionFailure.EMPTY_RESULT, timings).copy(message = message))
            } else with(geometry) {
                val graph = VisualUiGraph(
                    capturedAtEpochMs = op.capturedAtEpochMs, targetPackage = op.target,
                    screenWidth = screenWidth, screenHeight = screenHeight,
                    processedWidth = processedWidth, processedHeight = processedHeight,
                    scaleX = scaleX, scaleY = scaleY, elements = built.elements,
                    timings = timings, truncatedElements = built.truncatedElements,
                    capturedImageWidth = originalWidth, capturedImageHeight = originalHeight,
                    captureBounds = geometry.captureBounds)
                op.stages.updateAndGet { it.copy(flatGraph = PerceptionStageDiagnostics(PerceptionStageStatus.SUCCESS,
                    "NONE", count = graph.elements.size), spatialGraph = PerceptionStageDiagnostics(reason = "IN_PROGRESS")) }
                val enriched = spatialStage.build(graph, op.token)
                op.stages.updateAndGet { PerceptionRunDiagnostics.completed(op.token, enriched) }
                op.measured.updateAndGet { it.copy(spatialGraphMs = enriched.graph.timings.spatialGraphMs) }
                finish(enriched)
            }
        }
        fun runPass(useOriginal: Boolean) {
            if (op.invalidated.get()) { finish(failure(PerceptionFailure.CANCELLED)); return }
            if (useOriginal) updateOcr(op) { it.copy(originalFallbackAttempted = true) }
            val ocrStart = now()
            fun recordDuration() {
                val duration = elapsed(ocrStart)
                if (useOriginal) updateOcr(op) { it.copy(originalFallbackOcrMs = duration) }
                else op.measured.updateAndGet { it.copy(ocrMs = duration) }
            }
            try {
                val client = recognizer ?: TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).also { recognizer = it }
                val image = InputImage.fromBitmap(if (useOriginal) original else prepared.bitmap, SCREENSHOT_ROTATION_DEGREES)
                op.stages.updateAndGet { it.copy(ocr = PerceptionStageDiagnostics(reason = "IN_PROGRESS")) }
                client.process(image).addOnCompleteListener(worker) { task ->
                    recordDuration()
                    try {
                        if (op.invalidated.get()) { finish(failure(PerceptionFailure.CANCELLED)); return@addOnCompleteListener }
                        if (!task.isSuccessful) {
                            phaseFailed(useOriginal); finish(failure(PerceptionFailure.OCR_FAILED)); return@addOnCompleteListener
                        }
                        val text = task.result
                        op.stages.updateAndGet { it.copy(ocr = PerceptionStageDiagnostics(PerceptionStageStatus.SUCCESS, "NONE")) }
                        val raw = rawCounts(text)
                        if (useOriginal) {
                            val comparison = if (raw.rawLineCount > 0) OcrDiagnosticReason.PREPROCESSING_LOST_TEXT
                                else OcrDiagnosticReason.OCR_ZERO_ON_PROCESSED_AND_ORIGINAL
                            updateOcr(op) { it.copy(originalRaw = raw, originalComparison = comparison) }
                        } else updateOcr(op) { it.copy(primaryRaw = raw) }
                        val attempted = op.diagnostics.get()?.ocr?.originalFallbackAttempted == true
                        if (!useOriginal && OriginalOcrFallbackPolicy.shouldAttempt(raw.rawLineCount, attempted, op.invalidated.get()))
                            runPass(useOriginal = true)
                        else buildGraph(text, useOriginal, raw)
                    } catch (_: RuntimeException) { phaseFailed(useOriginal); finish(failure(PerceptionFailure.OCR_FAILED)) }
                    catch (_: OutOfMemoryError) { phaseFailed(useOriginal); finish(failure(PerceptionFailure.OCR_FAILED)) }
                }
            } catch (_: RuntimeException) { recordDuration(); phaseFailed(useOriginal); finish(failure(PerceptionFailure.OCR_FAILED)) }
            catch (_: OutOfMemoryError) { recordDuration(); phaseFailed(useOriginal); finish(failure(PerceptionFailure.OCR_FAILED)) }
            catch (_: LinkageError) { recordDuration(); phaseFailed(useOriginal); finish(failure(PerceptionFailure.OCR_FAILED)) }
        }
        runPass(useOriginal = false)
    }

    private fun rawCounts(text: com.google.mlkit.vision.text.Text): RawOcrCounts = RawOcrCounts(
        text.text.length, text.textBlocks.size, text.textBlocks.sumOf { it.lines.size },
        text.textBlocks.sumOf { block -> block.lines.sumOf { it.elements.size } })

    private fun updateOcr(op: Operation, change: (OcrDiagnostics) -> OcrDiagnostics) {
        op.diagnostics.updateAndGet { it?.copy(ocr = change(it.ocr)) }
    }

    private fun postComplete(op: Operation, result: VisualPerceptionResult) {
        handler.post {
            op.workerPending = false
            publishComplete(op, result)
        }
    }

    private fun publishComplete(op: Operation, result: VisualPerceptionResult) {
        if (!op.invalidated.get() && active === op &&
            (result is VisualPerceptionResult.Success || op.preview.read { it != null })) {
            val check = gate.check(op.target, op.permission)
            updateDiagnostics(op, check.diagnostics)
            if (retryMetadata(op, check) { publishComplete(op, result) }) return
            if (closed || !connected() ||
                check !is CaptureGateResult.Allowed || check.permission != op.permission) {
                op.preview.close()
                val reason = when {
                    closed || !connected() -> PerceptionFailure.SERVICE_NOT_CONNECTED
                    check.diagnostics.foregroundOwnership in setOf(ForegroundOwnership.FOREIGN,
                        ForegroundOwnership.ECHOFLOW) -> PerceptionFailure.TARGET_FOREGROUND_LOST
                    check is CaptureGateResult.Rejected && check.reason != PerceptionFailure.TARGET_NOT_READY -> check.reason
                    else -> PerceptionFailure.TARGET_CHANGED
                }
                complete(op, failure(reason, op.measured.get())); return
            }
            // Total includes final safety validation and software conversion overhead.
            complete(op, if (result is VisualPerceptionResult.Success) result.withTimings(
                result.graph.timings.copy(totalMs = elapsed(op.startedNs))) else result)
        } else complete(op, result)
    }

    /** Returns true while waiting or after terminal refusal. The continuation owns no platform
     * handles. Every resume re-runs window selection and a fresh synchronous canonical capture.
     */
    private fun retryMetadata(op: Operation, check: CaptureGateResult, resume: () -> Unit): Boolean {
        val safety = check.diagnostics.captureSafety
        if (safety.decision == CaptureSafetyDecision.NOT_CHECKED) return false
        val decision = op.safetyRetry.evaluate(safety, elapsed(op.startedNs))
        op.diagnostics.updateAndGet { it?.copy(captureSafety = op.safetyRetry.annotate(safety)) }
        if (decision == SafetyMetadataRetryDecision.READY) return false
        if (decision == SafetyMetadataRetryDecision.BLOCK) {
            // Affirmative blockers keep their original reason; late completeness is not permission.
            if (safety.decision == CaptureSafetyDecision.ALLOW_LOCAL_PERCEPTION) op.diagnostics.updateAndGet {
                it?.copy(rejectionReason = CaptureRejection.PRIVACY_STATE_UNAVAILABLE,
                    captureSafety = it.captureSafety.copy(decision = CaptureSafetyDecision.BLOCK,
                        reason = CaptureRejection.PRIVACY_STATE_UNAVAILABLE, safetyMetadataRecovered = false))
            }
            stop(op, PerceptionFailure.SAFETY_REJECTED)
            return true
        }
        op.safetyRetryPending = true
        handler.removeCallbacks(op.poll); handler.removeCallbacks(op.sample)
        val runnable = Runnable {
            op.safetyRetryPending = false
            op.safetyResume = null
            if (active === op && !op.invalidated.get()) {
                if (closed || !connected()) stop(op, PerceptionFailure.SERVICE_NOT_CONNECTED)
                else {
                    // Retry metadata directly, independent of screenshot transport spacing.
                    // Launch permits a fresh same-package binding; final publication remains locked.
                    // Establish the current generation before recapturing its privacy metadata.
                    if (op.watching && !resolveTarget(op, privacy = false)) {
                        if (!op.invalidated.get()) stop(op, PerceptionFailure.TARGET_NOT_READY)
                        return@Runnable
                    }
                    val fresh = gate.check(op.target, if (op.watching) null else op.permission)
                    updateDiagnostics(op, fresh.diagnostics)
                    if (!retryMetadata(op, fresh, resume)) {
                        if (fresh is CaptureGateResult.Allowed) resume()
                        else stop(op, if (fresh.diagnostics.foregroundOwnership in setOf(ForegroundOwnership.FOREIGN,
                            ForegroundOwnership.ECHOFLOW)) PerceptionFailure.TARGET_FOREGROUND_LOST
                            else (fresh as CaptureGateResult.Rejected).reason)
                    }
                }
            }
        }
        op.safetyResume = runnable
        handler.postDelayed(runnable, minOf(SafetyMetadataRetry.RETRY_INTERVAL_MS,
            op.safetyRetry.remainingMs(elapsed(op.startedNs))).coerceAtLeast(1))
        return true
    }

    private fun invalidate(op: Operation, reason: PerceptionFailure) {
        op.invalidated.set(true)
        op.currentGeneration.set(0)
        op.candidate.close()
        op.launch.fail(reason, elapsed(op.startedNs))
        updateCurrentState(op)
        op.preview.close() // terminal: a racing worker's late preview is immediately recycled
        updateOcr(op) { it.copy(previewAvailable = false) }
        if (!op.delivered) {
            op.delivered = true
            op.callback(failure(reason, if (op.startedNs == 0L) null else op.measured.get().copy(totalMs = elapsed(op.startedNs)))
                .copy(diagnostics = op.diagnostics.get(), run = terminalStages(op, reason)))
        }
        handler.removeCallbacks(op.poll); handler.removeCallbacks(op.timeout)
        handler.removeCallbacks(op.sample); handler.removeCallbacks(op.launchDeadline)
        op.safetyResume?.let(handler::removeCallbacks); op.safetyResume = null; op.safetyRetryPending = false
    }
    private fun stop(op: Operation, reason: PerceptionFailure) {
        invalidate(op, reason)
        if (!op.workerPending) release(op)
    }
    private fun complete(op: Operation, result: VisualPerceptionResult) {
        try {
            if (active === op && !op.delivered) {
                op.delivered = true
                op.launch.complete(result is VisualPerceptionResult.Success)
                updateCurrentState(op)
                if (!closed && !op.invalidated.get() && BenchmarkPreviewPolicy.mayRetain(result))
                    pendingPreview.replace(op.preview.take())
                else op.preview.close()
                updateOcr(op) { it.copy(previewAvailable = pendingPreview.read { value -> value != null }) }
                val measuredResult = when (result) {
                    is VisualPerceptionResult.Failure -> result.copy(diagnostics = op.diagnostics.get(), run = terminalStages(op, result.reason), timings =
                        if (op.startedNs != 0L) (result.timings ?: op.measured.get()).copy(totalMs = elapsed(op.startedNs)) else result.timings)
                    is VisualPerceptionResult.Success -> result.copy(diagnostics = op.diagnostics.get(), run = op.stages.get())
                }
                try { op.callback(measuredResult) }
                finally { pendingPreview.clear() } // the runtime must take ownership synchronously
            }
        } finally { release(op) }
    }
    private fun release(op: Operation) {
        op.preview.close()
        op.candidate.close(); op.launch.clear()
        handler.removeCallbacks(op.poll); handler.removeCallbacks(op.timeout)
        handler.removeCallbacks(op.sample); handler.removeCallbacks(op.launchDeadline)
        op.safetyResume?.let(handler::removeCallbacks); op.safetyResume = null; op.safetyRetryPending = false
        if (active === op) active = null
        if (closed) disposeWorker()
    }
    override fun cancel() {
        handler.post { active?.let { invalidate(it, PerceptionFailure.CANCELLED); if (!it.workerPending) release(it) } }
    }
    override fun close() {
        // Called from service lifecycle on main, preserving late hardware/ML Kit cleanup callbacks.
        closed = true
        pendingPreview.close()
        active?.let { invalidate(it, PerceptionFailure.SERVICE_NOT_CONNECTED); if (!it.workerPending) release(it) }
        if (active == null) disposeWorker()
    }
    private fun disposeWorker() {
        if (!worker.isShutdown) {
            worker.execute { recognizer?.close(); recognizer = null }
            worker.shutdown()
        }
    }

    private fun updateDiagnostics(op: Operation, value: CaptureDiagnostics) {
        op.diagnostics.updateAndGet { previous -> value.copy(readinessChecks = op.readinessChecks,
            readinessWaitMs = op.readinessWaitMs, capturedImageWidth = previous?.capturedImageWidth,
            capturedImageHeight = previous?.capturedImageHeight, geometry = previous?.geometry, ocr = previous?.ocr ?: value.ocr,
            captureSafety = if (value.captureSafety.decision == CaptureSafetyDecision.NOT_CHECKED)
                previous?.captureSafety ?: value.captureSafety else value.captureSafety,
            stability = previous?.stability ?: value.stability, startup = previous?.startup ?: value.startup) }
    }

    private fun terminalStages(op: Operation, reason: PerceptionFailure): PerceptionRunDiagnostics {
        var stages = op.stages.get()
        if (reason == PerceptionFailure.OCR_FAILED) stages = stages.copy(ocr =
            PerceptionStageDiagnostics(PerceptionStageStatus.FAILED, "OCR_FAILED"))
        if (reason.name.startsWith("SCREENSHOT_") || reason == PerceptionFailure.BITMAP_CONVERSION_FAILED ||
            reason == PerceptionFailure.BITMAP_GEOMETRY_MISMATCH) stages = stages.copy(screenshot =
            PerceptionStageDiagnostics(PerceptionStageStatus.FAILED, reason.name))
        return stages.terminal(reason)
    }

    private fun failure(reason: PerceptionFailure, timings: PerceptionTimings? = null) =
        VisualPerceptionResult.Failure(reason, when (reason) {
            PerceptionFailure.SERVICE_NOT_CONNECTED -> "Enable EchoFlow accessibility first"
            PerceptionFailure.UNSUPPORTED_API -> "V2 screenshots require Android 11 / API 30 or later"
            PerceptionFailure.BUSY -> "One V2 capture is already active; wait for completion"
            PerceptionFailure.TARGET_NOT_READY -> "No confident foreground target application window; see window diagnostics"
            PerceptionFailure.TARGET_CHANGED -> "Window changed during capture; no graph retained"
            PerceptionFailure.TARGET_FOREGROUND_LOST -> "Requested package lost the foreground; no frame retained"
            PerceptionFailure.TARGET_WINDOW_TIMEOUT -> "Launch deadline reached without a safe frame from the current target-window generation"
            PerceptionFailure.SAFETY_REJECTED -> "Local capture safety refused; see credential, boundary or metadata diagnostics"
            PerceptionFailure.V1_SESSION_ACTIVE -> "Stop the current V1 session before capturing"
            PerceptionFailure.SCREENSHOT_INTERVAL_TOO_SHORT -> "Android screenshot interval too short; retry manually later"
            PerceptionFailure.SCREENSHOT_SECURE_WINDOW -> "Android refused capture of a secure window"
            PerceptionFailure.EMPTY_RESULT -> "OCR completed with no usable text lines"
            PerceptionFailure.BITMAP_GEOMETRY_MISMATCH -> "Screenshot dimensions differ from verified window/display geometry; see diagnostics"
            PerceptionFailure.TIMEOUT -> "V2 capture deadline exceeded; no graph retained"
            else -> "V2 perception failed: ${reason.name}"
        }, timings)

    companion object {
        const val OPERATION_TIMEOUT_MS = 15_000L
        const val SCREENSHOT_ROTATION_DEGREES = 0
        private val PACKAGE = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
        private fun now() = SystemClock.elapsedRealtimeNanos()
        private fun elapsed(start: Long) = ((now() - start) / 1_000_000).coerceAtLeast(0)
        fun screenshotFailure(code: Int): PerceptionFailure = when (code) {
            AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR -> PerceptionFailure.SCREENSHOT_INTERNAL_ERROR
            AccessibilityService.ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS -> PerceptionFailure.SCREENSHOT_NO_ACCESS
            AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT -> PerceptionFailure.SCREENSHOT_INTERVAL_TOO_SHORT
            AccessibilityService.ERROR_TAKE_SCREENSHOT_INVALID_DISPLAY -> PerceptionFailure.SCREENSHOT_INVALID_DISPLAY
            AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW -> PerceptionFailure.SCREENSHOT_SECURE_WINDOW
            AccessibilityService.ERROR_TAKE_SCREENSHOT_INVALID_WINDOW -> PerceptionFailure.SCREENSHOT_INVALID_WINDOW
            else -> PerceptionFailure.SCREENSHOT_UNKNOWN_ERROR
        }
    }
}
