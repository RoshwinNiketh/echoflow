package com.echoflow.accessibility

internal fun interface ScheduledCapture { fun cancel() }

/** Must enqueue callbacks, never execute them inline. No Android events/nodes in tasks. */
internal fun interface CaptureScheduler {
    fun schedule(delayMs: Long, task: () -> Unit): ScheduledCapture
}

internal data class PendingCapture(
    val session: AccessibilitySessionState.Active,
    val revision: Long,
    val trigger: SnapshotTrigger,
    val windowClassName: String?,
)

/** One replaceable metadata request and one timer. Window-state events preempt ordinary
 * content work; an explicit diagnostic settle barrier is respected until its deadline.
 */
internal class CaptureCoalescer(
    private val sessions: AccessibilitySessionController,
    private val scheduler: CaptureScheduler,
    private val nowMs: () -> Long,
    private val capture: (PendingCapture) -> Unit,
    private val minimumIntervalMs: Long = 300,
) : AutoCloseable {
    private var activeId: String? = null
    private var lastCaptureMs: Long? = null
    private var pending: PendingCapture? = null
    private var timer: ScheduledCapture? = null
    private var ticket = 0L
    private var settleUntil: Long? = null
    private var closed = false
    private val sessionChanged: () -> Unit = {
        synchronized(this) {
            val currentId = (sessions.state() as? AccessibilitySessionState.Active)?.sessionId
            if (currentId != activeId) reset()
        }
    }

    init { require(minimumIntervalMs > 0); sessions.addSessionListener(sessionChanged) }

    fun onEvent(session: AccessibilitySessionState.Active, trigger: SnapshotTrigger, windowClass: String?, minimumDelayMs: Long = 0) {
        require(minimumDelayMs in 0..500)
        val revision = sessions.revision(session) ?: return
        val request = PendingCapture(session, revision, trigger, windowClass)
        val immediate = synchronized(this) {
            if (closed || !sessions.isCurrent(session, revision)) return
            if (activeId != session.sessionId) reset()
            activeId = session.sessionId
            val now = nowMs()
            val previous = lastCaptureMs
            if (minimumDelayMs > 0) settleUntil = now + minimumDelayMs
            val ordinaryDue = if (trigger == SnapshotTrigger.WINDOW_STATE_CHANGED || previous == null) now else previous + minimumIntervalMs
            val due = maxOf(ordinaryDue, settleUntil ?: now)
            if (now >= due) {
                settleUntil = null
                cancelTimer(); pending = null; lastCaptureMs = now
                request
            } else {
                // A diagnostic request must not downgrade an already pending ordinary capture.
                if (trigger != SnapshotTrigger.TOUCH_INTERACTION_END || pending == null) pending = request
                if (timer == null || minimumDelayMs > 0) {
                    cancelTimer()
                    val scheduledTicket = ++ticket
                    timer = scheduler.schedule(due - now) { fire(scheduledTicket) }
                }
                null
            }
        }
        immediate?.let(::dispatch)
    }

    private fun fire(scheduledTicket: Long) {
        val request = synchronized(this) {
            if (closed || scheduledTicket != ticket) return
            timer = null
            settleUntil = null
            val next = pending ?: return
            pending = null
            lastCaptureMs = nowMs()
            next
        }
        dispatch(request)
    }

    private fun dispatch(request: PendingCapture) {
        if (sessions.isCurrent(request.session, request.revision)) capture(request)
    }

    @Synchronized fun cancelPending() { reset() }
    /** Probe cleanup must not drop a pending ordinary semantic/content capture. */
    @Synchronized fun cancelDiagnosticPending() {
        settleUntil = null
        if (pending?.trigger == SnapshotTrigger.TOUCH_INTERACTION_END) { cancelTimer(); pending = null }
    }
    private fun cancelTimer() { ticket++; timer?.cancel(); timer = null }
    private fun reset() { cancelTimer(); pending = null; lastCaptureMs = null; activeId = null; settleUntil = null }
    override fun close() {
        synchronized(this) { closed = true; reset() }
        sessions.removeSessionListener(sessionChanged)
    }
}
