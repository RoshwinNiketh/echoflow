package com.echoflow.accessibility

import android.accessibilityservice.AccessibilityService
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Handler
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import com.echoflow.reporting.HandoffSignal
import com.echoflow.reporting.HandoffSignalPort

/** Independent passive service overlay; never receives input or authorizes dispatch. */
internal class HandoffBanner(service: AccessibilityService, private val handler: Handler,
    private val suppressed: () -> Boolean = { false }) : HandoffSignalPort {
    private val manager = service.getSystemService(AccessibilityService.WINDOW_SERVICE) as WindowManager
    private val context = service
    private var view: TextView? = null
    private val dismiss = Runnable { remove() }
    override fun showHandoff() {
        if (!remove() || suppressed()) return
        val density = context.resources.displayMetrics.density
        val banner = TextView(context).apply {
            text = HandoffSignal.MESSAGE
            textSize = 16f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(35, 45, 55))
            val padding = (12 * density).toInt()
            setPadding(padding, padding, padding, padding)
            gravity = Gravity.CENTER
        }
        val params = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (32 * density).toInt()
        }
        try {
            manager.addView(banner, params)
            view = banner
            handler.postDelayed(dismiss, 8_000)
        } catch (_: RuntimeException) { /* Overlay delivery is best effort; no action follows. */ }
    }
    fun remove(): Boolean {
        handler.removeCallbacks(dismiss)
        val current = view ?: return true
        return try {
            manager.removeViewImmediate(current)
            (current.parent == null).also { if (it) view = null }
        } catch (_: RuntimeException) { false }
    }
}
