package com.echoflow.accessibility

import com.echoflow.recording.*
import org.junit.Assert.*
import org.junit.Test

class TeachingRelayGuardTest {
    private var time = 1_000L
    private val pkg = "example.target"
    private val session = AccessibilitySessionState.Active("session", pkg, 1)
    private val port = Port()
    private class Port : TeachingRelayPort {
        var removals = 0
        val callbacks = mutableListOf<(Boolean) -> Unit>()
        override fun removeOverlay(): Boolean { removals++; return true }
        override fun relay(token: String, gesture: PhysicalGesture, completed: (Boolean) -> Unit) {
            check(removals > 0); callbacks.add(completed)
        }
    }
    private fun snapshot(id: String = "before", selected: Boolean = false, at: Long = time,
        sid: String = session.sessionId, foreground: String = pkg): AccessibilitySnapshot {
        val n = UiNodeDescriptor("node", pkg, "Button", "$pkg:id/control", "Control", null,
            NodeBounds(30,30,200,100), true,true,false,false,false,true,listOf(0),
            supportedActions=listOf(16), selected=selected)
        val nodes = listOf(n)
        val m = SnapshotMetrics(1,1,1,1,1,true,false,emptyList(),SnapshotTrigger.MANUAL_REQUEST,at,1,1,0,1,0)
        return AccessibilitySnapshot(id,sid,at,pkg,foreground,"Window",SnapshotTrigger.MANUAL_REQUEST,
            nodes,nodes,ScreenSignature(pkg,"Window",listOf("$pkg:id/control"),emptyList()),m)
    }
    private fun gesture(duration: Long = 100, kind: GestureKind = GestureKind.TAP) =
        PhysicalGesture(listOf(TouchPoint(100f,60f,0),TouchPoint(100f,60f,duration)),kind)
    private fun teacher() = TeachingCoordinator(port,{time},{time}).also { it.start(session); it.snapshot(snapshot()) }
    private fun begin(t: TeachingCoordinator) { assertTrue(t.gesture(gesture(),snapshot())) }

