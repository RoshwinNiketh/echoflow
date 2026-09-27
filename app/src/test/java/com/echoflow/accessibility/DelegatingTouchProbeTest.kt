package com.echoflow.accessibility

import com.echoflow.recording.*
import org.junit.Assert.*
import org.junit.Test

internal class ProbeTestClock : CaptureScheduler {
    data class Task(val due: Long, val task: () -> Unit, var cancelled: Boolean = false)
    var now = 0L
    val tasks = mutableListOf<Task>()
    override fun schedule(delayMs: Long, task: () -> Unit): ScheduledCapture {
        val queued = Task(now + delayMs, task); tasks.add(queued)
        return ScheduledCapture { queued.cancelled = true }
    }
    fun advance(time: Long) {
        while (true) {
            val next = tasks.filter { !it.cancelled && it.due <= time }.minByOrNull { it.due } ?: break
            tasks.remove(next); now = next.due; next.task()
        }
        now = time
    }
}
internal class ProbeTestPort(val calls: MutableList<String> = mutableListOf()) : TouchControllerPort {
    override var apiLevel = 36
    override val explorationFlag = 4
    var flags = 0x50 or 0x1000
    var capable = true
    var registerFails = false
    var enableFails = false
    var unregisterFails = false
    var disableFails = false
    var delegationFails = false
    var ignoreEnable = false
    var registered = false
    lateinit var callback: ProbeCallbacks
    override fun hasCapability() = capable
    override fun readFlags() = flags
    override fun writeFlags(flags: Int) {
        calls.add(if (flags and explorationFlag != 0) "enable" else "disable")
        if (flags and explorationFlag != 0 && enableFails) error("enable")
        if (flags and explorationFlag == 0 && disableFails) error("disable")
        if (!ignoreEnable || flags and explorationFlag == 0) this.flags = flags
    }
    override fun register(callbacks: ProbeCallbacks) {
        calls.add("register"); callback = callbacks; registered = true
        if (registerFails) error("partial register")
    }
    override fun unregister() { calls.add("unregister"); if (unregisterFails) error("unregister"); registered = false }
    override fun requestDelegating() { calls.add("delegate"); if (delegationFails) error("delegate") }
    override fun emergencyDisable() { calls.add("emergency"); flags = flags and explorationFlag.inv(); registered = false }
}

class DelegatingTouchProbeTest {
    private val calls = mutableListOf<String>()
    private val clock = ProbeTestClock()
    private val port = ProbeTestPort(calls)
    private var resolved: TouchPointResult = TouchPointResult.Unresolved
    private var failDiagnostic = false
    private var contextPackage = "org.example.target"
    private val evidence = object : ProbeEvidenceSink {
        override fun down(eventMs: Long, x: Float, y: Float): TouchPointResult {
            calls.add("resolve"); if (failDiagnostic) error("diagnostic")
            return if (contextPackage == "org.example.target") resolved else TouchPointResult.Unresolved
        }
        override fun clear() { calls.add("clear") }
        override fun discard() { calls.add("discard") }
    }
    private val probe = DelegatingTouchProbe(port, clock, { calls.add("clock"); clock.now }, evidence, { calls.add("publish") })
    private fun down() = port.callback.motion(true, 1_000, 13.75f, 29.25f)
    private fun state(value: ProbeControllerState) = port.callback.state(value)
    private fun count(key: ProbeCounter) = probe.view().counters.getValue(key)

