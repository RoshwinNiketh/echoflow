package com.echoflow.accessibility

import com.echoflow.recording.GestureKind
import com.echoflow.recording.PhysicalGesture
import com.echoflow.recording.TeachingState

internal enum class TeachingGuardMode { NONE, PROCESSING, INJECTION_GAP }
/** No window creation or transport callback exists on this path. Both owners must confirm removal. */
internal object TeachingDirectWindow {
    fun enter(removeTeaching: () -> Boolean, removeOther: () -> Boolean, poll: () -> Unit): Boolean {
        val teachingRemoved = removeTeaching()
        val othersRemoved = removeOther()
        if (!teachingRemoved || !othersRemoved) return false
        poll()
        return true
    }
}
internal fun teachingGuardMode(active: Boolean, state: TeachingState, inFlight: Boolean): TeachingGuardMode =
    if (!active || state !in setOf(TeachingState.FORWARDING_GESTURE, TeachingState.WAITING_AFTER)) TeachingGuardMode.NONE
    else if (inFlight) TeachingGuardMode.INJECTION_GAP else TeachingGuardMode.PROCESSING

internal object TeachingRelayTiming {
    const val SETTLE_MS = 80L
    const val TAP_MS = 60L
    fun strokeDuration(gesture: PhysicalGesture): Long {
        require(gesture.points.size in 2..64)
        val duration = gesture.points.last().elapsedMs
        require(duration in 20..2_000)
        if (gesture.kind == GestureKind.LONG_PRESS) require(duration >= 500)
        return if (gesture.kind == GestureKind.TAP) TAP_MS else duration
    }
}

/** One service-owned settle timer. Cancellation invalidates even an already dequeued task. */
internal class TeachingRelayDelay(private val scheduler: CaptureScheduler) {
    private var generation = 0L
    private var pending: ScheduledCapture? = null
    fun schedule(delayMs: Long = TeachingRelayTiming.SETTLE_MS, task: () -> Unit) {
        cancel()
        val ticket = generation
        pending = scheduler.schedule(delayMs) {
            if (ticket == generation) { pending = null; task() }
        }
    }
    fun cancel() { generation++; pending?.cancel(); pending = null }
}

internal data class TeachingPollRequest(val token: String, val generation: Long,
    val session: AccessibilitySessionState.Active)

/** One cancellable service timer shared by guarded AFTER verification and direct physical retry. */
internal class TeachingAfterPoller(scheduler: CaptureScheduler,
    private val current: () -> TeachingPollRequest?, private val remainingMs: () -> Long,
    private val observe: (TeachingPollRequest) -> Unit, private val refresh: () -> Unit) {
    private val delay = TeachingRelayDelay(scheduler)
    private var pending: TeachingPollRequest? = null
    fun arm() {
        val request = current() ?: run { cancel(); return }
        if (pending == request) return
        pending = request
        delay.schedule(minOf(80L,remainingMs().coerceAtLeast(0))) {
            pending = null
            if (current() == request) { observe(request); refresh() }
        }
    }
    fun cancel() { pending = null; delay.cancel() }
}
