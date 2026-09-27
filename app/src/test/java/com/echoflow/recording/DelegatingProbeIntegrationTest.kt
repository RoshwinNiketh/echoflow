package com.echoflow.recording

import com.echoflow.accessibility.*
import com.echoflow.util.EchoFlowJson
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class DelegatingProbeIntegrationTest {
    private val pkg = "org.example.target"
    private val sessions = AccessibilitySessionController()
    private var active = sessions.start(pkg)
    private val clock = ProbeTestClock()
    private val port = ProbeTestPort()
    private var wall = 100L
    private var serial = 0
    private var current = true
    private var settle: Long? = null
    private var teachingId = ""
    private val recorder = RecordingSessionController(sessions, "org.example.own", nowMs = { clock.now }, epochMs = { wall })
    private val events = mutableListOf<TeachingLifecycle>()
    private val probe = DelegatingTouchProbe(port, clock, { clock.now }, object : ProbeEvidenceSink {
        override fun down(eventMs: Long, x: Float, y: Float): TouchPointResult {
            recorder.onTouchBoundary(active.sessionId, SnapshotTrigger.TOUCH_INTERACTION_START, eventMs, current, wall)
            return if (current) recorder.probeSnapshot(active.sessionId)?.let { TouchPointResolver.resolve(x, y, pkg, it.nodes) }
                ?: TouchPointResult.Unresolved else TouchPointResult.Unresolved
        }
        override fun clear() {
            settle = recorder.onTouchBoundary(active.sessionId, SnapshotTrigger.TOUCH_INTERACTION_END, 1_000 + clock.now, current, wall)
        }
        override fun discard() { recorder.discardProbeEvidence() }
    }, { recorder.updateProbeDiagnostics(teachingId, it) })
    private val listener = TeachingListener {
        events.add(it)
        when (it) {
            is TeachingLifecycle.Started -> { teachingId = it.teachingId; if (it.experimentalProbe) probe.arm() }
            is TeachingLifecycle.Stopped -> probe.disarm(if (it.reason == TeachingStopReason.OBSERVATION_CHANGED)
                ProbeStopReason.OBSERVATION_CHANGED else ProbeStopReason.TEACHING_STOPPED)
        }
    }
    init { recorder.addTeachingListener(listener) }
    private fun publish(focused: Boolean = false, partial: Boolean = false) {
        val node = UiNodeDescriptor("node", pkg, "Input", "resource", "private literal", "private description",
            NodeBounds(0, 0, 100, 100), true, true, false, true, false, true, listOf(0), focused = focused)
        val snapshot = AccessibilitySnapshot("s${++serial}", active.sessionId, ++wall, pkg, pkg, null,
            SnapshotTrigger.WINDOW_CONTENT_CHANGED, listOf(node), listOf(node), ScreenSignature(pkg, null, listOf("resource"), listOf("private label")),
            SnapshotMetrics(1, 1, 1, 1, 1, true, partial, emptyList(), SnapshotTrigger.WINDOW_CONTENT_CHANGED, wall, 1, 1, 1, 1, 1))
        val result = CaptureResult(if (partial) CaptureStatus.TRUNCATED else CaptureStatus.SUCCESS, snapshot)
        sessions.publish(active, result); recorder.onCapture(result, diagnosticOnly = true)
    }
    private fun ready() { recorder.start(experimentalProbe = true); publish() }
    private fun down() = port.callback.motion(true, 1_000 + clock.now, 25.75f, 30.25f)
    private fun end() { port.callback.state(ProbeControllerState.DELEGATING); clock.advance(clock.now + 100); port.callback.state(ProbeControllerState.CLEAR) }
    private fun touch() = recorder.view().touchDiagnostics!!

    @Test fun teachingStartNotifiesObserverAndArmsRequestedProbe() {
        ready(); assertTrue(probe.view().armed); assertTrue((events.single() as TeachingLifecycle.Started).experimentalProbe)
    }
    @Test fun ordinaryTeachingStartDoesNotArmDefaultOffExperiment() {
        recorder.start(); assertFalse(port.registered); assertFalse(probe.view().armed)
    }
    @Test fun teachingStopNotifiesObserverAndDisarmsImmediately() {
        ready(); recorder.stop(); assertFalse(probe.view().armed); assertFalse(port.registered)
        assertEquals(TeachingStopReason.TEACHING_STOPPED, (events.last() as TeachingLifecycle.Stopped).reason)
    }
    @Test fun observationReplacementNotifiesAndDisarmsWithoutPolling() {
        ready(); sessions.start(pkg); assertFalse(port.registered)
        assertEquals(TeachingStopReason.OBSERVATION_CHANGED, (events.last() as TeachingLifecycle.Stopped).reason)
    }
    @Test fun observationStopNotifiesAndDisarmsWithoutActivityRefresh() {
        ready(); sessions.stop(); assertFalse(port.registered); assertFalse(probe.view().armed)
    }
    @Test fun repeatedTeachingStartStopsPriorProbeBeforeRegisteringAgain() {
        ready(); recorder.start(experimentalProbe = true)
        assertEquals(3, events.size); assertTrue(events[1] is TeachingLifecycle.Stopped)
        assertTrue(port.calls.indexOf("unregister") < port.calls.lastIndexOf("register"))
    }
    @Test fun removedListenerDoesNotReceiveOrRetainLifecycleWork() {
        recorder.removeTeachingListener(listener); recorder.start(experimentalProbe = true)
        assertTrue(events.isEmpty()); assertFalse(port.registered)
    }
    @Test fun failedTeachingStartDoesNotNotifyOrArm() {
        sessions.stop(); assertFalse(recorder.start(experimentalProbe = true)); assertTrue(events.isEmpty())
    }
    @Test fun actionDownStartsEpisodeAndDelegatedClearCompletesWithSettledAfter() {
        ready(); down(); assertEquals(TouchState.TOUCH_ACTIVE, touch().state)
        end(); assertEquals(150L, settle); clock.advance(clock.now + 150); publish(focused = true)
        assertEquals(1L, touch().counters.getValue(TouchCounter.TOUCH_WITH_TARGET_AFTER))
        assertNotNull(touch().last!!.diff!!.uniqueEditableFocused)
        assertTrue(recorder.view().trace!!.actions.isEmpty())
    }
    @Test fun clearWithoutStateDelegatingDoesNotRequestAfter() {
        ready(); down(); port.callback.state(ProbeControllerState.CLEAR)
        assertNull(settle); assertEquals(0L, touch().counters.getValue(TouchCounter.TOUCH_EPISODES_COMPLETED))
    }
    @Test fun foreignOrUnknownContextNeverResolvesButStillDelegates() {
        ready(); current = false; down(); end()
        assertEquals(1L, probe.view().counters.getValue(ProbeCounter.DELEGATION_REQUESTED))
        assertNull(probe.view().candidate); assertNull(settle); assertNull(touch().last!!.beforeSnapshotId)
    }
    @Test fun historicalSnapshotCannotResolvePoint() {
        ready(); val loss = CaptureResult(CaptureStatus.WINDOW_UNAVAILABLE); sessions.publish(active, loss); recorder.onCapture(loss)
        down(); assertNull(probe.view().candidate); assertEquals(1L, probe.view().counters.getValue(ProbeCounter.TOUCH_POINT_UNRESOLVED))
    }
    @Test fun incompleteSnapshotCannotResolvePoint() {
        ready(); publish(partial = true); down(); assertNull(probe.view().candidate)
    }
    @Test fun coordinatesAndLiteralTextNeverEnterTraceOrSerializedTrace() {
        ready(); down(); end(); clock.advance(300); publish(focused = true)
        val trace = recorder.view().trace!!
        val text = trace.toString() + EchoFlowJson.format.encodeToString(trace) + probe.view().toString() + probe.view().probeDisplay() + touch().touchDisplay()
        for (forbidden in listOf("25.75", "30.25", "private literal", "private description", "private label")) assertFalse(text.contains(forbidden))
        assertTrue(trace.actions.isEmpty())
    }
    @Test fun stopClearsStructuralCandidateAndPendingAfterEvenIfCaptureArrivesLate() {
        ready(); down(); end(); recorder.stop(); clock.advance(300); publish(focused = true)
        assertNull(probe.view().candidate); assertNull(touch().last); assertTrue(recorder.view().trace!!.actions.isEmpty())
    }
    @Test fun watchdogClearsEvidenceWithoutStoppingOrdinaryTeaching() {
        ready(); down(); end(); clock.advance(120_000)
        assertFalse(probe.view().armed); assertNull(touch().last); assertTrue(recorder.acceptsEvents(active.sessionId))
        assertEquals(ProbeStopReason.PROBE_WATCHDOG_EXPIRED, recorder.view().probeDiagnostics!!.reason)
    }
    @Test fun oldTeachingDiagnosticsCannotPublishIntoRestartedTeaching() {
        ready(); val oldId = teachingId; val oldView = probe.view(); recorder.start()
        recorder.updateProbeDiagnostics(oldId, oldView); assertNull(recorder.view().probeDiagnostics)
    }
}
