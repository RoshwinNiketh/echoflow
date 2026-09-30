package com.echoflow.ai

import com.echoflow.accessibility.AccessibilitySnapshot
import com.echoflow.accessibility.SnapshotPrivacy
import com.echoflow.accessibility.UiNodeDescriptor
import com.echoflow.safety.SafetyDecision
import com.echoflow.safety.SafetyGate
import com.echoflow.util.EchoFlowJson
import kotlinx.serialization.Serializable

/** Model-facing candidate. Ephemeral integer ID; no bounds, paths, node IDs, input text or handles. */
@Serializable data class GroundingCandidate(val id: Int, val label: String?, val resource: String?,
    val role: String, val className: String?, val selected: Boolean?)
@Serializable data class LearnedGoalView(val kind: String, val exemplarLabel: String, val learnedCommand: String)
@Serializable data class ResolveSemanticGoalRequest(val learnedGoal: LearnedGoalView, val sourcePackage: String,
    val targetPackage: String, val requestedCommand: String?, val candidates: List<GroundingCandidate>)

/** Proposal only. A Match names a supplied candidate; execution still needs fresh reacquisition and SafetyGate. */
sealed class SemanticGoalResolution {
    abstract val outcome: AiOutcome
    /** Bounded, sanitized cause description; never raw model text. */
    abstract val detail: String
    data class Match(val candidateId: Int, val semanticRole: String) : SemanticGoalResolution() {
        override val outcome get() = AiOutcome.SUCCESS
        override val detail get() = ""
    }
    data class NoMatch(val reason: String, override val outcome: AiOutcome = AiOutcome.AI_NO_MATCH,
        override val detail: String = "") : SemanticGoalResolution()
    data class Unavailable(val reason: String, override val outcome: AiOutcome = AiOutcome.REQUEST_EXCEPTION,
        override val detail: String = "") : SemanticGoalResolution()
}

@Serializable enum class GroundingDecision { MATCH, NO_MATCH }
/** Exact structured model output. Unknown keys, prose or missing fields fail parsing. */
@Serializable data class GeminiGroundingProposal(val decision: GroundingDecision, val candidateId: Int, val semanticRole: String)

/** Local-only pairing of the payload with the descriptors it names. The node map is never serialized or sent. */
class GroundingCandidateSet(val candidates: List<GroundingCandidate>, val nodes: Map<Int, UiNodeDescriptor>)

object SemanticGrounding {
    const val MAX_CANDIDATES = 40
    private val ROLE = Regex("[A-Z][A-Z0-9_]{1,63}")

    /** Current, visible, enabled, clickable, non-sensitive target controls only. Requires a SafetyGate ALLOW snapshot. */
    fun candidates(snapshot: AccessibilitySnapshot, nowEpochMs: Long): GroundingCandidateSet {
        if (SafetyGate.evaluate(snapshot, snapshot.sessionId, snapshot.targetPackage, nowEpochMs) != SafetyDecision.ALLOW)
            return GroundingCandidateSet(emptyList(), emptyMap())
        val eligible = snapshot.nodes.filter { n -> n.packageName == snapshot.targetPackage && n.visibleToUser && n.enabled &&
            n.clickable && !n.editable && !n.password && !SnapshotPrivacy.isSensitive(n.password, n.inputType) &&
            n.accessibilityDataSensitive != true && 16 in n.supportedActions.orEmpty() }
        val views = mutableListOf<GroundingCandidate>(); val nodes = mutableMapOf<Int, UiNodeDescriptor>()
        for (n in eligible) {
            if (views.size >= MAX_CANDIDATES) break
            val label = label(n, snapshot.nodes)
            val resource = PrivacyProjection.safeText(n.viewIdResourceName?.substringAfterLast('/'))
            if (label == null && resource == null) continue
            val id = views.size
            views.add(GroundingCandidate(id, label, resource, if (n.selected != null) "selectable_control" else "control",
                n.className?.substringAfterLast('.')?.take(40), n.selected))
            nodes[id] = n
        }
        return GroundingCandidateSet(views, nodes)
    }
    private fun label(n: UiNodeDescriptor, all: List<UiNodeDescriptor>): String? {
        fun safe(v: String?) = PrivacyProjection.safeText(v)?.trim()?.takeIf { it.isNotEmpty() }?.take(80)
        return safe(n.text) ?: safe(n.contentDescription) ?: all.filter { it.parentNodeId == n.nodeId && it.visibleToUser &&
            !it.editable && !it.password && !SnapshotPrivacy.isSensitive(it.password, it.inputType) }
            .mapNotNull { safe(it.text ?: it.contentDescription) }.distinct().singleOrNull()
    }

    /** Any malformed, out-of-set or inconsistent output becomes NoMatch. Never falls back to anything positional. */
    fun parse(raw: String?, request: ResolveSemanticGoalRequest): SemanticGoalResolution {
        fun failed(detail: String) = SemanticGoalResolution.NoMatch("Invalid AI grounding response",
            AiOutcome.STRUCTURED_RESPONSE_PARSE_FAILED, detail)
        if (raw.isNullOrBlank()) return failed("response empty")
        if (raw.length > 4_000) return failed("response exceeded bounds")
        // Classify structure with fixed descriptions only; model text never enters diagnostics.
        val obj = try { kotlinx.serialization.json.Json.parseToJsonElement(raw.trim()) as? kotlinx.serialization.json.JsonObject }
            catch (_: Exception) { null } ?: return failed("JSON decoding failed")
        val fields = setOf("decision", "candidateId", "semanticRole")
        if (!obj.keys.containsAll(fields)) return failed("missing required field")
        if (obj.keys.any { it !in fields }) return failed("unexpected field")
        val decision = (obj["decision"] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
        if (decision !in GroundingDecision.entries.map { it.name }) return SemanticGoalResolution.NoMatch("Invalid AI grounding decision",
            AiOutcome.INVALID_DECISION, "decision not MATCH or NO_MATCH")
        val id = obj["candidateId"] as? kotlinx.serialization.json.JsonPrimitive
        if (id == null || id.isString || id.content.toIntOrNull() == null) return failed("candidateId not an integer")
        val role = obj["semanticRole"] as? kotlinx.serialization.json.JsonPrimitive
        if (role == null || !role.isString) return failed("semanticRole not a string")
        val proposal = try { EchoFlowJson.format.decodeFromString<GeminiGroundingProposal>(raw.trim()) }
            catch (_: Exception) { return failed("JSON decoding failed") }
        return validate(proposal, request)
    }
    fun validate(p: GeminiGroundingProposal, request: ResolveSemanticGoalRequest): SemanticGoalResolution = when (p.decision) {
        GroundingDecision.NO_MATCH -> if (p.candidateId == -1) SemanticGoalResolution.NoMatch("No current control matches the learned goal")
            else SemanticGoalResolution.NoMatch("Inconsistent AI grounding response", AiOutcome.INVALID_DECISION, "NO_MATCH named a candidate")
        GroundingDecision.MATCH -> if (request.candidates.none { it.id == p.candidateId })
            SemanticGoalResolution.NoMatch("AI named no supplied candidate", AiOutcome.INVALID_CANDIDATE_ID, "candidateId out of range")
            else if (!ROLE.matches(p.semanticRole)) SemanticGoalResolution.NoMatch("Invalid AI semantic role",
                AiOutcome.STRUCTURED_RESPONSE_PARSE_FAILED, "semanticRole not UPPER_SNAKE_CASE")
            else SemanticGoalResolution.Match(p.candidateId, p.semanticRole)
    }
}
