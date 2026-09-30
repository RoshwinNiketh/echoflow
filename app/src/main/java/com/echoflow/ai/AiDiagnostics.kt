package com.echoflow.ai

/** Distinguishes AI failure causes. Never carries keys, prompts, trees, candidate content or raw model text. */
enum class AiOutcome {
    SUCCESS, FIREBASE_NOT_INITIALIZED, AI_PROVIDER_NOT_CONFIGURED, PRIVACY_REJECTED, REQUEST_EXCEPTION, BACKEND_ERROR,
    MODEL_NOT_FOUND, TIMEOUT, STRUCTURED_RESPONSE_PARSE_FAILED, INVALID_DECISION, INVALID_CANDIDATE_ID, AI_NO_MATCH
}

/** Memory-only record of the latest AI call; displayed in diagnostics, never persisted or sent. */
data class AiCallDiagnostic(val operation: String = "NONE", val provider: String = "UNKNOWN", val firebase: String = "UNKNOWN",
    val model: String = "", val request: String = "NOT_STARTED", val outcome: AiOutcome? = null, val detail: String = "",
    val candidateCount: Int? = null) {
    fun describe() = "AI call: $operation\nAI provider: $provider\nFirebase app: $firebase\nAI model: $model\n" +
        "Request: $request\nResult: ${outcome ?: "PENDING"}${if (detail.isEmpty()) "" else " ($detail)"}" +
        (candidateCount?.let { "\ncandidateCount: $it" } ?: "")
}

object AiDiagnostics {
    @Volatile var last = AiCallDiagnostic(); internal set
    private val key = Regex("AIza[0-9A-Za-z_\\-]{10,}")
    private val query = Regex("([?&](key|token|access_token)=)[^&\\s]+", RegexOption.IGNORE_CASE)
    /** Bounded status text only: credentials and query secrets removed, whitespace collapsed. */
    fun safe(text: String?, max: Int = 160): String = text.orEmpty().replace(key, "<redacted>").replace(query, "$1<redacted>")
        .replace(Regex("\\s+"), " ").trim().take(max)
}
