package com.echoflow.v2.planner

import android.util.Log

/** Debug source set only. Never pass a Throwable to Log (which would print raw cause messages). */
internal object V2PlannerDiagnostics {
    private const val TAG = "EchoFlowV2Planner"
    fun preflight(model: String, request: PlannerScreenRequest) {
        safely { Log.d(TAG, PlannerDiagnosticText.preflight(model, request)) }
    }
    fun failure(error: Exception, stage: String, request: PlannerScreenRequest) {
        safely { Log.w(TAG, PlannerDiagnosticText.failure(error, stage, request)) }
    }
    private inline fun safely(block: () -> Unit) {
        try { block() } catch (_: Exception) { /* Diagnostics must not change planner behavior. */ }
    }
}

/** Allowlist rendering: untrusted exception prose may contain the entire request/response. */
internal object PlannerDiagnosticText {
    private val statuses = setOf("INVALID_ARGUMENT", "UNAUTHENTICATED", "PERMISSION_DENIED", "NOT_FOUND",
        "RESOURCE_EXHAUSTED", "FAILED_PRECONDITION", "DEADLINE_EXCEEDED", "UNAVAILABLE", "INTERNAL", "UNKNOWN")
    private val reasons = setOf("MAX_TOKENS", "SAFETY", "RECITATION", "BLOCKLIST", "PROHIBITED_CONTENT", "SPII", "OTHER")
    private val fixedMessages = setOf("Something unexpected happened.", "List is empty.",
        "Something went wrong while trying to deserialize a response from the server.",
        "The request failed to complete in the allotted time.", "User location is not supported for the API use.")
    private val statusPattern = Regex("(?:\\\"status\\\"\\s*:\\s*\\\"|\\bstatus\\s*[=:]\\s*)([A-Z_]+)")
    private val codePattern = Regex("(?:\\\"code\\\"\\s*:\\s*|\\b(?:HTTP(?: status)?|status(?: code)?|response code|error code|code)\\s*[=:]?\\s*)([45][0-9]{2})\\b", RegexOption.IGNORE_CASE)
    private val reasonPattern = Regex("\\b(?:Reason|blocked)\\s*:\\s*([A-Z_]+)")

    fun preflight(model: String, request: PlannerScreenRequest): String =
        "preflight model=$model projectionChars=${request.projectionJson.length} runId=${request.runId} " +
            "generation=${request.generation} projectionValidated=true elementCount=${request.elementIds.size} groupCount=${request.groupCount}"

    fun failure(error: Exception, stage: String, request: PlannerScreenRequest): String {
        val cause = error.cause
        val sdkType = sequenceOf(error, cause).filterNotNull().map { className(it) }
            .firstOrNull { it.startsWith("com.google.firebase.ai.") } ?: "unavailable"
        return "failure stage=$stage exceptionClass=${className(error)} sdkType=$sdkType " +
            "status=${status(error.message) ?: status(cause?.message) ?: "unavailable"} " +
            "errorCode=${code(error.message) ?: code(cause?.message) ?: "unavailable"} " +
            "message=${message(error.message)} causeClass=${cause?.let(::className) ?: "none"} " +
            "causeMessage=${message(cause?.message)} projectionChars=${request.projectionJson.length} " +
            "elementCount=${request.elementIds.size} groupCount=${request.groupCount}"
    }
    private fun bounded(value: String?) = value.orEmpty().take(4096)
    private fun status(value: String?) = statusPattern.findAll(bounded(value)).map { it.groupValues[1] }.firstOrNull { it in statuses }
    private fun code(value: String?) = codePattern.find(bounded(value))?.groupValues?.get(1)
    private fun message(value: String?): String {
        if (value.isNullOrEmpty()) return "[empty]"
        if (value in fixedMessages) return value
        val reason = reasonPattern.findAll(bounded(value)).map { it.groupValues[1] }.firstOrNull { it in reasons }
        return "[redacted]" + (reason?.let { " diagnosticReason=$it" } ?: "")
    }
    private fun className(error: Throwable): String = error.javaClass.name.take(160)
        .takeIf { it.matches(Regex("[A-Za-z0-9_.$]+")) } ?: "unavailable"
}
