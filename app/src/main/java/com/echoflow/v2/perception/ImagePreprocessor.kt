package com.echoflow.v2.perception

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.echoflow.v2.model.ImageGeometry
import com.echoflow.v2.model.CaptureMode

internal data class PreparedImage(val bitmap: Bitmap, val geometry: ImageGeometry)

internal object ImagePreprocessor {
    /** Window payloads need no display-space mask. Display fallback hides foreign visible pixels
     * using current AccessibilityWindowInfo metadata; root-node bounds are never used.
     * The caller retains source for the bounded diagnostic original-size OCR pass.
     * Caller releases source AND any distinct processed bitmap after all Tasks finish.
     */
    @android.annotation.SuppressLint("UseKtx") // Keep platform APIs; no KTX dependency is needed.
    fun prepare(source: Bitmap, permission: CapturePermission): PreparedImage {
        val geometry = CaptureImageGeometry.forImage(source.width, source.height, permission)
            ?: throw IllegalArgumentException("Capture geometry mismatch")
        maskForPrivacy(source, permission)
        if (geometry.processedWidth == source.width && geometry.processedHeight == source.height)
            return PreparedImage(source, geometry)
        val scaled = Bitmap.createScaledBitmap(source, geometry.processedWidth, geometry.processedHeight, true)
        return PreparedImage(scaled, geometry)
    }

    /** The same display redactions apply before stability sampling and final OCR/preview. */
    fun maskForPrivacy(source: Bitmap, permission: CapturePermission) {
        if (permission.mode == CaptureMode.DISPLAY_API_30_33) {
            val target = permission.bounds.clamp(source.width, source.height)
            require(!target.isEmpty)
            val canvas = Canvas(source)
            val paint = Paint().apply { color = Color.WHITE }
            canvas.drawRect(0f, 0f, source.width.toFloat(), target.top.toFloat(), paint)
            canvas.drawRect(0f, target.bottom.toFloat(), source.width.toFloat(), source.height.toFloat(), paint)
            canvas.drawRect(0f, target.top.toFloat(), target.left.toFloat(), target.bottom.toFloat(), paint)
            canvas.drawRect(target.right.toFloat(), target.top.toFloat(), source.width.toFloat(), target.bottom.toFloat(), paint)
            permission.maskedBounds.forEach { bounds ->
                val r = bounds.clamp(source.width, source.height)
                if (!r.isEmpty) canvas.drawRect(r.left.toFloat(), r.top.toFloat(), r.right.toFloat(), r.bottom.toFloat(), paint)
            }
        }
    }
}