    @Test fun cannotArmBelowApi33() {
        port.apiLevel = 32; probe.arm(); assertFalse(probe.view().armed)
        assertFalse(calls.contains("register")); assertEquals(ProbeStopReason.API_UNSUPPORTED, probe.view().reason)
    }
    @Test fun capabilityAbsenceFailsClosed() {
        port.capable = false; probe.arm(); assertFalse(probe.view().armed)
        assertFalse(port.registered); assertEquals(0, port.flags and port.explorationFlag)
        assertEquals(ProbeStopReason.CAPABILITY_MISSING, probe.view().reason)
    }
    @Test fun enableAddsOnlyExplorationFlag() {
        val original = port.flags; probe.arm(); assertEquals(original or port.explorationFlag, port.flags)
        assertTrue(probe.view().armed); assertEquals(1L, count(ProbeCounter.CONTROLLER_ARMED))
    }
    @Test fun registrationPrecedesFlagEnable() {
        probe.arm(); assertTrue(calls.indexOf("register") < calls.indexOf("enable"))
    }
    @Test fun disablingRemovesOnlyExplorationFlagAndPreservesExistingFlags() {
        val original = port.flags; probe.arm(); probe.disarm(ProbeStopReason.TEACHING_STOPPED)
        assertEquals(original, port.flags); assertFalse(port.registered)
        assertEquals(1L, count(ProbeCounter.CONTROLLER_UNREGISTERED)); assertEquals(1L, count(ProbeCounter.TOUCH_EXPLORATION_DISABLED))
    }
    @Test fun cleanupPreservesOtherFlagsAddedWhileArmed() {
        probe.arm(); port.flags = port.flags or 0x2000
        probe.disarm(ProbeStopReason.TEACHING_STOPPED); assertEquals(0x3050, port.flags)
    }
    @Test fun repeatedArmDoesNotDuplicateCallbackOrRenewWatchdog() {
        probe.arm(); clock.advance(60_000); probe.arm(); clock.advance(120_000)
        assertEquals(1, calls.count { it == "register" }); assertFalse(probe.view().armed)
        assertEquals(1L, count(ProbeCounter.CONTROLLER_ARM_ATTEMPTS))
    }
    @Test fun watchdogDisarmsAt120Seconds() {
        probe.arm(); clock.advance(119_999); assertTrue(probe.view().armed)
        clock.advance(120_000); assertFalse(probe.view().armed); assertEquals(0, port.flags and port.explorationFlag)
        assertEquals(ProbeStopReason.PROBE_WATCHDOG_EXPIRED, probe.view().reason)
        assertEquals(1L, count(ProbeCounter.PROBE_WATCHDOG_EXPIRED))
    }
    @Test fun stopDisarmsImmediatelyAndCancelsWatchdog() {
        probe.arm(); probe.disarm(ProbeStopReason.TEACHING_STOPPED); assertFalse(probe.view().armed)
        assertFalse(port.registered); clock.advance(130_000); assertEquals(0L, count(ProbeCounter.PROBE_WATCHDOG_EXPIRED))
    }
    @Test fun observationReplacementDisarms() {
        probe.arm(); probe.disarm(ProbeStopReason.OBSERVATION_CHANGED)
        assertFalse(port.registered); assertEquals(0, port.flags and port.explorationFlag)
    }
    @Test fun serviceDestructionDisarmsAndOldCallbackCannotRun() {
        probe.arm(); val old = port.callback; probe.disarm(ProbeStopReason.SERVICE_DESTROYED)
        calls.clear(); old.motion(true, 1, 1f, 1f); old.state(ProbeControllerState.CLEAR)
        assertTrue(calls.isEmpty()); assertFalse(probe.view().armed)
    }
    @Test fun failedRegistrationCleansUpPartialCallbackAndFlags() {
        port.registerFails = true; probe.arm(); assertFalse(port.registered); assertEquals(0, port.flags and port.explorationFlag)
        assertEquals(1L, count(ProbeCounter.CONTROLLER_ARM_FAILED))
    }
    @Test fun failedEnableCleansUpAndDoesNotArm() {
        port.enableFails = true; probe.arm(); assertFalse(probe.view().armed)
        assertFalse(port.registered); assertEquals(0, port.flags and port.explorationFlag)
    }
    @Test fun ignoredFlagEnableFailsClosed() {
        port.ignoreEnable = true; probe.arm(); assertFalse(probe.view().armed); assertFalse(port.registered)
        assertEquals(ProbeStopReason.ARM_FAILED, probe.view().reason)
    }
    @Test fun unregisterFailureStillRemovesFlagAndRequestsEmergencyDisable() {
        probe.arm(); port.unregisterFails = true; probe.disarm(ProbeStopReason.TEACHING_STOPPED)
        assertEquals(0, port.flags and port.explorationFlag); assertTrue(calls.contains("disable")); assertTrue(calls.contains("emergency"))
        assertEquals(1L, count(ProbeCounter.CLEANUP_FAILED))
    }
    @Test fun flagRemovalFailureRequestsEmergencyDisableWithoutClaimingSuccessfulRemoval() {
        probe.arm(); port.disableFails = true; probe.disarm(ProbeStopReason.TEACHING_STOPPED)
        assertTrue(calls.contains("unregister")); assertTrue(calls.contains("emergency"))
        assertEquals(0L, count(ProbeCounter.TOUCH_EXPLORATION_DISABLED)); assertFalse(probe.view().armed)
    }
    @Test fun everyDownRequestsDelegationIncludingMalformedRepeatedDown() {
        probe.arm(); down(); down(); assertEquals(2L, count(ProbeCounter.DELEGATION_REQUESTED))
        assertEquals(2, calls.count { it == "delegate" })
    }
    @Test fun delegationPrecedesEvenClockAndCountersPublicationAndResolution() {
        probe.arm(); calls.clear(); down()
        assertEquals("delegate", calls.first()); assertTrue(calls.indexOf("delegate") < calls.indexOf("resolve"))
    }
    @Test fun targetDownDelegates() {
        resolved = TouchPointResult.Unique(TouchNodeIdentity(contextPackage, "id", "Widget", NodeBounds(0, 0, 100, 100), true, false, listOf(0)))
        probe.arm(); down(); assertEquals(1L, count(ProbeCounter.DELEGATION_REQUESTED)); assertNotNull(probe.view().candidate)
    }
    @Test fun foreignDownDelegatesBeforeUnresolvedEvidence() {
        contextPackage = "org.example.foreign"; probe.arm(); down()
        assertEquals(1L, count(ProbeCounter.DELEGATION_REQUESTED)); assertEquals(1L, count(ProbeCounter.TOUCH_POINT_UNRESOLVED))
    }
    @Test fun ownEchoFlowDownCannotBeFilteredBeforeDelegation() {
        contextPackage = "com.echoflow"; probe.arm(); calls.clear(); down(); assertEquals("delegate", calls.first())
        assertNull(probe.view().candidate)
    }
    @Test fun imeDownCannotBeFilteredBeforeDelegation() {
        contextPackage = "org.example.ime"; probe.arm(); calls.clear(); down(); assertEquals("delegate", calls.first())
        assertNull(probe.view().candidate)
    }
    @Test fun systemUiDownCannotBeFilteredBeforeDelegation() {
        contextPackage = "com.android.systemui"; probe.arm(); calls.clear(); down(); assertEquals("delegate", calls.first())
        assertNull(probe.view().candidate)
    }
    @Test fun delegationExceptionDisarmsWithoutResolutionOrReplacementAction() {
        probe.arm(); port.delegationFails = true; calls.clear(); down()
        assertEquals("delegate", calls.first()); assertFalse(calls.contains("resolve")); assertFalse(calls.contains("clear"))
        assertFalse(probe.view().armed); assertEquals(0, port.flags and port.explorationFlag)
        assertEquals(1L, count(ProbeCounter.DELEGATION_REQUEST_EXCEPTION))
    }
    @Test fun diagnosticExceptionAfterDelegationDisarms() {
        probe.arm(); failDiagnostic = true; down(); assertFalse(probe.view().armed)
        assertEquals(ProbeStopReason.DIAGNOSTIC_FAILED, probe.view().reason)
    }
    @Test fun stateTouchInteractingDelegatingClearAreCountedAndClearCompletesOnlyOnce() {
        probe.arm(); state(ProbeControllerState.TOUCH_INTERACTING); down(); state(ProbeControllerState.DELEGATING)
        state(ProbeControllerState.CLEAR); state(ProbeControllerState.CLEAR)
        assertEquals(1L, count(ProbeCounter.STATE_TOUCH_INTERACTING)); assertEquals(1L, count(ProbeCounter.STATE_DELEGATING))
        assertEquals(2L, count(ProbeCounter.STATE_CLEAR)); assertEquals(1, calls.count { it == "clear" })
    }
    @Test fun clearWithoutDelegationConfirmationDoesNotCompleteEpisode() {
        probe.arm(); down(); state(ProbeControllerState.CLEAR)
        assertFalse(calls.contains("clear")); assertEquals(1L, count(ProbeCounter.DELEGATION_UNCONFIRMED))
    }
    @Test fun missingDelegationStateTimesOutAndDisarms() {
        probe.arm(); down(); clock.advance(1_000)
        assertFalse(probe.view().armed); assertEquals(1L, count(ProbeCounter.DELEGATION_UNCONFIRMED))
    }
    @Test fun observedDelegationCancelsConfirmationTimeout() {
        probe.arm(); down(); state(ProbeControllerState.DELEGATING); clock.advance(1_001)
        assertTrue(probe.view().armed); assertEquals(0L, count(ProbeCounter.DELEGATION_UNCONFIRMED))
    }
    @Test fun touchExploringFailsClosedWithoutCompletingAnEpisode() {
        probe.arm(); down(); state(ProbeControllerState.TOUCH_EXPLORING)
        assertFalse(probe.view().armed); assertFalse(calls.contains("clear")); assertEquals(1L, count(ProbeCounter.STATE_TOUCH_EXPLORING))
    }
    @Test fun draggingFailsClosedWithoutCompletingAnEpisode() {
        probe.arm(); down(); state(ProbeControllerState.DRAGGING)
        assertFalse(probe.view().armed); assertFalse(calls.contains("clear")); assertEquals(1L, count(ProbeCounter.STATE_DRAGGING))
    }
    @Test fun nonDownOnlyCountsCallbackNeverResolvesOrRequestsControl() {
        probe.arm(); calls.clear(); port.callback.motion(false, 0, 0f, 0f)
        assertFalse(calls.contains("delegate")); assertFalse(calls.contains("resolve")); assertEquals(1L, count(ProbeCounter.MOTION_CALLBACKS))
    }
    @Test fun diagnosticOutcomeCountersRetainNoPoint() {
        resolved = TouchPointResult.Unique(TouchNodeIdentity("target", "id", "Widget", NodeBounds(0, 0, 50, 50), true, false, listOf(0)))
        probe.arm(); down(); assertEquals(1L, count(ProbeCounter.TOUCH_POINT_UNIQUE_TARGET))
        val diagnostic = probe.view(); assertFalse(diagnostic.toString().contains("13.75")); assertFalse(diagnostic.toString().contains("29.25"))
        assertFalse(diagnostic.probeDisplay().contains("NodeBounds")); assertFalse(diagnostic.probeDisplay().contains("13.75"))
        assertFalse(diagnostic.probeDisplay().contains("target"))
    }
    @Test fun ambiguityIsSeparateFromUnresolved() {
        resolved = TouchPointResult.Ambiguous; probe.arm(); down()
        assertEquals(1L, count(ProbeCounter.TOUCH_POINT_AMBIGUOUS)); assertEquals(0L, count(ProbeCounter.TOUCH_POINT_UNRESOLVED))
    }
    @Test fun noPlatformObjectsOrPointFieldsExistInProbeState() {
        for (type in listOf(DelegatingTouchProbe::class.java, ProbeDiagnostics::class.java)) {
            assertFalse(type.declaredFields.any { it.type.name.startsWith("android.") || it.name in listOf("x", "y", "event", "motionEvent") })
        }
    }
    @Test fun priorWatchdogAndCallbacksCannotDisarmRearmedProbe() {
        probe.arm(); val oldCallback = port.callback; val oldWatchdog = clock.tasks.single().task
        probe.disarm(ProbeStopReason.TEACHING_STOPPED); probe.arm(); oldWatchdog(); oldCallback.motion(true, 1, 1f, 1f)
        assertTrue(probe.view().armed); assertEquals(0L, count(ProbeCounter.DELEGATION_REQUESTED))
    }
}
