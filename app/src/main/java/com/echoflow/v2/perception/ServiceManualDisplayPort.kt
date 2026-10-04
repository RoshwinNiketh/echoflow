package com.echoflow.v2.perception

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Handler
import android.os.SystemClock
import android.view.Display
import androidx.annotation.RequiresApi
import com.echoflow.v2.model.*

internal class ManualCrop(val bitmap: Bitmap) : AutoCloseable {
    override fun close() { if (!bitmap.isRecycled) bitmap.recycle() }
}

/** Service-owned public SDK adapter. Probe buffers are never wrapped or inspected. */
@RequiresApi(34)
@android.annotation.SuppressLint("UseKtx") // Use platform graphics APIs without adding KTX.
internal class ServiceManualDisplayPort(private val service: AccessibilityService,
    private val handler: Handler, private val state: () -> ManualDisplayState,
    private val valid: () -> Boolean, private val dimensions: (Int, Int) -> Unit) : ManualDisplayPort<ManualCrop> {
    private var firstProbeAt = 0L
    override fun current() = valid()
    override fun read() = state()
    override fun probe(windowId: Int, afterDisplay: Boolean, callback: (Boolean) -> Unit) {
        val issue = Runnable {
            if (!valid()) { callback(false); return@Runnable }
            try {
                state() // Recheck actual protected/foreground/window policy even after a scheduled delay.
                if (!afterDisplay) firstProbeAt = SystemClock.uptimeMillis()
                service.takeScreenshotOfWindow(windowId, service.mainExecutor,
                    object : AccessibilityService.TakeScreenshotCallback {
                        override fun onFailure(errorCode: Int) { callback(false) }
                        override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                            try { screenshot.hardwareBuffer.close() } finally { callback(true) }
                        }
                    })
            } catch (_: RuntimeException) { callback(false) }
        }
        // Schedule the first post-probe once; this is not recovery from an interval error.
        val delay = if (afterDisplay) (VisualStabilityWatcher.SAMPLE_INTERVAL_MS -
            (SystemClock.uptimeMillis() - firstProbeAt)).coerceAtLeast(0) else 0L
        if (delay == 0L) issue.run() else handler.postDelayed(issue, delay)
    }
    override fun display(callback: (ManualDisplayPayload<ManualCrop>?, PerceptionFailure?) -> Unit) {
        if (!valid()) { callback(null, PerceptionFailure.CANCELLED); return }
        try {
            state() // Fresh protected/package/window gate immediately before the display API.
            service.takeScreenshot(Display.DEFAULT_DISPLAY, service.mainExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onFailure(errorCode: Int) {
                        callback(null, ServiceVisualPerception.screenshotFailure(errorCode))
                    }
                    override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                        callback(Payload(screenshot, dimensions), null)
                    }
                })
        } catch (e: ManualCaptureRefusal) { callback(null, e.reason) }
        catch (_: SecurityException) { callback(null, PerceptionFailure.SCREENSHOT_NO_ACCESS) }
        catch (_: RuntimeException) { callback(null, PerceptionFailure.SCREENSHOT_INTERNAL_ERROR) }
    }
    private class Payload(private val screenshot: AccessibilityService.ScreenshotResult,
        private val dimensions: (Int, Int) -> Unit) : ReleasingDisplayPayload<ManualCrop, Payload.FullImage>(screenshot.hardwareBuffer) {
        class FullImage(val bitmap: Bitmap, private val wrapped: Bitmap) : AutoCloseable {
            override fun close() { try { bitmap.recycle() } finally { wrapped.recycle() } }
        }
        override val width get() = screenshot.hardwareBuffer.width
        override val height get() = screenshot.hardwareBuffer.height
        override fun copyFull(): FullImage {
            var wrapped: Bitmap? = null
            try {
                dimensions(width, height)
                wrapped = Bitmap.wrapHardwareBuffer(screenshot.hardwareBuffer, screenshot.colorSpace)
                val full = wrapped?.copy(Bitmap.Config.ARGB_8888, false)
                    ?: throw ManualCaptureRefusal(PerceptionFailure.BITMAP_CONVERSION_FAILED)
                if (full.width != width || full.height != height) {
                    full.recycle()
                    throw ManualCaptureRefusal(PerceptionFailure.BITMAP_GEOMETRY_MISMATCH)
                }
                return FullImage(full, wrapped).also { wrapped = null }
            } finally { wrapped?.recycle() }
        }
        override fun cropFull(full: FullImage, bounds: VisualRect, masks: List<VisualRect>): ManualCrop {
            var crop: Bitmap? = null
            try {
                // Always a distinct bitmap, including a full-screen crop: no createBitmap alias.
                crop = Bitmap.createBitmap(bounds.width, bounds.height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(crop)
                canvas.drawBitmap(full.bitmap, Rect(bounds.left, bounds.top, bounds.right, bounds.bottom),
                    Rect(0, 0, bounds.width, bounds.height), null)
                val fill = Paint().apply { color = Color.WHITE }
                masks.forEach { r ->
                    canvas.drawRect((r.left - bounds.left).toFloat(), (r.top - bounds.top).toFloat(),
                        (r.right - bounds.left).toFloat(), (r.bottom - bounds.top).toFloat(), fill)
                }
                return ManualCrop(crop).also { crop = null }
            } finally {
                crop?.recycle()
            }
        }
    }
}
