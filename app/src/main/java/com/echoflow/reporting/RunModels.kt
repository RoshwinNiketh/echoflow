package com.echoflow.reporting

import com.echoflow.flow.SelectorRung
import com.echoflow.intent.IntentDecision
import kotlinx.serialization.Serializable

@Serializable
enum class TerminalState { COMPLETED, COMPLETED_TO_BOUNDARY, ASKED_USER, STUCK, FAILED, CANCELLED }

@Serializable
enum class StopReason {
    CREDENTIAL_BOUNDARY, USER_CLARIFICATION, UNKNOWN_INTENT, UI_DIVERGENCE,
    TIMEOUT, USER_CANCELLED, UNRESOLVED_SELECTOR, SAFETY_BLOCK,
}

@Serializable
enum class StepState { COMPLETED, NOT_DISPATCHED, ASKED_USER, STUCK, FAILED, CANCELLED }

@Serializable
data class RunStepLog(
    val stepId: String,
    val startedAtEpochMs: Long,
    val endedAtEpochMs: Long?,
    val state: StepState?,
    val reason: StopReason? = null,
    val selectorRung: SelectorRung? = null,
    val aiFallbackUsed: Boolean = false,
    val redactedMessage: String? = null,
)

@Serializable
data class RunContinuation(
    val nextStepId: String,
    val clarification: IntentDecision.Clarify,
)

/** ASKED_USER ends a segment, not the resumable logical run. */
@Serializable
data class RunLog(
    val schemaVersion: Int = 2,
    val id: String,
    val flowId: String?,
    val startedAtEpochMs: Long,
    val endedAtEpochMs: Long?,
    val terminalState: TerminalState?,
    val steps: List<RunStepLog>,
    val reason: StopReason? = null,
    val stoppedAtStepId: String? = null,
    val continuation: RunContinuation? = null,
) {
    init { require(schemaVersion == 2) { "Unsupported RunLog schema version: $schemaVersion" } }
}
