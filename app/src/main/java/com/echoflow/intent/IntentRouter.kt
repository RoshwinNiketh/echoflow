package com.echoflow.intent

import com.echoflow.flow.*
import com.echoflow.replay.ReplayCoordinator

object IntentRouter {
    private fun normalized(text: String) = text.trim().lowercase(java.util.Locale.ROOT).replace(Regex("\\s+"), " ")
    fun exact(utterance: String, flows: List<Flow>): IntentDecision {
        val matches = flows.filter { normalized(it.canonicalUtterance) == normalized(utterance) ||
            it.intentExamples.any { example -> normalized(example) == normalized(utterance) } }
        if (matches.isEmpty()) return IntentDecision.Unknown("No learned command matches. Teach this command; AI unavailable without configuration.")
        if (matches.size > 1) return IntentDecision.Clarify("Which learned flow?", missingSlotIds = emptyList(),
            resolvedSlotValues = emptyMap(), candidateFlowIds = matches.map { it.id })
        val f = matches.single()
        return validate(IntentDecision.Match(f.id, f.slots.mapNotNull { s -> s.demonstratedValue?.let { s.id to it } }.toMap()), flows)
    }
    fun validate(proposal: IntentDecision, flows: List<Flow>): IntentDecision {
        fun reject() = IntentDecision.Unknown("Invalid intent proposal; no action authorized")
        return when (proposal) {
            is IntentDecision.Unknown -> proposal
            is IntentDecision.Match -> {
                val f = flows.find { it.id == proposal.flowId } ?: return reject()
                if (proposal.slotValues.any { (id, v) -> f.slots.find { it.id == id }?.let { ReplayCoordinator.validSlot(it, v) } != true }) return reject()
                val missing = f.slots.filter { it.required && it.id !in proposal.slotValues }.map { it.id }
                if (missing.isEmpty()) proposal else IntentDecision.Clarify("Please supply: ${missing.joinToString()}", f.id, missing, proposal.slotValues, emptyList())
            }
            is IntentDecision.Clarify -> {
                val f = flows.find { it.id == proposal.flowId }
                if (proposal.candidateFlowIds.any { id -> flows.none { it.id == id } } ||
                    (proposal.flowId != null && f == null) ||
                    (f == null && (proposal.missingSlotIds.isNotEmpty() || proposal.resolvedSlotValues.isNotEmpty())) ||
                    (f != null && (proposal.missingSlotIds.any { id -> f.slots.none { it.id == id && !it.sensitive } } ||
                        proposal.resolvedSlotValues.any { (id,v) -> f.slots.find { it.id == id }?.let { ReplayCoordinator.validSlot(it,v) } != true }))) reject() else proposal
            }
        }
    }
}
