package com.echoflow.intent

import com.echoflow.ai.AiProvider
import com.echoflow.ai.PrivacyProjection
import com.echoflow.flow.Flow
import kotlinx.coroutines.CancellationException

/** The UI uses this same injectable path; a provider proposal never authorizes a run on its own. */
object IntentDispatch {
    suspend fun resolve(utterance: String, flows: List<Flow>, provider: AiProvider): IntentDecision {
        val exact = IntentRouter.exact(utterance, flows)
        if (exact !is IntentDecision.Unknown) return exact
        return try { IntentRouter.validate(provider.matchIntent(PrivacyProjection.intent(utterance, flows)), flows) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { IntentDecision.Unknown("AI unavailable or request rejected; teach this command") }
    }
}
