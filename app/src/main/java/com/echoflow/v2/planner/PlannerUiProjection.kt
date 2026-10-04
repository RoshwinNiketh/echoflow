package com.echoflow.v2.planner

import com.echoflow.ai.PrivacyProjection
import com.echoflow.accessibility.CredentialMetadataClassifier
import com.echoflow.v2.model.*
import com.echoflow.v2.spatial.SpatialGraphBuilder
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val LOCAL_DISPLAY_JSON = Json { prettyPrint = true }

/** Separate minimized projection, not a second spatial graph. No pixel geometry or image codec. */
@Serializable
data class PlannerUiElement(val id: Int, val text: String,
    val near: List<Int> = emptyList(), val associations: List<Int> = emptyList(),
    val left: Int? = null, val right: Int? = null, val above: Int? = null, val below: Int? = null)
@Serializable data class PlannerUiGroup(val id: Int, val elements: List<PlannerUiElement>)
@Serializable
data class PlannerUiView(val runId: Long, val generation: Long, val groups: List<PlannerUiGroup>,
    val omittedElements: Int = 0) {
    fun compactJson(): String = Json.encodeToString(this)
}

enum class PlannerProjectionFailure {
    PROTECTED_APP, SENSITIVE_STATE, PROJECTION_PRIVACY_BLOCKED,
    NO_CURRENT_GRAPH, STALE_RUN, INCOMPLETE_RUN, SAFETY_REJECTED,
    PRIVACY_PROVENANCE_UNAVAILABLE, INCONSISTENT_GRAPH, NO_SAFE_ELEMENTS, RESOURCE_LIMIT,
}
sealed interface PlannerProjectionResult {
    data class Ready(val view: PlannerUiView, val filteredElements: Int) : PlannerProjectionResult
    data class Unavailable(val reason: PlannerProjectionFailure, val captureFailure: PerceptionFailure? = null) : PlannerProjectionResult
    fun describe(): String = "LOCAL ONLY — NOT SENT TO GEMINI\nNOT EXECUTED\n" + when (this) {
        is Unavailable -> "No current valid V2 spatial graph\nreason=$reason" + (captureFailure?.let { "\ncaptureFailure=$it" } ?: "")
        is Ready -> "filteredElements=$filteredElements\n" + LOCAL_DISPLAY_JSON.encodeToString(view)
    }
}

/** Pure local boundary. No Firebase, Android, runtime, capture, execution or storage dependency.
 * currentRunId/processing must be supplied atomically by the perception runtime.
 */
object PlannerUiProjection {
    const val MAX_ELEMENTS = 32
    const val MAX_NEARBY_IDS = 4
    const val MAX_ASSOCIATION_IDS = 4
    const val MAX_DIRECTIONAL_IDS_PER_DIRECTION = 1
    const val MAX_JSON_CHARS = 16_384
    const val MAX_CAPTURE_AGE_MS = 120_000L

