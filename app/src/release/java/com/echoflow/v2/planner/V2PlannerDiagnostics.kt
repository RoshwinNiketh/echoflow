package com.echoflow.v2.planner

/** Release contains no diagnostic formatter or logging implementation. */
internal object V2PlannerDiagnostics {
    @Suppress("UNUSED_PARAMETER")
    fun preflight(model: String, request: PlannerScreenRequest) = Unit
    @Suppress("UNUSED_PARAMETER")
    fun failure(error: Exception, stage: String, request: PlannerScreenRequest) = Unit
}
