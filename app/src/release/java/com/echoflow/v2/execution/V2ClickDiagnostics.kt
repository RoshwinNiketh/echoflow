package com.echoflow.v2.execution

import com.echoflow.v2.model.CaptureRejection

internal object V2ClickDiagnostics {
    @Suppress("UNUSED_PARAMETER")
    fun event(stage: String, failure: ClickFailure?, ticket: ClickTicket, elapsedMs: Long,
        grounding: ClickGrounding? = null, windowReason: CaptureRejection? = null, visual: VisualClickState? = null) = Unit
}