    fun create(result: VisualPerceptionResult?, currentRunId: Long, processing: Boolean,
        nowEpochMs: Long = System.currentTimeMillis()): PlannerProjectionResult {
        fun reject(reason: PlannerProjectionFailure) = PlannerProjectionResult.Unavailable(reason)
        if (result is VisualPerceptionResult.Failure) {
            val code = when (result.reason) {
                PerceptionFailure.PROTECTED_APP -> PlannerProjectionFailure.PROTECTED_APP
                PerceptionFailure.SENSITIVE_STATE -> PlannerProjectionFailure.SENSITIVE_STATE
                PerceptionFailure.PROJECTION_PRIVACY_BLOCKED -> PlannerProjectionFailure.PROJECTION_PRIVACY_BLOCKED
                else -> PlannerProjectionFailure.NO_CURRENT_GRAPH
            }
            return PlannerProjectionResult.Unavailable(code, result.reason)
        }
        if (processing || result !is VisualPerceptionResult.Success) return reject(PlannerProjectionFailure.NO_CURRENT_GRAPH)
        if (currentRunId <= 0 || result.run.runId != currentRunId) return reject(PlannerProjectionFailure.STALE_RUN)
        if (result.graph.capturedAtEpochMs <= 0 || nowEpochMs < result.graph.capturedAtEpochMs ||
            nowEpochMs - result.graph.capturedAtEpochMs > MAX_CAPTURE_AGE_MS) return reject(PlannerProjectionFailure.STALE_RUN)
        val stages = result.run
        if (listOf(stages.screenshot, stages.ocr, stages.flatGraph, stages.spatialGraph)
            .any { it.status != PerceptionStageStatus.SUCCESS } || result.graph.truncatedElements != 0)
            return reject(PlannerProjectionFailure.INCOMPLETE_RUN)
        val diagnostics = result.diagnostics ?: return reject(PlannerProjectionFailure.SAFETY_REJECTED)
        if (diagnostics.protectedApp) return reject(PlannerProjectionFailure.PROTECTED_APP)
        when (diagnostics.contentSafetyFailure) {
            PerceptionFailure.SENSITIVE_STATE -> return reject(PlannerProjectionFailure.SENSITIVE_STATE)
            PerceptionFailure.PROJECTION_PRIVACY_BLOCKED -> return reject(PlannerProjectionFailure.PROJECTION_PRIVACY_BLOCKED)
            else -> Unit
        }
        val safety = diagnostics.captureSafety
        val metadataOnly = com.echoflow.v2.privacy.IncompleteMetadataPermission.eligible(safety)
        if (!com.echoflow.v2.privacy.IncompleteMetadataPermission.contentDecisionAllowed(safety) ||
            (safety.reason != null && !metadataOnly) || safety.passwordNodeCount != 0 ||
            safety.otpBoundaryDetected || safety.authenticationBoundaryDetected || safety.paymentBoundaryDetected ||
            safety.secureWindowDetected || diagnostics.rejectionReason != null ||
            diagnostics.foregroundOwnership != ForegroundOwnership.TARGET)
            return reject(PlannerProjectionFailure.SAFETY_REJECTED)
        // V1's model projection excludes editable/sensitive nodes. OCR has no per-field provenance:
        // refuse the entire projection rather than guessing which pixel-derived line is private.
        if (safety.editableNodeCount != 0 || safety.focusedEditableCount != 0 ||
            safety.sensitiveNodeCount != 0 || safety.dataSensitiveNodeCount != 0)
            return reject(PlannerProjectionFailure.PRIVACY_PROVENANCE_UNAVAILABLE)
        val startup = diagnostics.startup
        if (startup.startupState != StartupState.COMPLETED || startup.targetWindowGeneration <= 0 ||
            startup.finalFrameGeneration != startup.targetWindowGeneration || startup.currentWindowId == null ||
            startup.currentWindowId != startup.finalFrameWindowId || startup.currentWindowId != diagnostics.chosenWindowId ||
            result.graph.targetPackage != diagnostics.requestedPackage)
            return reject(PlannerProjectionFailure.STALE_RUN)
        val spatial = result.spatialGraph ?: return reject(PlannerProjectionFailure.INCOMPLETE_RUN)
        val elements = result.graph.elements
        if (elements.isEmpty()) return reject(PlannerProjectionFailure.NO_SAFE_ELEMENTS)
        if (elements.size > SpatialGraphBuilder.MAX_ELEMENTS || spatial.groups.size > SpatialGraphBuilder.MAX_GROUPS ||
            spatial.contexts.size > SpatialGraphBuilder.MAX_ELEMENTS) return reject(PlannerProjectionFailure.RESOURCE_LIMIT)
        if (result.spatialGraphFailure != null || spatial.diagnostics.invalidBoundsCount != 0)
            return reject(PlannerProjectionFailure.INCOMPLETE_RUN)
        if (spatial.schemaVersion != 1 || result.graph.schemaVersion != 1 || spatial.visualGraph != result.graph ||
            stages.flatGraph.count != elements.size || stages.spatialGraph.count != spatial.groups.size ||
            stages.spatialGraph.contextCount != spatial.contexts.size || spatial.diagnostics.spatialElementCount != elements.size)
            return reject(PlannerProjectionFailure.INCONSISTENT_GRAPH)
        val ids = elements.map { it.id }.toSet()
        if (ids.size != elements.size || ids.any { it < 0 } ||
            spatial.groups.map { it.id }.distinct().size != spatial.groups.size || spatial.groups.any {
                it.id < 0 || it.memberIds.isEmpty() || it.memberIds.size > SpatialGraphBuilder.MAX_GROUP_MEMBERS } ||
            spatial.groups.flatMap { it.memberIds }.let { it.size != ids.size || it.toSet() != ids } ||
            spatial.contexts.size != ids.size || spatial.contexts.map { it.elementId }.toSet() != ids)
            return reject(PlannerProjectionFailure.INCONSISTENT_GRAPH)
        val groupById = spatial.groups.associateBy { it.id }
        if (spatial.contexts.any { context ->
                context.elementId !in groupById[context.groupId]?.memberIds.orEmpty() ||
                context.nearbyIds.size > SpatialGraphBuilder.MAX_NEAR_NEIGHBORS ||
                context.associationCandidates.size > SpatialGraphBuilder.MAX_ASSOCIATION_CANDIDATES ||
                (context.nearbyIds + context.associationCandidates.map { it.id } + listOfNotNull(context.nearestLeftId,
                    context.nearestRightId, context.nearestAboveId, context.nearestBelowId))
                    .any { it !in ids || it == context.elementId } ||
                context.associationCandidates.any { !it.score.isFinite() || it.score !in 0f..1f }
            }) return reject(PlannerProjectionFailure.INCONSISTENT_GRAPH)
        val safeTextById = elements.mapNotNull { element ->
            PrivacyProjection.safeText(element.text)?.trim()?.takeIf { it.isNotEmpty() && it.none(Char::isISOControl) }
                ?.takeIf { text ->
                    val evidence = CredentialMetadataClassifier.fieldLabel(text)
                    !evidence.otpEntry && !evidence.authenticationEntry && !evidence.paymentEntry &&
                        !CredentialMetadataClassifier.otpPrompt(text) &&
                        !CredentialMetadataClassifier.authenticationPrompt(text) &&
                        !CredentialMetadataClassifier.paymentPrompt(text)
                }
                ?.let { element.id to it }
        }.toMap()
        if (safeTextById.isEmpty()) return reject(PlannerProjectionFailure.NO_SAFE_ELEMENTS)
        val selectedIds = spatial.groups.sortedBy { it.id }.flatMap { group -> group.memberIds.sorted() }
            .filter { it in safeTextById }.take(MAX_ELEMENTS).toSet()
        val contextById = spatial.contexts.associateBy { it.elementId }
        fun retained(id: Int?) = id?.takeIf { it in selectedIds }
        val groups = spatial.groups.sortedBy { it.id }.mapNotNull { group ->
            val projected = group.memberIds.sorted().filter { it in selectedIds }.map { id ->
                val context = contextById.getValue(id)
                PlannerUiElement(id, safeTextById.getValue(id),
                    near = context.nearbyIds.filter { it in selectedIds }.distinct().take(MAX_NEARBY_IDS),
                    associations = context.associationCandidates.map { it.id }.filter { it in selectedIds }
                        .distinct().take(MAX_ASSOCIATION_IDS),
                    left = retained(context.nearestLeftId), right = retained(context.nearestRightId),
                    above = retained(context.nearestAboveId), below = retained(context.nearestBelowId))
            }
            if (projected.isEmpty()) null else PlannerUiGroup(group.id, projected)
        }
        val view = PlannerUiView(currentRunId, startup.targetWindowGeneration, groups,
            omittedElements = safeTextById.size - selectedIds.size)
        if (view.compactJson().length > MAX_JSON_CHARS) return reject(PlannerProjectionFailure.RESOURCE_LIMIT)
        return PlannerProjectionResult.Ready(view, filteredElements = elements.size - safeTextById.size)
    }
}
