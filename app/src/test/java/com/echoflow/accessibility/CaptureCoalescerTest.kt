package com.echoflow.accessibility

import org.junit.Assert.*
import org.junit.Test

class CaptureCoalescerTest {
    @Test fun probeDisarmCancelsDiagnosticCaptureIncludingDequeuedTimer() {
        policy.onEvent(active, SnapshotTrigger.TOUCH_INTERACTION_END, null, 150)
        val dequeued = clock.tasks.single().action
        policy.cancelDiagnosticPending(); dequeued(); clock.advance(300)
        assertTrue(captured.isEmpty()); assertEquals(0, clock.pendingCount)
    }
    @Test fun probeDisarmPreservesPendingOrdinaryCapture() {
        event(); clock.advance(10); event()
        policy.onEvent(active, SnapshotTrigger.TOUCH_INTERACTION_END, null, 150)
        policy.cancelDiagnosticPending(); clock.advance(300)
        assertEquals(2, captured.size); assertEquals(SnapshotTrigger.WINDOW_CONTENT_CHANGED, captured.last().trigger)
    }
    @Test fun touchEndWaitsForSettleWithoutBlockingOrRepeating() {
        policy.onEvent(active, SnapshotTrigger.TOUCH_INTERACTION_END, null, 150)
        assertEquals(0, captured.size); assertEquals(1, clock.pendingCount)
        clock.advance(149); assertTrue(captured.isEmpty())
        clock.advance(150); assertEquals(1, captured.size)
        clock.advance(1000); assertEquals(1, captured.size); assertEquals(0, clock.pendingCount)
    }
    @Test fun touchEndMergesWithContentBurstAndKeepsOneTimer() {
        event(); clock.advance(10); event()
        policy.onEvent(active, SnapshotTrigger.TOUCH_INTERACTION_END, null, 150)
        for (time in 11L..299L) { clock.advance(time); event(); assertEquals(1, clock.pendingCount) }
        clock.advance(300); assertEquals(2, captured.size); assertEquals(0, clock.pendingCount)
    }
    @Test fun windowStateCannotPreemptTouchSettleWithAnEarlyCapture() {
        policy.onEvent(active, SnapshotTrigger.TOUCH_INTERACTION_END, null, 150)
        clock.advance(10); event(SnapshotTrigger.WINDOW_STATE_CHANGED)
        assertTrue(captured.isEmpty()); clock.advance(150); assertEquals(1, captured.size)
    }
    @Test fun touchTimerCannotDispatchAfterObservationRestart() {
        policy.onEvent(active, SnapshotTrigger.TOUCH_INTERACTION_END, null, 150)
        val dequeued = clock.tasks.single().action
        sessions.start("org.example.target"); dequeued(); clock.advance(1000)
        assertTrue(captured.isEmpty()); assertEquals(0, clock.pendingCount)
    }
    @Test fun touchRequestDoesNotDowngradePendingSemanticCaptureToDiagnosticOnly() {
        event(); clock.advance(10); event(SnapshotTrigger.VIEW_TEXT_CHANGED)
        policy.onEvent(active, SnapshotTrigger.TOUCH_INTERACTION_END, null, 150)
        clock.advance(300)
        assertEquals(SnapshotTrigger.VIEW_TEXT_CHANGED, captured.last().trigger)
        assertEquals(2, captured.size)
    }
    private class FakeScheduler : CaptureScheduler {
        data class Task(val due: Long, val action: () -> Unit, var cancelled: Boolean = false)
        var now = 0L
        val tasks = mutableListOf<Task>()
        override fun schedule(delayMs: Long, task: () -> Unit): ScheduledCapture {
            val item = Task(now + delayMs, task)
            tasks.add(item)
            return ScheduledCapture { item.cancelled = true }
        }
        fun advance(to: Long) {
            while (true) {
                val next = tasks.filter { !it.cancelled && it.due <= to }.minByOrNull { it.due } ?: break
                tasks.remove(next); now = next.due; next.action()
            }
            now = to
        }
        val pendingCount get() = tasks.count { !it.cancelled }
    }
    private val sessions = AccessibilitySessionController()
    private var active = sessions.start("org.example.target")
    private val clock = FakeScheduler()
    private val captured = mutableListOf<PendingCapture>()
    private val policy = CaptureCoalescer(sessions, clock, { clock.now }, { captured.add(it) })
    private fun event(trigger: SnapshotTrigger = SnapshotTrigger.WINDOW_CONTENT_CHANGED) = policy.onEvent(active, trigger, null)

