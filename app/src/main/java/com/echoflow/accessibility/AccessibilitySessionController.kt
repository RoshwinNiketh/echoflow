package com.echoflow.accessibility

import java.util.UUID

sealed class AccessibilitySessionState {
    data object Idle : AccessibilitySessionState()
    data class Active(val sessionId: String, val targetPackage: String, val startedAtEpochMs: Long) : AccessibilitySessionState()
}

data class SnapshotRepositoryState(
    val latestResult: CaptureResult? = null,
    val latestSuccessfulSnapshot: AccessibilitySnapshot? = null,
) {
    /** Latest observation only. Historical successful data is never implicitly current. */
    val currentSnapshot: AccessibilitySnapshot? get() = latestResult?.snapshot
    val isLatestSuccessfulSnapshotCurrent: Boolean get() = latestSuccessfulSnapshot != null &&
        currentSnapshot === latestSuccessfulSnapshot
}

/** At most the latest partial capture and last complete capture; no history or disk writes. */
class SnapshotRepository {
    private var value = SnapshotRepositoryState()
    @Synchronized fun read(): SnapshotRepositoryState = value
    @Synchronized internal fun clear() { value = SnapshotRepositoryState() }
    @Synchronized internal fun publish(result: CaptureResult) {
        value = SnapshotRepositoryState(result,
            if (result.status == CaptureStatus.SUCCESS) result.snapshot else value.latestSuccessfulSnapshot)
    }
}

/** The same monitor serializes start/stop/publication; traversal never holds this lock. */
class AccessibilitySessionController(val repository: SnapshotRepository = SnapshotRepository()) {
    private var current: AccessibilitySessionState = AccessibilitySessionState.Idle
    private var contextRevision = 0L
    private val sessionListeners = mutableSetOf<() -> Unit>()

    @Synchronized fun state(): AccessibilitySessionState = current

    fun start(targetPackage: String, nowEpochMs: Long = System.currentTimeMillis()): AccessibilitySessionState.Active {
        require(targetPackage.length <= 255 && PACKAGE.matches(targetPackage)) { "Enter one exact package identifier, such as org.example.app" }
        val state = AccessibilitySessionState.Active(UUID.randomUUID().toString(), targetPackage, nowEpochMs)
        val listeners = synchronized(this) {
            repository.clear(); contextRevision++; current = state; sessionListeners.toList()
        }
        listeners.forEach { it() }
        return state
    }

    fun stop() {
        val listeners = synchronized(this) {
            current = AccessibilitySessionState.Idle; contextRevision++; repository.clear(); sessionListeners.toList()
        }
        // Never invoke scheduler code while holding the session monitor.
        listeners.forEach { it() }
    }

    @Synchronized internal fun addSessionListener(listener: () -> Unit) { sessionListeners.add(listener) }
    @Synchronized internal fun removeSessionListener(listener: () -> Unit) { sessionListeners.remove(listener) }
    @Synchronized internal fun revision(session: AccessibilitySessionState.Active): Long? =
        if (current == session) contextRevision else null
    @Synchronized internal fun isCurrent(session: AccessibilitySessionState.Active, revision: Long): Boolean =
        current == session && contextRevision == revision

    @Synchronized fun isCurrent(session: AccessibilitySessionState.Active): Boolean = current == session

    @Synchronized internal fun publish(session: AccessibilitySessionState.Active, result: CaptureResult, revision: Long? = null): Boolean {
        if (current != session || (revision != null && contextRevision != revision)) return false
        repository.publish(result)
        return true
    }

    @Synchronized internal fun packageMismatch(session: AccessibilitySessionState.Active, observed: String?,
        trigger: SnapshotTrigger, timestamp: Long, revision: Long? = null): CaptureResult {
        if (current != session || (revision != null && revision != contextRevision)) return CaptureResult(CaptureStatus.SESSION_INACTIVE)
        val safePackage = observed?.takeIf { it.length <= 255 && OBSERVED_PACKAGE.matches(it) }
        val result = CaptureResult(CaptureStatus.PACKAGE_MISMATCH, packageTransition = PackageTransition(
            session.sessionId, session.targetPackage, safePackage, timestamp, trigger))
        contextRevision++
        repository.publish(result)
        return result
    }

    private companion object {
        val PACKAGE = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
        val OBSERVED_PACKAGE = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)*")
    }
}

/** Process-local only. A new process always starts IDLE. */
object AccessibilityObservation {
    val sessions = AccessibilitySessionController()
}