    @Test fun guardCoversSettleAndAfterButCannotCoverInjection() {
        assertEquals(TeachingGuardMode.PROCESSING,teachingGuardMode(true,TeachingState.FORWARDING_GESTURE,false))
        assertEquals(TeachingGuardMode.INJECTION_GAP,teachingGuardMode(true,TeachingState.FORWARDING_GESTURE,true))
        assertEquals(TeachingGuardMode.PROCESSING,teachingGuardMode(true,TeachingState.WAITING_AFTER,false))
        assertEquals(TeachingGuardMode.NONE,teachingGuardMode(false,TeachingState.WAITING_AFTER,false))
        assertEquals(TeachingGuardMode.NONE,teachingGuardMode(true,TeachingState.ARMING,false))
    }
    @Test fun followUpGesturesCannotBecomeActionsWhilePending() {
        val t=teacher(); begin(t)
        assertFalse(t.gesture(gesture(),snapshot()))
        port.callbacks.single()(true)
        assertEquals(TeachingState.WAITING_AFTER,t.state)
        assertFalse(t.gesture(gesture(),snapshot()))
        assertEquals(1,port.callbacks.size); assertEquals(0,t.count)
    }
    @Test fun transportFailureRestoresReadyWithoutRetryingOrAborting() {
        val t=teacher(); begin(t); port.callbacks.single()(false)
        assertTrue(t.active); assertEquals(TeachingState.WAITING_DIRECT_RETRY,t.state); assertEquals(0,t.count)
        assertEquals("Direct retry — tap the intended control until it responds.",t.message)
        assertEquals(1,port.callbacks.size)
        time+=4_000; t.snapshot(snapshot("direct-timeout")); assertEquals(TeachingState.ARMING,t.state)
        begin(t); assertEquals(2,port.callbacks.size)
    }
    @Test fun unchangedAfterTimesOutAtThreeSecondsAndKeepsOnlyReviewEvidence() {
        val t=teacher(); begin(t); port.callbacks.single()(true)
        time+=2_999; t.snapshot(snapshot("unchanged")); assertEquals(TeachingState.WAITING_AFTER,t.state)
        time++; t.snapshot(snapshot("timeout")); assertEquals(TeachingState.WAITING_DIRECT_RETRY,t.state)
        assertEquals(0,t.count); time+=4_000; t.snapshot(snapshot("direct-timeout")); assertEquals(TeachingState.ARMING,t.state)
        assertTrue(t.active); assertEquals(1,t.count)
        time++; t.snapshot(snapshot("late",true)); assertEquals(1,t.count)
        t.prepareReview(); assertEquals(TeachingState.REVIEWING,t.state)
        assertEquals(1,t.effectReviews().size)
        assertEquals(1,port.callbacks.size)
    }
    @Test fun missingCallbackAlsoTimesOutWithoutAutomaticInjection() {
        val t=teacher(); begin(t); time+=3_000; t.snapshot(snapshot("timeout"))
        assertEquals(TeachingState.ARMING,t.state); assertTrue(t.active); assertEquals(0,t.count)
        assertEquals(1,port.callbacks.size)
    }
    @Test fun callbackAtDeadlineCannotRecordOrEnterWaitingAfter() {
        val t=teacher(); begin(t); time+=3_000; port.callbacks.single()(true)
        assertEquals(TeachingState.ARMING,t.state); assertEquals(0,t.count)
    }
    @Test fun staleCallbackCannotCompleteANewerAttemptWithSameToken() {
        val t=teacher(); begin(t); val old=port.callbacks.single(); val token=t.token
        time+=3_000; t.snapshot(snapshot("timeout")); begin(t)
        old(true); assertEquals(token,t.token); assertEquals(TeachingState.FORWARDING_GESTURE,t.state)
        port.callbacks.last()(true); time++; t.snapshot(snapshot("after",true))
        assertEquals(1,t.count); assertEquals(TeachingState.ARMING,t.state); assertEquals("Ready",t.message)
    }
    @Test fun capturesBeforeOrAtCompletionCannotVerifyEvenWithNewIds() {
        val t=teacher(); begin(t); val oldAt=time; time+=80; port.callbacks.single()(true)
        t.snapshot(snapshot("old",true,oldAt)); assertEquals(0,t.count)
        t.snapshot(snapshot("same-ms",true)); assertEquals(0,t.count)
        time++; t.snapshot(snapshot("fresh",true)); assertEquals(1,t.count)
    }
    @Test fun futureCaptureCannotVerify() {
        val t=teacher(); begin(t); port.callbacks.single()(true)
        t.snapshot(snapshot("future",true,time+100)); assertEquals(1,t.count)
        t.prepareReview(); assertEquals(1,t.effectReviews().size)
    }
    @Test fun preCompletionObservedChangeIsNotReusedAsCompletionEvidence() {
        val t=teacher(); begin(t); time+=80
        t.snapshot(snapshot("pre-completion",true)); port.callbacks.single()(true)
        time++; t.snapshot(snapshot("same-effect",true)); assertEquals(0,t.count)
        time++; t.snapshot(snapshot("new-effect",false)); assertEquals(1,t.count)
    }
    @Test fun settleBaselineExcludesChangesAlreadyPresentBeforeDispatch() {
        val t=teacher(); begin(t); time+=80
        assertTrue(t.relayDispatching(t.token!!,snapshot("settled",true)))
        port.callbacks.single()(true); time++; t.snapshot(snapshot("same-state",true)); assertEquals(0,t.count)
    }
    @Test fun invalidSessionOrTokenCannotPrepareDispatch() {
        val t=teacher(); begin(t)
        assertFalse(t.relayDispatching("stale",snapshot()))
        assertFalse(t.relayDispatching(t.token!!,snapshot(sid="different")))
        time+=3_000; assertFalse(t.relayDispatching(t.token!!,snapshot()))
    }
    @Test fun foreignAppRemovesGuardAndInvalidatesPendingCallback() {
        val t=teacher(); begin(t); val callback=port.callbacks.single(); val removals=port.removals
        t.snapshot(snapshot(foreground="example.other")); callback(true)
        assertEquals(TeachingState.PAUSED_FOREIGN_APP,t.state); assertTrue(port.removals>removals)
        time++; t.snapshot(snapshot("return",true)); assertEquals(0,t.count)
    }
    @Test fun stoppedSessionCannotReceiveOldCompletion() {
        val t=teacher(); begin(t); val old=port.callbacks.single(); t.stop(); t.start(session.copy(sessionId="new"))
        old(true); assertEquals(TeachingState.WAITING_FOR_TARGET,t.state); assertEquals(0,t.count)
    }
    @Test fun pendingReviewDoesNotRemoveProcessingGuard() {
        val t=teacher(); begin(t); val removals=port.removals
        assertThrows(IllegalStateException::class.java) { t.prepareReview() }
        assertEquals(removals,port.removals)
    }
    @Test fun failedLaterAttemptPreservesPreviouslyVerifiedAction() {
        val t=teacher(); begin(t); port.callbacks.single()(true); time++; t.snapshot(snapshot("verified",true))
        assertEquals(1,t.count); begin(t); port.callbacks.last()(false)
        time+=4_000; t.snapshot(snapshot("direct-timeout"))
        assertEquals(2,t.count); assertTrue(t.active); t.prepareReview(); assertEquals(1,t.effectReviews().size)
    }
    @Test fun tapsNormalizeWhileLongPressAndSwipeKeepBoundedDurationAndPath() {
        for (duration in listOf(20L,100L,499L)) assertEquals(60L,TeachingRelayTiming.strokeDuration(gesture(duration)))
        for (duration in listOf(500L,2_000L)) assertEquals(duration,TeachingRelayTiming.strokeDuration(gesture(duration,GestureKind.LONG_PRESS)))
        val swipe=PhysicalGesture(listOf(TouchPoint(100f,400f,0),TouchPoint(100f,250f,100),TouchPoint(100f,100f,350)),GestureKind.UP)
        val original=swipe.points.toList()
        assertEquals(350L,TeachingRelayTiming.strokeDuration(swipe)); assertEquals(original,swipe.points)
        assertThrows(IllegalArgumentException::class.java) { TeachingRelayTiming.strokeDuration(gesture(2_001,GestureKind.UP)) }
        assertThrows(IllegalArgumentException::class.java) { TeachingRelayTiming.strokeDuration(gesture(499,GestureKind.LONG_PRESS)) }
    }
    private class Scheduler : CaptureScheduler {
        var time=0L
        data class Task(val at: Long,val work:()->Unit,var cancelled:Boolean=false)
        val tasks=mutableListOf<Task>()
        override fun schedule(delayMs: Long, task: () -> Unit): ScheduledCapture {
            val entry=Task(time+delayMs,task); tasks.add(entry); return ScheduledCapture { entry.cancelled=true }
        }
        fun advance(ms: Long) { time+=ms; val due=tasks.filter { it.at<=time }; tasks.removeAll(due.toSet()); due.filterNot { it.cancelled }.forEach { it.work() } }
    }
    @Test fun dispatchDelayIsEightyMillisecondsAndNeverInline() {
        val scheduler=Scheduler(); val delay=TeachingRelayDelay(scheduler); var dispatched=0
        delay.schedule { dispatched++ }; assertEquals(0,dispatched)
        scheduler.advance(79); assertEquals(0,dispatched)
        scheduler.advance(1); assertEquals(1,dispatched)
        scheduler.advance(1_000); assertEquals(1,dispatched)
    }
    @Test fun cancellationSuppressesEvenDequeuedOldSettleTask() {
        val scheduler=Scheduler(); val delay=TeachingRelayDelay(scheduler); var dispatched=0
        delay.schedule { dispatched++ }; val old=scheduler.tasks.single().work
        delay.cancel(); old(); scheduler.advance(80); assertEquals(0,dispatched)
    }
    @Test fun replacementInvalidatesPriorSettleGeneration() {
        val scheduler=Scheduler(); val delay=TeachingRelayDelay(scheduler); var dispatched=0
        delay.schedule { dispatched+=100 }; val old=scheduler.tasks.single().work
        scheduler.advance(40); delay.schedule { dispatched++ }; old()
        scheduler.advance(79); assertEquals(0,dispatched)
        scheduler.advance(1); assertEquals(1,dispatched)
    }
}
