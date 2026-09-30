package com.echoflow.accessibility

import com.echoflow.recording.*
import org.junit.Assert.*
import org.junit.Test

class TeachingDirectRetryTest {
    private var time=1_000L
    private val pkg="example.target"
    private val session=AccessibilitySessionState.Active("session",pkg,1)
    private val diagnostics=ObservationDiagnostics()
    private class Port:TeachingRelayPort {
        val callbacks=mutableListOf<(Boolean)->Unit>()
        var removals=0
        override fun removeOverlay():Boolean { removals++; return true }
        override fun relay(token:String,gesture:PhysicalGesture,completed:(Boolean)->Unit) { callbacks.add(completed) }
    }
    private val port=Port()
    private val teacher=TeachingCoordinator(port,{time},{time},diagnostics)
    private fun node(id:String="control",path:List<Int> = listOf(0))=UiNodeDescriptor(id,pkg,"Button","$pkg:id/$id",
        "Control",null,NodeBounds(30,30,200,100),true,true,false,false,false,true,path,selected=false,supportedActions=listOf(16))
    private fun snapshot(id:String="before",nodes:List<UiNodeDescriptor> = listOf(node()),at:Long=time,foreground:String=pkg,
        sid:String=session.sessionId):AccessibilitySnapshot {
        val m=SnapshotMetrics(1,nodes.size,nodes.size,nodes.size,1,true,false,emptyList(),SnapshotTrigger.MANUAL_REQUEST,at,nodes.size,nodes.size,0,nodes.size,0)
        return AccessibilitySnapshot(id,sid,at,pkg,foreground,"Window",SnapshotTrigger.MANUAL_REQUEST,nodes,nodes,
            ScreenSignature(pkg,"Window",nodes.mapNotNull { it.viewIdResourceName },emptyList()),m)
    }
    private fun search()=snapshot("search",listOf(node(),node("input",listOf(0,0)).copy(className="EditText",editable=true,
        focused=true,clickable=false,bounds=NodeBounds(40,40,180,90))))
    private val tap=PhysicalGesture(listOf(TouchPoint(100f,60f,0),TouchPoint(100f,60f,100)),GestureKind.TAP)
    private fun begin() {
        if (!teacher.active) { teacher.start(session); teacher.snapshot(snapshot()) }
        assertTrue(teacher.gesture(tap,snapshot())); time+=80
    }
    private fun fail():Long {
        begin(); port.callbacks.last()(false)
        assertEquals(TeachingState.WAITING_DIRECT_RETRY,teacher.state)
        return teacher.directRetryGeneration(teacher.token!!)!!
    }
    private fun poll(generation:Long,after:AccessibilitySnapshot,ime:Boolean=false) = teacher.directRetrySnapshot(teacher.token!!,generation,after,ime)
    @Test fun rejectedTapRemovesGuardAndEntersExplicitDirectRetryWithZeroActions() {
        val generation=fail()
        assertEquals(0,teacher.count); assertTrue(port.removals>=2); assertNotNull(generation)
        assertEquals("Direct retry — tap the intended control until it responds.",teacher.message)
        assertEquals(TeachingTransport.DIRECT_PHYSICAL_RETRY,diagnostics.teachingTransport.lastTeachingTransport)
        assertEquals(1,port.callbacks.size)
        assertFalse(teacher.gesture(tap,snapshot()))
        assertEquals(TeachingGuardMode.NONE,teachingGuardMode(true,teacher.state,false))
    }
    @Test fun freshSearchActivationRecordsOriginalIntentOnceAndReturnsReady() {
        val generation=fail(); time+=80; poll(generation,search(),true)
        assertEquals(1,teacher.count); assertEquals(TeachingState.ARMING,teacher.state); assertEquals("Ready",teacher.message)
        assertEquals(TeachingTransport.DIRECT_PHYSICAL_RETRY,diagnostics.teachingTransport.lastTeachingTransport)
        assertEquals(TeachingTransportResult.VERIFIED,diagnostics.teachingTransport.lastTeachingTransportResult)
        assertEquals(TeachingVerification.IME_ACTIVATED,diagnostics.teachingTransport.lastTeachingVerification)
        assertEquals(1,port.callbacks.size)
        time++; teacher.snapshot(search(),true); port.callbacks.single()(true)
        assertEquals(1,teacher.count)
    }
    @Test fun unrelatedChurnCannotVerifyDirectRetry() {
        val generation=fail(); repeat(20) { time+=80; poll(generation,snapshot("churn-$it",listOf(node().copy(text="Feed $it"),node("extra",listOf(1))))) }
        assertEquals(0,teacher.count); assertEquals(TeachingState.WAITING_DIRECT_RETRY,teacher.state)
        assertEquals(1,port.callbacks.size)
    }
    @Test fun directDeadlineIsFourSecondsAndFailureNoticePersists() {
        val generation=fail(); time+=3_999; poll(generation,snapshot("waiting")); assertEquals(TeachingState.WAITING_DIRECT_RETRY,teacher.state)
        time++; poll(generation,search(),true)
        assertEquals(1,teacher.count); assertEquals(TeachingState.ARMING,teacher.state); assertTrue(teacher.active)
        assertEquals("Effect not verified automatically — confirm this step during review.",teacher.message)
        time++; teacher.snapshot(snapshot("refresh")); assertTrue(teacher.message.startsWith("Effect not verified automatically"))
        teacher.prepareReview()
    }
    @Test fun foreignPackageAndSessionMismatchCancelDirectRetry() {
        val generation=fail(); time+=80; poll(generation,snapshot(foreground="example.other"))
        assertEquals(0,teacher.count); assertEquals(TeachingState.PAUSED_FOREIGN_APP,teacher.state)
        assertNull(teacher.directRetryGeneration(teacher.token!!))
        time++; teacher.snapshot(search(),true); assertEquals(0,teacher.count)
        teacher.stop(); val next=fail(); time+=80; poll(next,snapshot(sid="foreign-session"))
        assertEquals(0,teacher.count); assertEquals(TeachingState.PAUSED_FOREIGN_APP,teacher.state)
    }
    @Test fun handoffAndBlockCancelBeforeAttribution() {
        for (unsafe in listOf(node().copy(text="Payment",selected=true),node().copy(password=true,editable=true,focused=true),node().copy(packageName="example.other"))) {
            if (teacher.active) teacher.stop()
            val generation=fail(); time+=80; poll(generation,snapshot("unsafe",listOf(unsafe)))
            assertEquals(0,teacher.count); assertEquals(TeachingState.WAITING_FOR_TARGET,teacher.state)
            assertNull(teacher.directRetryGeneration(teacher.token!!))
        }
    }
    @Test fun oldRetryGenerationCannotRecordLaterIntent() {
        val old=fail(); val token=teacher.token!!; time+=4_000; poll(old,snapshot("timeout"))
        val next=fail(); assertNotEquals(old,next); time+=80
        teacher.directRetrySnapshot(token,old,search(),true); assertEquals(1,teacher.count)
        poll(next,search(),true); assertEquals(2,teacher.count)
    }
    @Test fun preRetryCaptureCannotRecordEvenWithNewObservation() {
        val old=search(); val generation=fail(); time+=80; poll(generation,old,true)
        assertEquals(0,teacher.count)
    }
    @Test fun verifiedEarlierStepsSurviveDirectFailureAndSuccess() {
        begin(); port.callbacks.last()(true); time++; teacher.snapshot(snapshot("verified",listOf(node().copy(selected=true))))
        assertEquals(1,teacher.count)
        val failed=fail(); time+=4_000; poll(failed,snapshot("timeout")); assertEquals(2,teacher.count)
        val next=fail(); time+=80; poll(next,search(),true); assertEquals(3,teacher.count)
        assertEquals(3,port.callbacks.size)
    }
    @Test fun ordinarySuccessfulRelayNeverEntersDirectRetry() {
        begin(); port.callbacks.last()(true); time++; teacher.snapshot(search(),true)
        assertEquals(1,teacher.count); assertEquals(TeachingState.ARMING,teacher.state)
        assertNull(teacher.directRetryGeneration(teacher.token!!)); assertEquals(1,port.callbacks.size)
        assertNotEquals(TeachingTransport.DIRECT_PHYSICAL_RETRY,diagnostics.teachingTransport.lastTeachingTransport)
    }
    @Test fun completedUnverifiedTapIsRetainedForExplicitEffectReview() {
        begin(); port.callbacks.last()(true); time+=3_000; teacher.snapshot(snapshot("timeout"))
        assertEquals(TeachingState.WAITING_DIRECT_RETRY,teacher.state); assertEquals(0,teacher.count)
        time+=4_000; teacher.snapshot(snapshot("direct-timeout"))
        assertEquals(TeachingState.ARMING,teacher.state); assertNull(teacher.directRetryGeneration(teacher.token!!))
        assertEquals(1,teacher.count); assertEquals(1,port.callbacks.size)
        teacher.prepareReview(); assertEquals(1,teacher.effectReviews().size)
    }
    @Test fun longPressFailureAndMissingCallbackKeepExistingRecovery() {
        teacher.start(session); teacher.snapshot(snapshot())
        assertTrue(teacher.gesture(tap.copy(kind=GestureKind.LONG_PRESS),snapshot())); port.callbacks.last()(false)
        assertEquals(TeachingState.ARMING,teacher.state); assertNull(teacher.directRetryGeneration(teacher.token!!))
        begin(); time+=3_000; teacher.snapshot(snapshot("missing-callback"))
        assertEquals(TeachingState.ARMING,teacher.state); assertNull(teacher.directRetryGeneration(teacher.token!!))
    }
    @Test fun originalBaselineAndCandidatesSurviveChangedSettleContext() {
        begin()
        assertTrue(teacher.relayDispatching(teacher.token!!,snapshot("settle",listOf(node().copy(selected=true)))))
        port.callbacks.last()(false); val generation=teacher.directRetryGeneration(teacher.token!!)!!
        time+=80; poll(generation,snapshot("direct",listOf(node().copy(selected=true))))
        assertEquals(1,teacher.count)
    }
    @Test fun stopClearsDirectRetryAndIgnoresQueuedPoll() {
        val generation=fail(); val token=teacher.token!!; teacher.stop(); time+=80
        teacher.directRetrySnapshot(token,generation,search(),true)
        assertEquals(TeachingState.STOPPED,teacher.state); assertEquals(0,teacher.count)
    }
    @Test fun severalPhysicalResponsesDuringOnePassThroughWindowRecordOnlyOneIntent() {
        val generation=fail(); val notice=teacher.message; val removals=port.removals
        // The service does not receive raw pass-through touches. Poll observations model ineffective
        // physical attempts followed by the one attributable response; none start another relay.
        repeat(40) { i ->
            time+=80; poll(generation,snapshot("physical-attempt-$i"))
            assertEquals(TeachingState.WAITING_DIRECT_RETRY,teacher.state); assertEquals(notice,teacher.message)
            assertFalse(teacher.gesture(tap,snapshot()))
            assertEquals(removals,port.removals); assertEquals(1,port.callbacks.size); assertEquals(0,teacher.count)
            assertEquals(TeachingGuardMode.NONE,teachingGuardMode(teacher.active,teacher.state,false))
        }
        time+=80; poll(generation,search())
        assertEquals(1,teacher.count); assertEquals(TeachingState.ARMING,teacher.state); assertEquals("Ready",teacher.message)
        assertNull(teacher.directRetryGeneration(teacher.token!!)); assertTrue(port.removals>removals)
        repeat(3) { time++; poll(generation,search()); port.callbacks.single()(true) }
        assertEquals(1,teacher.count); assertEquals(1,port.callbacks.size)
    }
    @Test fun originalCandidateMustActivateAndUnrelatedControlCannotSatisfyRetry() {
        val generation=fail(); val other=node("other",listOf(1)).copy(bounds=NodeBounds(30,200,200,300))
        repeat(40) { i ->
            time+=80; poll(generation,snapshot("unrelated-$i",listOf(node(),other.copy(selected=true,text="Feed $i"))))
            assertEquals(0,teacher.count); assertEquals(TeachingState.WAITING_DIRECT_RETRY,teacher.state)
        }
        assertEquals(1,port.callbacks.size)
    }
    @Test fun nextTeachingActionIsBlockedUntilRetryVerificationClosesWindow() {
        val generation=fail(); time+=3_500
        assertFalse(teacher.gesture(tap,snapshot())); assertEquals(1,port.callbacks.size)
        poll(generation,snapshot("applied",listOf(node().copy(selected=true))))
        assertEquals(TeachingState.ARMING,teacher.state); assertEquals(1,teacher.count)
        assertTrue(teacher.gesture(tap,snapshot())); assertEquals(2,port.callbacks.size)
    }
    @Test fun windowDeadlineDoesNotSlideWhenUnchangedSnapshotsArrive() {
        val generation=fail(); val end=time+4_000
        repeat(49) { i -> time+=80; poll(generation,snapshot("unchanged-$i")) }
        assertEquals(80L,teacher.pendingSnapshotRemainingMs()); assertEquals(TeachingState.WAITING_DIRECT_RETRY,teacher.state)
        time=end; poll(generation,snapshot("timeout"))
        assertEquals(1,teacher.count); assertEquals(TeachingState.ARMING,teacher.state); assertEquals(1,port.callbacks.size)
        assertNull(teacher.pendingSnapshotGeneration(teacher.token!!))
    }
    @Test fun matchingEffectJustBeforeFourSecondDeadlineStillVerifies() {
        val generation=fail(); time+=3_999; poll(generation,search())
        assertEquals(1,teacher.count); assertEquals(TeachingTransportResult.VERIFIED,diagnostics.teachingTransport.lastTeachingTransportResult)
    }
    private fun completedRetry(transport: TeachingTransport): Long {
        begin(); val token=teacher.token!!
        val attempt=teacher.transportStarted(token,transport)!!
        teacher.transportAccepted(token,attempt,true)
        teacher.transportCallbackObserved(token,attempt); port.callbacks.last()(true)
        time+=3_000; teacher.snapshot(snapshot("unverified"))
        assertEquals(TeachingState.WAITING_DIRECT_RETRY,teacher.state)
        assertEquals(TeachingTransport.DIRECT_PHYSICAL_RETRY,diagnostics.teachingTransport.lastTeachingTransport)
        assertEquals(0,teacher.count); assertEquals(4_000L,teacher.pendingSnapshotRemainingMs())
        assertFalse(teacher.gesture(tap,snapshot()))
        return teacher.directRetryGeneration(token)!!
    }
    @Test fun completedSemanticAndGestureTapCanVerifyDirectlyExactlyOnceWithoutAnotherRelay() {
        for (transport in listOf(TeachingTransport.ACTION_CLICK,TeachingTransport.GESTURE)) {
            teacher.stop(); val generation=completedRetry(transport); val relays=port.callbacks.size
            time+=3_999; poll(generation,search(),true)
            assertEquals(1,teacher.count); assertEquals(TeachingState.ARMING,teacher.state)
            assertEquals(TeachingTransportResult.VERIFIED,diagnostics.teachingTransport.lastTeachingTransportResult)
            port.callbacks.last()(true); time++; poll(generation,search(),true)
            assertEquals(1,teacher.count); assertEquals(relays,port.callbacks.size)
            teacher.prepareReview(); assertTrue(teacher.effectReviews().isEmpty())
        }
    }
    @Test fun completedTapDirectTimeoutRetainsOneReviewAndCannotRestartRetry() {
        val generation=completedRetry(TeachingTransport.ACTION_CLICK)
        time+=4_000; poll(generation,snapshot("direct-timeout"))
        repeat(3) { port.callbacks.last()(true); time++; poll(generation,search(),true); teacher.snapshot(snapshot()) }
        assertEquals(1,teacher.count); assertEquals(TeachingState.ARMING,teacher.state)
        assertNull(teacher.directRetryGeneration(teacher.token!!)); assertEquals(1,port.callbacks.size)
        teacher.prepareReview(); assertEquals(1,teacher.effectReviews().size)
    }
    @Test fun completedTapDirectBoundaryRetainsOriginalReviewWithoutVerifyingUnsafeAfter() {
        val generation=completedRetry(TeachingTransport.ACTION_CLICK)
        time++; poll(generation,snapshot(nodes=listOf(node().copy(text="Payment",selected=true))))
        assertEquals(TeachingState.WAITING_FOR_TARGET,teacher.state); assertEquals(1,teacher.count)
        assertNotEquals(TeachingTransportResult.VERIFIED,diagnostics.teachingTransport.lastTeachingTransportResult)
        teacher.prepareReview(); assertEquals(1,teacher.effectReviews().size)
    }
    @Test fun cancelledCompletedDirectRetryCannotRetainOrVerifyLater() {
        val generation=completedRetry(TeachingTransport.ACTION_CLICK); val token=teacher.token!!
        teacher.stop(); time+=4_000
        teacher.directRetrySnapshot(token,generation,search(),true); port.callbacks.last()(true)
        assertEquals(TeachingState.STOPPED,teacher.state); assertEquals(0,teacher.count)
    }
    @Test fun retryEntryAndWindowConfirmationAreDistinctAndTimeoutSurvivesReturnAndNextTap() {
        val generation=completedRetry(TeachingTransport.ACTION_CLICK)
        assertEquals(DirectRetryEnd.ACTIVE,diagnostics.directRetry.end)
        assertEquals(1,diagnostics.directRetry.entries); assertFalse(diagnostics.directRetry.zeroWindowsConfirmed)
        teacher.directRetryWindowsRemoved(); assertTrue(diagnostics.directRetry.zeroWindowsConfirmed)
        time+=4_000; poll(generation,snapshot("timeout"))
        assertEquals(DirectRetryEnd.TIMEOUT,diagnostics.directRetry.end)
        assertEquals(4_000L,diagnostics.directRetry.elapsedMs)
        assertEquals(TeachingReviewPath.DIRECT_TIMEOUT,diagnostics.directRetry.reviewPath)
        teacher.snapshot(null); time++; teacher.snapshot(snapshot()); begin()
        teacher.transportStarted(teacher.token!!,TeachingTransport.ACTION_CLICK)
        assertEquals(DirectRetryEnd.TIMEOUT,diagnostics.directRetry.end)
        assertEquals(1,diagnostics.directRetry.entries); assertTrue(diagnostics.directRetry.zeroWindowsConfirmed)
    }
    @Test fun everyDirectExitHasStickyReason() {
        for (reason in listOf(DirectRetryEnd.VERIFIED,DirectRetryEnd.PACKAGE_CHANGE,DirectRetryEnd.SAFETY_CANCEL,DirectRetryEnd.STATE_CANCEL)) {
            teacher.stop(); completedRetry(TeachingTransport.ACTION_CLICK); teacher.directRetryWindowsRemoved(); time+=80
            when(reason) {
                DirectRetryEnd.VERIFIED -> teacher.snapshot(search(),true)
                DirectRetryEnd.PACKAGE_CHANGE -> teacher.snapshot(snapshot(foreground="example.other"))
                DirectRetryEnd.SAFETY_CANCEL -> teacher.snapshot(snapshot(nodes=listOf(node().copy(text="Payment"))))
                else -> teacher.stop()
            }
            assertEquals(reason,diagnostics.directRetry.end); assertEquals(80L,diagnostics.directRetry.elapsedMs)
            teacher.snapshot(null); teacher.stop(); assertEquals(reason,diagnostics.directRetry.end)
        }
    }
    @Test fun missingCaptureWaitsAndDepartureBeforeDeadlineReportsReviewBypassWithoutInventingRetry() {
        begin(); teacher.transportStarted(teacher.token!!,TeachingTransport.ACTION_CLICK); port.callbacks.last()(true)
        time++; teacher.snapshot(null)
        assertEquals(0,teacher.count); assertEquals(TeachingState.WAITING_AFTER,teacher.state)
        assertEquals(TeachingReviewPath.NONE,diagnostics.directRetry.reviewPath)
        time++; teacher.snapshot(null,foregroundChanged=true)
        assertEquals(1,teacher.count); assertEquals(DirectRetryEnd.NOT_ENTERED,diagnostics.directRetry.end)
        assertEquals(0,diagnostics.directRetry.entries)
        assertEquals(TeachingReviewPath.PACKAGE_CHANGE,diagnostics.directRetry.reviewPath)
        assertEquals(TeachingTransport.ACTION_CLICK,diagnostics.teachingTransport.lastTeachingTransport)
    }
    @Test fun boundaryAndExplicitReviewBypassesAreNamedAndNewSessionResetsDiagnostic() {
        begin(); port.callbacks.last()(true); time++; teacher.prepareReview()
        assertEquals(TeachingReviewPath.EXPLICIT_REVIEW,diagnostics.directRetry.reviewPath)
        teacher.stop(); begin(); port.callbacks.last()(true); time++
        teacher.snapshot(snapshot(nodes=listOf(node().copy(text="Payment"))))
        assertEquals(TeachingReviewPath.SAFETY_CANCEL,diagnostics.directRetry.reviewPath)
        assertEquals(DirectRetryEnd.NOT_ENTERED,diagnostics.directRetry.end)
        teacher.stop(); teacher.start(session); assertEquals(DirectRetryDiagnostic(),diagnostics.directRetry)
    }
}