    @Test fun isolatedEventCapturesOnceWithoutTrailingWork() {
        event(); clock.advance(1000)
        assertEquals(1, captured.size); assertEquals(0, clock.pendingCount)
    }
    @Test fun burstCoalescesIntoOneTrailingCaptureUsingLatestMetadata() {
        event()
        for (i in 1..299) { clock.advance(i.toLong()); event() }
        assertEquals(1, captured.size); assertEquals(1, clock.pendingCount)
        clock.advance(300)
        assertEquals(2, captured.size); assertEquals(0, clock.pendingCount)
        clock.advance(1000); assertEquals(2, captured.size)
    }
    @Test fun continuousBurstsStayBoundedAndCaptureFinalState() {
        event()
        for (i in 1..950) { clock.advance(i.toLong()); event(); assertTrue(clock.pendingCount <= 1) }
        clock.advance(1200)
        assertEquals(5, captured.size); assertEquals(0, clock.pendingCount)
    }
    @Test fun stopCancelsPendingAndEvenDequeuedCallbackCannotDispatch() {
        event(); clock.advance(10); event()
        val dequeued = clock.tasks.single().action
        sessions.stop()
        assertEquals(0, clock.pendingCount)
        dequeued(); clock.advance(1000)
        assertEquals(1, captured.size); assertEquals(SnapshotRepositoryState(), sessions.repository.read())
    }
    @Test fun oldSessionWorkCannotDispatchIntoRestartedSamePackage() {
        event(); clock.advance(10); event()
        val old = clock.tasks.single().action
        active = sessions.start("org.example.target")
        old(); event(); clock.advance(1000)
        assertEquals(2, captured.size)
        assertEquals(active.sessionId, captured.last().session.sessionId)
    }
    @Test fun windowStateImmediatelyPreemptsPendingContent() {
        event(); clock.advance(10); event()
        clock.advance(20); event(SnapshotTrigger.WINDOW_STATE_CHANGED)
        assertEquals(2, captured.size); assertEquals(SnapshotTrigger.WINDOW_STATE_CHANGED, captured.last().trigger)
        assertEquals(0, clock.pendingCount)
        clock.advance(30); event(); clock.advance(319); assertEquals(2, captured.size)
        clock.advance(320); assertEquals(3, captured.size)
    }
    @Test fun foreignTransitionInvalidatesPendingRequest() {
        event(); clock.advance(10); event()
        sessions.packageMismatch(active, "android", SnapshotTrigger.WINDOW_STATE_CHANGED, 10)
        clock.advance(300)
        assertEquals(1, captured.size)
        assertEquals(CaptureStatus.PACKAGE_MISMATCH, sessions.repository.read().latestResult!!.status)
    }
    @Test fun closedCoalescerDoesNotCapture() {
        event(); clock.advance(10); event(); policy.close(); event(); clock.advance(1000)
        assertEquals(1, captured.size); assertEquals(0, clock.pendingCount)
    }
    @Test fun engineRejectsDispatchedOldRequestAfterSessionChanges() {
        event()
        val request = captured.single()
        sessions.start("org.example.target")
        val result = AccessibilitySnapshotEngine(sessions).capture(request.session.targetPackage, request.trigger,
            expectedSession = request.session, expectedRevision = request.revision) { error("Old work must not read root") }
        assertEquals(CaptureStatus.SESSION_INACTIVE, result.status)
        assertEquals(SnapshotRepositoryState(), sessions.repository.read())
    }
}
