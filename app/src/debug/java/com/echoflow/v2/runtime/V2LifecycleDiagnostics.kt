package com.echoflow.v2.runtime

import android.util.Log

internal object V2LifecycleDiagnostics {
    fun emit(event: V2LifecycleEvent) {
        try { Log.d("EchoFlowV2Lifecycle", event.line()) } catch (_: RuntimeException) { }
    }
}
