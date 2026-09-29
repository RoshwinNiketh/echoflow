package com.echoflow.safety

import com.echoflow.accessibility.*
import com.echoflow.flow.TerminalCondition
import com.echoflow.flow.TerminalKind
import com.echoflow.replay.StateVerifier

enum class SafetyDecision { ALLOW, HANDOFF, BLOCK }

/** Local mandatory gate. Missing, incomplete, stale or sensitive evidence never authorizes dispatch. */
object SafetyGate {
    private val critical = Regex("\\b(password|passcode|otp|verification code|one.time code|sign in|log in|login|authenticate|authentication|payment|pay|place order|card number|cvv|checkout)\\b", RegexOption.IGNORE_CASE)
    fun evaluate(snapshot: AccessibilitySnapshot?, sessionId: String, packageName: String,
        nowEpochMs: Long, terminal: TerminalCondition? = null): SafetyDecision {
        if (snapshot == null || snapshot.incomplete || snapshot.nodes.isEmpty() ||
            snapshot.nodes.any { it.packageName != packageName } ||
            snapshot.sessionId != sessionId || snapshot.targetPackage != packageName ||
            snapshot.foregroundPackage != packageName || nowEpochMs - snapshot.capturedAtEpochMs !in 0..1_500)
            return SafetyDecision.BLOCK
        if (terminal?.kind == TerminalKind.USER_HANDOFF && StateVerifier.matches(terminal.pattern, snapshot))
            return SafetyDecision.HANDOFF
        if (snapshot.nodes.any { it.visibleToUser && (it.password || SnapshotPrivacy.isSensitive(it.password, it.inputType) ||
                    listOfNotNull(it.text, it.contentDescription, it.viewIdResourceName?.substringAfterLast('/')).any(critical::containsMatchIn)) })
            return SafetyDecision.HANDOFF
        if (snapshot.nodes.none { it.visibleToUser && listOf(it.text, it.contentDescription, it.viewIdResourceName).any { value -> !value.isNullOrBlank() } })
            return SafetyDecision.BLOCK
        return SafetyDecision.ALLOW
    }
}
