package com.echoflow.v2

import com.echoflow.v2.planner.*
import org.junit.Assert.*
import org.junit.Test

class PlannerDiagnosticsTest {
    private val projection = PlannerProjectionResult.Ready(PlannerUiView(42, 2, listOf(
        PlannerUiGroup(1, listOf(PlannerUiElement(7, "PRIVATE UI LABEL"), PlannerUiElement(8, "OTHER UI LABEL"))))), 0)
    private val request = PlannerScreenRequest.create("Private ordinary user goal", projection)!!
    private fun diagnostic(message: String?, cause: Throwable? = null) =
        PlannerDiagnosticText.failure(IllegalStateException(message, cause), "GENERATE_CONTENT", request)

    @Test fun preflightIncludesOnlyModelIdentityValidationAndCounts() {
        val text = PlannerDiagnosticText.preflight("gemini-3.5-flash-lite", request)
        assertTrue(text.contains("model=gemini-3.5-flash-lite"))
        assertTrue(text.contains("projectionChars=${request.projectionJson.length}"))
        assertTrue(text.contains("runId=42 generation=2 projectionValidated=true"))
        assertTrue(text.contains("elementCount=2 groupCount=1"))
        assertFalse(text.contains("Private ordinary user goal")); assertFalse(text.contains("PRIVATE UI LABEL"))
        assertFalse(text.contains(request.payload)); assertFalse(text.contains(request.projectionJson))
    }
    @Test fun rawGoalsProjectionsTokensImagesCoordinatesAndMultilineMessagesAreRedacted() {
        val secret = "AIzaSecretKey app-check-token PRIVATE UI LABEL user@example.com screenshot base64 x=123 y=456"
        val text = diagnostic("$secret\n${request.payload}", IllegalArgumentException(secret))
        for (part in listOf("AIzaSecretKey", "app-check-token", "PRIVATE UI LABEL", "user@example.com", "base64", "x=123", "y=456",
            "Private ordinary user goal", request.payload, request.projectionJson)) assertFalse(text.contains(part))
        assertFalse(text.contains('\n')); assertTrue(text.contains("message=[redacted]"))
        assertTrue(text.contains("causeMessage=[redacted]"))
    }
    @Test fun immediateCauseClassIsRecordedWithoutStackTraceOrRecursiveCauseContent() {
        val text = diagnostic("private outer", IllegalArgumentException("private immediate", RuntimeException("private deep")))
        assertTrue(text.contains("exceptionClass=java.lang.IllegalStateException"))
        assertTrue(text.contains("causeClass=java.lang.IllegalArgumentException"))
        assertFalse(text.contains("private")); assertFalse(text.contains("at com."))
    }
    @Test fun knownFixedEmptyCandidateSdkMessageSurvivesSanitization() {
        val text = diagnostic("List is empty.")
        assertTrue(text.contains("message=List is empty.")); assertTrue(text.contains("causeClass=none"))
    }
    @Test fun appendingPrivateTextToFixedMessageRedactsTheEntireMessage() {
        val text = diagnostic("List is empty. PRIVATE UI LABEL")
        assertTrue(text.contains("message=[redacted]")); assertFalse(text.contains("PRIVATE UI LABEL"))
        assertFalse(text.contains("List is empty."))
    }
    @Test fun httpCodesAndAllowlistedJsonStatusRemainWithoutServerPayload() {
        val text = diagnostic("""HTTP 400 {"code":400,"status":"INVALID_ARGUMENT","message":"PRIVATE UI LABEL"} key=secret""")
        assertTrue(text.contains("status=INVALID_ARGUMENT")); assertTrue(text.contains("errorCode=400"))
        assertTrue(text.contains("message=[redacted]")); assertFalse(text.contains("secret"))
        assertFalse(text.contains("PRIVATE UI LABEL"))
    }
    @Test fun statusAndCodeCanComeFromImmediateCause() {
        val text = diagnostic("Something unexpected happened.", IllegalArgumentException("status=UNAVAILABLE HTTP status: 503 private"))
        assertTrue(text.contains("status=UNAVAILABLE")); assertTrue(text.contains("errorCode=503"))
        assertFalse(text.contains("private"))
    }
    @Test fun arbitraryNumericCoordinatesAndUnrecognizedStatusAreNeverReportedAsCodes() {
        val text = diagnostic("x=400 y=503 status=PRIVATE_LABEL code=123456")
        assertTrue(text.contains("status=unavailable errorCode=unavailable")); assertFalse(text.contains("PRIVATE_LABEL"))
    }
    @Test fun onlyAllowlistedGenerationReasonSurvives() {
        assertTrue(diagnostic("Content generation stopped. Reason: MAX_TOKENS private").contains("diagnosticReason=MAX_TOKENS"))
        val text = diagnostic("Prompt was blocked: PRIVATE_UI_LABEL")
        assertFalse(text.contains("PRIVATE_UI_LABEL")); assertFalse(text.contains("diagnosticReason="))
    }
    @Test fun absentAndHugeMessagesAreBounded() {
        assertTrue(diagnostic(null).contains("message=[empty]"))
        val text = diagnostic("private".repeat(10000))
        assertTrue(text.length < 800); assertFalse(text.contains("private"))
    }
    @Test fun firebaseSdkTypeIsRecordedWithoutInspectingResponseFields() {
        val constructor = Class.forName("com.google.firebase.ai.type.ServerException")
            .getDeclaredConstructor(String::class.java, Throwable::class.java)
        val error = constructor.newInstance("HTTP 500 private response", null) as Exception
        val text = PlannerDiagnosticText.failure(error, "GENERATE_CONTENT", request)
        assertTrue(text.contains("sdkType=com.google.firebase.ai.type.ServerException"))
        assertTrue(text.contains("errorCode=500")); assertFalse(text.contains("private response"))
    }
}
