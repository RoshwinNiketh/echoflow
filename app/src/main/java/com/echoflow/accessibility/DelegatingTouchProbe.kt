package com.echoflow.accessibility

import com.echoflow.recording.*
import java.util.Collections

enum class ProbeCounter {
    CONTROLLER_ARM_ATTEMPTS, CONTROLLER_ARMED, CONTROLLER_ARM_FAILED,
    MOTION_CALLBACKS, ACTION_DOWN_RECEIVED, DELEGATION_REQUESTED, DELEGATION_REQUEST_EXCEPTION,
    STATE_TOUCH_INTERACTING, STATE_DELEGATING, STATE_CLEAR, STATE_TOUCH_EXPLORING, STATE_DRAGGING,
    CONTROLLER_UNREGISTERED, TOUCH_EXPLORATION_DISABLED, DELEGATION_UNCONFIRMED,
    TOUCH_POINT_UNIQUE_TARGET, TOUCH_POINT_AMBIGUOUS, TOUCH_POINT_UNRESOLVED,
    PROBE_WATCHDOG_EXPIRED, CLEANUP_FAILED, EMERGENCY_DISABLE_REQUESTED,
}
enum class ProbeStopReason {
    TEACHING_STOPPED, OBSERVATION_CHANGED, SERVICE_DESTROYED, API_UNSUPPORTED, CAPABILITY_MISSING,
    ARM_FAILED, DELEGATION_FAILED, DELEGATION_UNCONFIRMED, UNEXPECTED_CONTROLLER_STATE,
    PROBE_WATCHDOG_EXPIRED, DIAGNOSTIC_FAILED,
}
enum class ProbeControllerState { TOUCH_INTERACTING, DELEGATING, CLEAR, TOUCH_EXPLORING, DRAGGING, UNKNOWN }
data class ProbeDiagnostics(val armed: Boolean, val counters: Map<ProbeCounter, Long>,
    val reason: ProbeStopReason?, val candidate: TouchNodeIdentity?)

/** A display allowlist: never render candidate bounds, point coordinates, labels or foreign packages. */
fun ProbeDiagnostics.probeDisplay(): String = buildString {
    append("controller armed=$armed reason=${reason ?: "NONE"}\n")
    append(counters.entries.chunked(2).joinToString("\n") { row -> row.joinToString("  ") { "${it.key}=${it.value}" } })
    candidate?.let { append("\nresourceId=${it.resourceId ?: "NONE"} class=${it.className ?: "NONE"} clickable=${it.clickable} editable=${it.editable}") }
}

internal interface ProbeCallbacks {
    fun motion(down: Boolean, eventMs: Long, x: Float, y: Float)
    fun state(value: ProbeControllerState)
}
/** The service owns the only Android implementation. No Android types cross this boundary. */
internal interface TouchControllerPort {
    val apiLevel: Int
    val explorationFlag: Int
    fun hasCapability(): Boolean
    fun readFlags(): Int
    fun writeFlags(flags: Int)
    fun register(callbacks: ProbeCallbacks)
    fun unregister()
    fun requestDelegating()
    fun emergencyDisable()
}
internal interface ProbeEvidenceSink {
    fun down(eventMs: Long, x: Float, y: Float): TouchPointResult
    fun clear()
    fun discard()
}

/** Main-service-thread coordination. No point/event history, no action-producing methods.
 * Callback registration precedes flag enable; cleanup always attempts both unregister and flag removal.
 */
