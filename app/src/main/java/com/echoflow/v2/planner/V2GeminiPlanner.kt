package com.echoflow.v2.planner

import android.content.Context
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

/** V2 text-only vendor adapter. No capture/action/runtime/storage port. */
class V2GeminiPlanner(context: Context) : V2Planner {
    private val context = context.applicationContext

    override suspend fun testV2Planner(): PlannerResult {
        val payload = PlannerTestFixture.privacyFilteredJson()
            ?: return PlannerResult.Failed(PlannerFailure.PRIVACY_REJECTED)
        return generateProposal(PlannerTestFixture.INSTRUCTIONS, payload, PlannerTestFixture.validIds)
    }

    override suspend fun planCurrentScreen(request: PlannerScreenRequest): PlannerResult =
        generateProposal(CurrentScreenPlanner.INSTRUCTIONS, request.payload, request.elementIds, request)

    private suspend fun generateProposal(instructions: String, payload: String, validIds: Set<Int>,
        realRequest: PlannerScreenRequest? = null): PlannerResult {
        var stage = "SDK_SETUP"
        val raw = try {
            if (FirebaseApp.getApps(context).isEmpty()) return PlannerResult.Failed(PlannerFailure.FIREBASE_UNAVAILABLE)
            // action required; other fields optional on the wire. Exact per-action shape enforced locally.
            val schema = Schema.obj(mapOf(
                "action" to Schema.enumeration(if (realRequest == null) listOf("CLICK", "SCROLL", "ASK_USER")
                    else listOf("CLICK", "DONE", "SCROLL", "ASK_USER")),
                "elementId" to Schema.integer(),
                "direction" to Schema.enumeration(listOf("UP", "DOWN")),
                "message" to Schema.string()), optionalProperties = listOf("elementId", "direction", "message"))
            val model = Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(MODEL,
                generationConfig = generationConfig {
                    responseMimeType = "application/json"; responseSchema = schema
                    temperature = 0f; maxOutputTokens = 256
                })
            realRequest?.let { V2PlannerDiagnostics.preflight(MODEL, it) }
            withTimeout(15_000) {
                stage = "GENERATE_CONTENT"
                val response = model.generateContent(instructions + payload)
                stage = "RESPONSE_TEXT"
                response.text
            }
        } catch (e: TimeoutCancellationException) {
            realRequest?.let { V2PlannerDiagnostics.failure(e, stage, it) }
            return PlannerResult.Failed(PlannerFailure.TIMEOUT)
        }
        catch (e: CancellationException) { throw e }
        catch (e: InvalidAPIKeyException) {
            realRequest?.let { V2PlannerDiagnostics.failure(e, stage, it) }
            return PlannerResult.Failed(PlannerFailure.ACCESS_OR_APP_CHECK_REJECTED)
        }
        catch (e: ServiceDisabledException) {
            realRequest?.let { V2PlannerDiagnostics.failure(e, stage, it) }
            return PlannerResult.Failed(PlannerFailure.ACCESS_OR_APP_CHECK_REJECTED)
        }
        catch (e: QuotaExceededException) {
            realRequest?.let { V2PlannerDiagnostics.failure(e, stage, it) }
            return PlannerResult.Failed(PlannerFailure.QUOTA_EXCEEDED)
        }
        catch (e: RequestTimeoutException) {
            realRequest?.let { V2PlannerDiagnostics.failure(e, stage, it) }
            return PlannerResult.Failed(PlannerFailure.TIMEOUT)
        }
        catch (e: Exception) {
            realRequest?.let { V2PlannerDiagnostics.failure(e, stage, it) }
            // Preserve the existing user-facing failure classification; never echo raw text.
            val status = e.message.orEmpty().take(512)
            val reason = when {
                Regex("not found|unsupported model|not supported|NOT_FOUND|\\b404\\b", RegexOption.IGNORE_CASE)
                    .containsMatchIn(status) -> PlannerFailure.MODEL_UNAVAILABLE
                Regex("app.?check|permission.denied|unauthenticated|\\b40[13]\\b", RegexOption.IGNORE_CASE)
                    .containsMatchIn(status) -> PlannerFailure.ACCESS_OR_APP_CHECK_REJECTED
                else -> PlannerFailure.BACKEND_UNAVAILABLE
            }
            return PlannerResult.Failed(reason)
        }
        return try { PlannerParser.parse(raw, validIds) }
        catch (e: Exception) {
            realRequest?.let { V2PlannerDiagnostics.failure(e, "LOCAL_PARSE", it) }
            throw e // Preserve the existing coordinator's bounded exception outcome.
        }
    }

    companion object {
        const val MODEL = "gemini-3.5-flash-lite"
    }
}
