package com.echoflow.recording

import com.echoflow.accessibility.*
import com.echoflow.flow.ActionType
import org.junit.Assert.*
import org.junit.Test

class TouchRecorderIntegrationTest {
    private val pkg = "org.example.target"
    private val sessions = AccessibilitySessionController()
    private val active = sessions.start(pkg)
    private var now = 0L
    private var wall = 100L
    private var serial = 0
    private val recorder = RecordingSessionController(sessions, "own", nowMs = { now }, epochMs = { wall })
    private fun node(text: String = "secret-value") = UiNodeDescriptor("node", pkg, "Input", "id", text, "description",
        NodeBounds(0, 0, 80, 40), true, true, true, true, false, true, listOf(0), focused = false, selected = false)
    private fun publish(text: String = "secret-value", diagnosticOnly: Boolean = false) {
        val nodes = listOf(node(text))
        val snapshot = AccessibilitySnapshot("s${++serial}", active.sessionId, ++wall, pkg, pkg, null,
            SnapshotTrigger.WINDOW_CONTENT_CHANGED, nodes, nodes, ScreenSignature(pkg, null, listOf("id"), listOf(text)),
            SnapshotMetrics(1, 1, 1, 1, 0, true, false, emptyList(), SnapshotTrigger.WINDOW_CONTENT_CHANGED, wall, 1, 1, 1, 1, 1))
        val result = CaptureResult(CaptureStatus.SUCCESS, snapshot)
        sessions.publish(active, result); recorder.onCapture(result, diagnosticOnly)
    }
    private fun start() { recorder.start(); publish() }
    private fun boundary(trigger: SnapshotTrigger, current: Boolean = true) = recorder.onTouchBoundary(active.sessionId, trigger, now + 1_000, current, wall)
    private fun begin() = boundary(SnapshotTrigger.TOUCH_INTERACTION_START)
    private fun end(): Long? { now += 100; return boundary(SnapshotTrigger.TOUCH_INTERACTION_END) }
    private fun event(trigger: SnapshotTrigger, source: RecordingSource? = null) = RecordingEvent(active.sessionId, pkg,
        trigger, wall, now + 1_000, source)
    private fun count(key: TouchCounter) = recorder.view().touchDiagnostics!!.counters.getValue(key)
    private fun actions() = recorder.view().trace!!.actions

    @Test fun touchBoundariesAndAfterCaptureNeverCreateRecordedAction() {
        start(); begin(); assertEquals(150L, end()); now += 150; publish(diagnosticOnly = true)
        assertTrue(actions().isEmpty()); assertEquals(1L, count(TouchCounter.TOUCH_WITH_TARGET_AFTER))
    }
    @Test fun touchOnlyCaptureCannotTriggerExistingTextFallback() {
        start(); recorder.onEvent(event(SnapshotTrigger.VIEW_FOCUSED, node().teachingSource()))
        begin(); end(); now += 150; publish("changed literal", diagnosticOnly = true)
        assertTrue(actions().isEmpty()); assertEquals(0L, recorder.view().eventDiagnostics.correlation.getValue(CorrelationCounter.FALLBACK_TEXT_ACCEPTED))
    }
    @Test fun touchSourceInspectionAlwaysDeniedRegardlessOfPackage() {
        for (trigger in listOf(SnapshotTrigger.TOUCH_INTERACTION_START, SnapshotTrigger.TOUCH_INTERACTION_END)) {
            assertFalse(TeachingSourcePolicy.shouldInspect(pkg, pkg, trigger, false))
            assertFalse(TeachingSourcePolicy.shouldInspect(pkg, null, trigger, false))
        }
    }
    @Test fun removedAccessibilityEventBoundaryPathCannotStartOrCompleteEpisodes() {
        start(); recorder.onEvent(event(SnapshotTrigger.TOUCH_INTERACTION_START, node().teachingSource()))
        now += 100; recorder.onEvent(event(SnapshotTrigger.TOUCH_INTERACTION_END, node().teachingSource()))
        assertTrue(actions().isEmpty()); assertEquals(0L, count(TouchCounter.TOUCH_EPISODES_COMPLETED))
    }
    @Test fun historicalSnapshotCannotSupplyBefore() {
        start(); val result = CaptureResult(CaptureStatus.ROOT_UNAVAILABLE); sessions.publish(active, result); recorder.onCapture(result)
        begin(); end(); assertEquals(0L, count(TouchCounter.TOUCH_WITH_TARGET_BEFORE))
    }
    @Test fun unpublishedAfterResultCannotAssociate() {
        start(); begin(); end(); now += 150
        recorder.onCapture(CaptureResult(CaptureStatus.SUCCESS, sessions.repository.read().currentSnapshot), true)
        assertEquals(0L, count(TouchCounter.TOUCH_WITH_TARGET_AFTER))
    }
    @Test fun foreignTransitionCancelsPendingAfter() {
        start(); begin(); end()
        val result = sessions.packageMismatch(active, null, SnapshotTrigger.WINDOW_STATE_CHANGED, wall)
        recorder.onCapture(result); now += 150; publish(diagnosticOnly = true)
        assertEquals(0L, count(TouchCounter.TOUCH_WITH_TARGET_AFTER))
    }
    @Test fun newTeachingStartResetsAllTouchDiagnostics() {
        start(); begin(); end(); recorder.start()
        assertTrue(recorder.view().touchDiagnostics!!.counters.values.all { it == 0L })
        assertNull(recorder.view().touchDiagnostics!!.last)
        now += 150; publish(diagnosticOnly = true); assertEquals(0L, count(TouchCounter.TOUCH_WITH_TARGET_AFTER))
    }
    @Test fun stopFreezesEvenWhileObservationStillPublishes() {
        start(); begin(); end(); recorder.stop(); val frozen = recorder.view().touchDiagnostics
        now += 150; publish(diagnosticOnly = true); begin(); recorder.onEvent(event(SnapshotTrigger.VIEW_SCROLLED)); recorder.tick()
        assertEquals(frozen, recorder.view().touchDiagnostics)
    }
    @Test fun observationReplacementCannotPublishOldTouchIntoNewTeaching() {
        start(); begin(); end(); sessions.start(pkg); recorder.start()
        now += 150; publish(diagnosticOnly = true)
        assertEquals(0L, count(TouchCounter.TOUCH_WITH_TARGET_AFTER)); assertNull(recorder.view().touchDiagnostics!!.last)
    }
    @Test fun scrollRecordingIsUnchangedWithOrWithoutTouch() {
        for (inside in listOf(false, true)) {
            start(); if (inside) begin()
            recorder.onEvent(event(SnapshotTrigger.VIEW_SCROLLED, node().teachingSource()))
            if (inside) end()
            assertEquals(listOf(ActionType.SCROLL_UNKNOWN), actions().map { it.action })
            assertEquals(1L, count(if (inside) TouchCounter.TARGET_SCROLL_INSIDE_TOUCH else TouchCounter.TARGET_SCROLL_OUTSIDE_TOUCH))
        }
    }
    @Test fun pendingDeadlineIncludesTouchTimeoutAndStopCancelsIt() {
        start(); begin(); assertEquals(5_000L, recorder.pendingCorrelationDelay())
        recorder.stop(); assertNull(recorder.pendingCorrelationDelay())
    }
    @Test fun receiptClockTimeoutRunsWithoutMoreEvents() {
        start(); begin(); now = 5_000; recorder.tick()
        assertEquals(1L, count(TouchCounter.TOUCH_EPISODES_ABORTED)); assertNull(recorder.pendingCorrelationDelay())
    }
}
