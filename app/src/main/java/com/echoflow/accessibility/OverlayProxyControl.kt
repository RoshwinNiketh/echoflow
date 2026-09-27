package com.echoflow.accessibility

import android.view.WindowManager
import android.graphics.Color
import android.graphics.PixelFormat

/** Immutable adapter configuration, JVM-testable without constructing a platform window. */
internal object ProxyOverlayStyle {
    const val type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
    const val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
    const val softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
    const val background = Color.TRANSPARENT
    const val format = PixelFormat.TRANSLUCENT
}

/** Process-only command/diagnostic bridge. Only the service registers a handler; never an Activity. */
internal object OverlayProxyControl {
    private var handler: ((Boolean) -> Unit)? = null
    private var latest = ProxyDiagnostics(false, false, ProxyStatus.IDLE, emptyMap(), null, null, null, null)
    @Synchronized internal fun attach(value: (Boolean) -> Unit) { handler = value }
    @Synchronized internal fun detach(value: (Boolean) -> Unit) { if (handler === value) handler = null }
    @Synchronized internal fun publish(value: ProxyDiagnostics) { latest = value }
    @Synchronized fun view(): ProxyDiagnostics = latest
    @Synchronized fun available(): Boolean = handler != null
    @Synchronized fun request(arm: Boolean) { handler?.invoke(arm) }
}
