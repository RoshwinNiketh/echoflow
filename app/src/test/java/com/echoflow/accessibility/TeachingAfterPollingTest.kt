package com.echoflow.accessibility

import com.echoflow.recording.*
import org.junit.Assert.*
import org.junit.Test

class TeachingAfterPollingTest {
    private class Harness {
        var time = 1_000L
        val pkg = "example.target"
        val session = AccessibilitySessionState.Active("session",pkg,1)
        val diagnostics = ObservationDiagnostics()
        val callbacks = mutableListOf<(Boolean)->Unit>()
        var captures = 0
        var currentSession = true
        var read: () -> AccessibilitySnapshot? = { screen() }
        data class Task(val at: Long, val run: () -> Unit, var cancelled: Boolean = false)
        val tasks = mutableListOf<Task>()
        val scheduler = CaptureScheduler { delay, task ->
            val entry = Task(time+delay,task); tasks.add(entry)
            ScheduledCapture { entry.cancelled=true }
        }
        lateinit var poller: TeachingAfterPoller
        val port = object : TeachingRelayPort {
            override fun removeOverlay(): Boolean { poller.cancel(); return true }
            override fun relay(token: String, gesture: PhysicalGesture, completed: (Boolean)->Unit) { callbacks.add(completed) }
        }
        val teacher = TeachingCoordinator(port,{time},{time},diagnostics)
        init {
            poller = TeachingAfterPoller(scheduler,::request,teacher::pendingSnapshotRemainingMs,{ request ->
                if (!currentSession) teacher.stop() else {
                    captures++
                    teacher.pendingSnapshot(request.token,request.generation,request.session,read(),false)
                }
            }, { poller.arm() })
        }
        fun request(): TeachingPollRequest? {
            val token = teacher.token ?: return null
            val session = teacher.session ?: return null
            return teacher.pendingSnapshotGeneration(token)?.let { TeachingPollRequest(token,it,session) }
        }
        fun node() = UiNodeDescriptor("entry",pkg,"Button","$pkg:id/entry","Ordinary label",null,
            NodeBounds(30,30,200,100),true,true,false,false,false,true,listOf(0),supportedActions=listOf(16))
        fun editor() = node().copy(nodeId="editor",className="EditText",viewIdResourceName="$pkg:id/editor",
            bounds=NodeBounds(20,250,400,350),childIndexPath=listOf(2),editable=true,focused=true,
            clickable=false,supportedActions=emptyList())
        fun screen(nodes: List<UiNodeDescriptor> = listOf(node()), at: Long = time, sid: String = session.sessionId,
            foreground: String = pkg, target: String = pkg, reason: IncompleteReason? = null): AccessibilitySnapshot {
            val metrics = SnapshotMetrics(1,nodes.size,nodes.size,nodes.size,1,true,reason != null,listOfNotNull(reason),
                SnapshotTrigger.MANUAL_REQUEST,at,nodes.size,nodes.size,0,nodes.size,0)
            return AccessibilitySnapshot("snapshot-$at",sid,at,target,foreground,"Window",SnapshotTrigger.MANUAL_REQUEST,
                nodes,nodes,ScreenSignature(pkg,"Window",nodes.mapNotNull { it.viewIdResourceName },emptyList()),metrics)
        }
        fun begin(complete: Boolean = true): Long {
            teacher.start(session); teacher.snapshot(screen())
            assertTrue(teacher.gesture(PhysicalGesture(listOf(TouchPoint(100f,60f,0),TouchPoint(100f,60f,100)),GestureKind.TAP),screen()))
            time+=80; assertTrue(teacher.relayDispatching(teacher.token!!,screen()))
            val generation = teacher.transportStarted(teacher.token!!,TeachingTransport.GESTURE)!!
            teacher.transportAccepted(teacher.token!!,generation,true)
            if (complete) { teacher.transportCallbackObserved(teacher.token!!,generation); callbacks.last()(true) }
            poller.arm(); return generation
        }
        fun next() {
            val task = tasks.first { !it.cancelled }
            tasks.remove(task); time = task.at; task.run()
        }
        fun pending() = tasks.filterNot { it.cancelled }
    }
    @Test fun noEventAfterNavigationPollVerifiesStableScreenAndCancels() {
        val h=Harness(); h.begin(); h.read={ h.screen(listOf(h.editor())) }; h.next()
        assertEquals(1,h.teacher.count); assertEquals(1,h.captures)
        assertEquals(TeachingState.ARMING,h.teacher.state); assertEquals("Ready",h.teacher.message)
        assertEquals(TeachingTransportResult.VERIFIED,h.diagnostics.teachingTransport.lastTeachingTransportResult)
        assertEquals(TeachingVerification.EDITABLE_FOCUSED,h.diagnostics.teachingTransport.lastTeachingVerification)
        assertTrue(h.pending().isEmpty())
    }
    @Test fun unchangedPollsContinueUntilLaterNavigation() {
        val h=Harness(); h.begin()
        repeat(4) { h.next(); assertEquals(0,h.teacher.count); assertEquals(TeachingState.WAITING_AFTER,h.teacher.state) }
        h.read={ h.screen(listOf(h.editor())) }; h.next()
        assertEquals(1,h.teacher.count); assertEquals(5,h.captures)
    }
    @Test fun pollIntervalIsEightyMsAndRepeatedArmDoesNotDelayIt() {
        val h=Harness(); h.begin(); val due=h.pending().single().at
        assertEquals(h.time+80,due)
        h.time+=20; repeat(3) { h.poller.arm() }
        assertEquals(due,h.pending().single().at); h.next()
        assertEquals(h.time+80,h.pending().single().at)
    }
    @Test fun unrelatedChurnAcrossPollsCannotVerify() {
        val h=Harness(); h.begin()
        h.read={ h.screen(listOf(h.node().copy(text="Feed ${h.time}"),h.node().copy(nodeId="extra",
            viewIdResourceName="${h.pkg}:id/extra",bounds=NodeBounds(20,250,400,350),childIndexPath=listOf(2)))) }
        repeat(10) { h.next(); assertEquals(0,h.teacher.count) }
        assertEquals(TeachingState.WAITING_AFTER,h.teacher.state)
    }
    @Test fun normalDeadlineIsThreeSecondsFromAttemptStartThenRequiresEffectReview() {
        val h=Harness(); h.begin()
        while(h.teacher.state == TeachingState.WAITING_AFTER) h.next()
        assertEquals(4_000L,h.time); assertEquals(0,h.teacher.count)
        assertEquals(TeachingState.WAITING_DIRECT_RETRY,h.teacher.state)
        while(h.teacher.state == TeachingState.WAITING_DIRECT_RETRY) h.next()
        assertEquals(8_000L,h.time); assertEquals(1,h.teacher.count)
        assertEquals(TeachingTransportResult.RETRY,h.diagnostics.teachingTransport.lastTeachingTransportResult)
        assertEquals(TeachingState.ARMING,h.teacher.state); assertTrue(h.pending().isEmpty())
        assertTrue(h.teacher.message.startsWith("Effect not verified automatically"))
        h.teacher.prepareReview(); assertEquals(1,h.teacher.effectReviews().size)
    }
    @Test fun navigationAtDeadlineCannotBeAutomaticallyVerified() {
        val h=Harness(); h.begin()
        while(h.pending().single().at < 4_000) h.next()
        h.read={ h.screen(listOf(h.editor())) }; h.next()
        assertEquals(0,h.teacher.count); assertEquals(TeachingState.WAITING_DIRECT_RETRY,h.teacher.state)
        assertEquals(TeachingTransportResult.RETRY,h.diagnostics.teachingTransport.lastTeachingTransportResult)
        h.teacher.prepareReview(); assertEquals(1,h.teacher.effectReviews().size)
    }
    @Test fun staleDequeuedPollCannotCaptureAfterCancellation() {
        val h=Harness(); h.begin(); val old=h.pending().single()
        h.teacher.stop(); h.time=old.at; old.run()
        assertEquals(0,h.captures); assertEquals(0,h.teacher.count); assertTrue(h.pending().isEmpty())
    }
    @Test fun staleGenerationCannotFeedNewAttemptWithSameSession() {
        val h=Harness(); h.begin(); val old=h.request()!!
        h.teacher.stop(); h.time++; h.begin(); h.time++
        h.teacher.pendingSnapshot(old.token,old.generation,old.session,h.screen(listOf(h.editor())),false)
        assertEquals(0,h.teacher.count); assertEquals(TeachingState.WAITING_AFTER,h.teacher.state)
    }
    @Test fun wrongGenerationAndExpectedSessionAreIgnoredWithoutRecording() {
        val h=Harness(); h.begin(); val request=h.request()!!; h.time++
        h.teacher.pendingSnapshot(request.token,request.generation+1,request.session,h.screen(listOf(h.editor())),false)
        h.teacher.pendingSnapshot(request.token,request.generation,request.session.copy(sessionId="other"),h.screen(listOf(h.editor())),false)
        assertEquals(0,h.teacher.count); assertEquals(TeachingState.WAITING_AFTER,h.teacher.state)
    }
    @Test fun eventAndDequeuedPollVerifyOnlyOnce() {
        val h=Harness(); h.begin(); val queued=h.pending().single(); h.time++
        h.teacher.snapshot(h.screen(listOf(h.editor())),false)
        assertEquals(1,h.teacher.count)
        h.time=queued.at; queued.run(); assertEquals(1,h.teacher.count); assertEquals(0,h.captures)
    }
    @Test fun pollThenDuplicateEventRecordsOnlyOnce() {
        val h=Harness(); h.begin(); h.read={ h.screen(listOf(h.editor())) }; h.next()
        h.time++; h.teacher.snapshot(h.screen(listOf(h.editor())),false); h.callbacks.single()(true)
        assertEquals(1,h.teacher.count); assertTrue(h.pending().isEmpty())
    }
    @Test fun foreignPackageSessionAndTargetSnapshotsCancelPolling() {
        for (kind in 0..2) {
            val h=Harness(); h.begin(); h.read={ when(kind) {
                0 -> h.screen(foreground="foreign")
                1 -> h.screen(sid="other")
                else -> h.screen(target="foreign")
            } }; h.next()
            assertEquals(1,h.teacher.count); assertEquals(TeachingState.PAUSED_FOREIGN_APP,h.teacher.state)
            assertTrue(h.pending().isEmpty())
            h.teacher.prepareReview(); assertEquals(1,h.teacher.effectReviews().size)
        }
    }
    @Test fun safetyHandoffAndBlockCancelPolling() {
        for (sensitive in listOf(true,false)) {
            val h=Harness(); h.begin()
            h.read={ if(sensitive) h.screen(listOf(h.editor().copy(password=true))) else h.screen(at=h.time-1_501) }
            h.next(); assertEquals(1,h.teacher.count)
            assertEquals(TeachingState.WAITING_FOR_TARGET,h.teacher.state); assertTrue(h.pending().isEmpty())
            h.teacher.prepareReview(); assertEquals(1,h.teacher.effectReviews().size)
        }
    }
    @Test fun missingAndIncompleteSnapshotsKeepPollingThenUsableStateVerifies() {
        for (missing in listOf(true,false)) {
            val h=Harness(); h.begin(); h.read={ if(missing) null else h.screen(reason=IncompleteReason.NODE_UNAVAILABLE) }
            repeat(5) { h.next(); assertEquals(0,h.teacher.count); assertEquals(TeachingState.WAITING_AFTER,h.teacher.state) }
            assertEquals(1,h.pending().size); assertEquals(1,h.callbacks.size)
            h.read={ h.screen(listOf(h.editor())) }; h.next()
            assertEquals(1,h.teacher.count); assertEquals(TeachingState.ARMING,h.teacher.state); assertTrue(h.pending().isEmpty())
            assertEquals(TeachingTransportResult.VERIFIED,h.diagnostics.teachingTransport.lastTeachingTransportResult)
            h.teacher.prepareReview(); assertTrue(h.teacher.effectReviews().isEmpty())
        }
    }
    @Test fun missingSnapshotsForWholeAfterWindowStillReachReview() {
        val h=Harness(); h.begin(); h.read={ null }
        while (h.teacher.state==TeachingState.WAITING_AFTER) h.next()
        assertEquals(1,h.teacher.count); assertEquals(1,h.callbacks.size)
        h.teacher.prepareReview(); assertEquals(1,h.teacher.effectReviews().size)
    }
    @Test fun externalSessionInvalidationStopsAndCancelsBeforeCapture() {
        val h=Harness(); h.begin(); h.currentSession=false; h.next()
        assertEquals(0,h.captures); assertEquals(0,h.teacher.count)
        assertEquals(TeachingState.STOPPED,h.teacher.state); assertTrue(h.pending().isEmpty())
    }
    @Test fun preDispatchCaptureDeliveredByPollCannotVerify() {
        val h=Harness(); val old=h.screen(listOf(h.editor())); h.begin(); h.read={ old }; h.next()
        assertEquals(0,h.teacher.count); assertEquals(TeachingState.WAITING_AFTER,h.teacher.state)
    }
    @Test fun acceptedButIncompleteTransportDoesNotStartNormalAfterPolling() {
        val h=Harness(); h.begin(complete=false)
        assertTrue(h.pending().isEmpty()); assertEquals(0,h.captures)
        assertEquals(TeachingState.FORWARDING_GESTURE,h.teacher.state)
    }
    @Test fun samePollerRetainsDirectPhysicalRetryVerification() {
        val h=Harness(); h.begin(complete=false); h.callbacks.single()(false); h.poller.arm()
        assertEquals(TeachingState.WAITING_DIRECT_RETRY,h.teacher.state)
        h.read={ h.screen(listOf(h.editor())) }; h.next()
        assertEquals(1,h.teacher.count); assertTrue(h.pending().isEmpty())
        assertEquals(TeachingTransport.DIRECT_PHYSICAL_RETRY,h.diagnostics.teachingTransport.lastTeachingTransport)
    }
    @Test fun passThroughPollingStaysOneWindowPastThreeSecondsThenClosesImmediatelyOnEffect() {
        val h=Harness(); h.begin(complete=false); h.callbacks.single()(false); h.poller.arm()
        val notice=h.teacher.message
        repeat(40) {
            val due=h.pending().single().at
            repeat(3) { h.poller.arm() }
            assertEquals(due,h.pending().single().at)
            h.next(); assertEquals(TeachingState.WAITING_DIRECT_RETRY,h.teacher.state)
            assertEquals(notice,h.teacher.message); assertEquals(0,h.teacher.count)
            assertEquals(TeachingGuardMode.NONE,teachingGuardMode(h.teacher.active,h.teacher.state,false))
        }
        assertEquals(1,h.callbacks.size)
        h.read={ h.screen(listOf(h.editor())) }; h.next()
        assertEquals(1,h.teacher.count); assertEquals(TeachingState.ARMING,h.teacher.state)
        assertEquals("Ready",h.teacher.message); assertTrue(h.pending().isEmpty()); assertEquals(1,h.callbacks.size)
    }
    @Test fun passThroughPollingEndsAtFourSecondsWithoutAnyNewRelay() {
        val h=Harness(); h.begin(complete=false); h.callbacks.single()(false)
        val end=h.time+4_000; h.poller.arm()
        while(h.teacher.state == TeachingState.WAITING_DIRECT_RETRY) h.next()
        assertEquals(end,h.time); assertEquals(50,h.captures)
        assertEquals(1,h.teacher.count); assertTrue(h.pending().isEmpty()); assertEquals(1,h.callbacks.size)
        assertEquals(TeachingState.ARMING,h.teacher.state)
        assertTrue(h.teacher.message.startsWith("Effect not verified automatically"))
        h.teacher.prepareReview(); assertEquals(1,h.teacher.effectReviews().size)
    }
}
