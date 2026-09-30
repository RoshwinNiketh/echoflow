package com.echoflow

import android.content.Context

/** Release builds never install the debug App Check provider; a production provider is future work. */
internal object DebugAppCheck {
    @Suppress("UNUSED_PARAMETER")
    fun install(context: Context) = Unit
}