internal class DelegatingTouchProbe(
    private val port: TouchControllerPort, private val scheduler: CaptureScheduler,
    private val nowMs: () -> Long, private val evidence: ProbeEvidenceSink,
    private val changed: (ProbeDiagnostics) -> Unit,
    private val watchdogMs: Long = 120_000, private val confirmationMs: Long = 1_000,
) {
    init { require(watchdogMs in 1..120_000 && confirmationMs in 1..5_000) }
    private var armed = false
    private var attemptedRegistration = false
    private var originalFlags: Int? = null
    private var deadline = 0L
    private var generation = 0L
    private var watchdog: ScheduledCapture? = null
    private var confirmation: ScheduledCapture? = null
    private var interaction = false
    private var delegated = false
    private var candidate: TouchNodeIdentity? = null
    private var reason: ProbeStopReason? = null
    private val counters = LongArray(ProbeCounter.entries.size)
    private fun count(key: ProbeCounter) { counters[key.ordinal] = TeachingCounters.increment(counters[key.ordinal]) }
    fun view() = ProbeDiagnostics(armed, Collections.unmodifiableMap(ProbeCounter.entries.associateWith { counters[it.ordinal] }), reason, candidate)
    private fun publish() { changed(view()) }

    fun arm() {
        if (armed || attemptedRegistration) return
        count(ProbeCounter.CONTROLLER_ARM_ATTEMPTS)
        if (port.apiLevel < 33) { count(ProbeCounter.CONTROLLER_ARM_FAILED); reason = ProbeStopReason.API_UNSUPPORTED; publish(); return }
        val ticket = ++generation
        try {
            originalFlags = port.readFlags()
            if (!port.hasCapability()) {
                count(ProbeCounter.CONTROLLER_ARM_FAILED); disarm(ProbeStopReason.CAPABILITY_MISSING); return
            }
            // Clear any unexpected prior request before registering; never leave the platform exploring unobserved.
            if (originalFlags!! and port.explorationFlag != 0) port.writeFlags(originalFlags!! and port.explorationFlag.inv())
            attemptedRegistration = true
            port.register(object : ProbeCallbacks {
                override fun motion(down: Boolean, eventMs: Long, x: Float, y: Float) {
                    if (ticket == generation) onMotion(down, eventMs, x, y)
                }
                override fun state(value: ProbeControllerState) { if (ticket == generation) onState(value) }
            })
            deadline = nowMs() + watchdogMs
            watchdog = scheduler.schedule(watchdogMs) {
                if (ticket == generation && armed) expire()
            }
            val expected = originalFlags!! or port.explorationFlag
            port.writeFlags(expected)
            check(port.readFlags() == expected)
            armed = true; reason = null; count(ProbeCounter.CONTROLLER_ARMED); publish()
        } catch (_: RuntimeException) {
            count(ProbeCounter.CONTROLLER_ARM_FAILED); disarm(ProbeStopReason.ARM_FAILED)
        }
    }

    private fun onMotion(down: Boolean, eventMs: Long, x: Float, y: Float) {
        if (!armed) return // Only stale callbacks can arrive after unregister/flag removal.
        if (down) {
            // CRITICAL: no counters, clock reads, context queries, snapshots or resolution before this request.
            try { port.requestDelegating() }
            catch (_: RuntimeException) {
                count(ProbeCounter.MOTION_CALLBACKS); count(ProbeCounter.ACTION_DOWN_RECEIVED)
                count(ProbeCounter.DELEGATION_REQUEST_EXCEPTION); disarm(ProbeStopReason.DELEGATION_FAILED); return
            }
            count(ProbeCounter.DELEGATION_REQUESTED)
        }
        count(ProbeCounter.MOTION_CALLBACKS)
        if (down) count(ProbeCounter.ACTION_DOWN_RECEIVED)
        if (nowMs() >= deadline) { expire(); return }
        if (!down) { publish(); return }
        if (interaction && !delegated) count(ProbeCounter.DELEGATION_UNCONFIRMED)
        confirmation?.cancel(); interaction = true; delegated = false; candidate = null
        val ticket = generation
        try {
            confirmation = scheduler.schedule(confirmationMs) {
                if (ticket == generation && armed && interaction && !delegated) {
                    count(ProbeCounter.DELEGATION_UNCONFIRMED); disarm(ProbeStopReason.DELEGATION_UNCONFIRMED)
                }
            }
            when (val result = evidence.down(eventMs, x, y)) {
                is TouchPointResult.Unique -> { candidate = result.candidate; count(ProbeCounter.TOUCH_POINT_UNIQUE_TARGET) }
                TouchPointResult.Ambiguous -> count(ProbeCounter.TOUCH_POINT_AMBIGUOUS)
                TouchPointResult.Unresolved -> count(ProbeCounter.TOUCH_POINT_UNRESOLVED)
            }
            publish()
        } catch (_: RuntimeException) { disarm(ProbeStopReason.DIAGNOSTIC_FAILED) }
    }

    private fun onState(value: ProbeControllerState) {
        if (!armed) return
        if (nowMs() >= deadline) { expire(); return }
        when (value) {
            ProbeControllerState.TOUCH_INTERACTING -> count(ProbeCounter.STATE_TOUCH_INTERACTING)
            ProbeControllerState.DELEGATING -> {
                count(ProbeCounter.STATE_DELEGATING)
                if (interaction) { delegated = true; confirmation?.cancel(); confirmation = null }
            }
            ProbeControllerState.CLEAR -> {
                count(ProbeCounter.STATE_CLEAR)
                confirmation?.cancel(); confirmation = null
                try {
                    if (interaction && delegated) evidence.clear()
                    else if (interaction) { count(ProbeCounter.DELEGATION_UNCONFIRMED); evidence.discard() }
                } catch (_: RuntimeException) { disarm(ProbeStopReason.DIAGNOSTIC_FAILED); return }
                interaction = false; delegated = false
            }
            ProbeControllerState.TOUCH_EXPLORING -> {
                count(ProbeCounter.STATE_TOUCH_EXPLORING); disarm(ProbeStopReason.UNEXPECTED_CONTROLLER_STATE); return
            }
            ProbeControllerState.DRAGGING -> {
                count(ProbeCounter.STATE_DRAGGING); disarm(ProbeStopReason.UNEXPECTED_CONTROLLER_STATE); return
            }
            ProbeControllerState.UNKNOWN -> { disarm(ProbeStopReason.UNEXPECTED_CONTROLLER_STATE); return }
        }
        publish()
    }
    private fun expire() { count(ProbeCounter.PROBE_WATCHDOG_EXPIRED); disarm(ProbeStopReason.PROBE_WATCHDOG_EXPIRED) }

    fun disarm(stopReason: ProbeStopReason) {
        val needsCleanup = armed || attemptedRegistration || originalFlags != null
        armed = false; generation++; watchdog?.cancel(); watchdog = null; confirmation?.cancel(); confirmation = null
        interaction = false; delegated = false; candidate = null
        if (reason == null || needsCleanup) reason = stopReason
        var failed = false
        if (attemptedRegistration) {
            try { port.unregister(); count(ProbeCounter.CONTROLLER_UNREGISTERED) } catch (_: RuntimeException) { failed = true }
        }
        if (originalFlags != null) {
            try {
                val flags = port.readFlags() and port.explorationFlag.inv()
                port.writeFlags(flags)
                check(port.readFlags() == flags)
                count(ProbeCounter.TOUCH_EXPLORATION_DISABLED)
            } catch (_: RuntimeException) { failed = true }
        }
        attemptedRegistration = false; originalFlags = null
        try { evidence.discard() } catch (_: RuntimeException) { failed = true }
        if (failed) {
            count(ProbeCounter.CLEANUP_FAILED)
            // The safest platform fallback is disabling this service, never leaving exploration requested.
            try { port.emergencyDisable(); count(ProbeCounter.EMERGENCY_DISABLE_REQUESTED) } catch (_: RuntimeException) { /* surfaced by CLEANUP_FAILED */ }
        }
        publish()
    }
}
