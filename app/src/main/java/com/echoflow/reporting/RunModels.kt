package com.echoflow.reporting

import com.echoflow.flow.SelectorRung
import kotlinx.serialization.Serializable

@Serializable
enum class TerminalState { SUCCEEDED, FAILED, CANCELLED, TIMED_OUT, BLOCKED }

@Serializable
data class RunStepLog(
    val stepId: String,
    val startedAtEpochMs: Long,
    val endedAtEpochMs: Long?,
    val terminalState: TerminalState?,
    val selectorRung: SelectorRung? = null,
    val aiFallbackUsed: Boolean = false,
    val redactedMessage: String? = null,
)

@Serializable
data class RunLog(
    val schemaVersion: Int = 1,
    val id: String,
    val flowId: String,
    val startedAtEpochMs: Long,
    val endedAtEpochMs: Long?,
    val terminalState: TerminalState?,
    val steps: List<RunStepLog>,
)
