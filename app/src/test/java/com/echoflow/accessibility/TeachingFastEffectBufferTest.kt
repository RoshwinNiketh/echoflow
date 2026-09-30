package com.echoflow.accessibility

import com.echoflow.recording.*
import org.junit.Assert.*
import org.junit.Test

class TeachingFastEffectBufferTest {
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
    private fun node(id:String="control",path:List<Int> = listOf(0)) = UiNodeDescriptor(id,pkg,"Button","$pkg:id/$id",
        "Control",null,NodeBounds(30,30,200,100),true,true,false,false,false,true,path,selected=false,supportedActions=listOf(16))
    private fun snapshot(id:String="before",nodes:List<UiNodeDescriptor> = listOf(node()),at:Long=time,
        foreground:String=pkg,reason:IncompleteReason?=null):AccessibilitySnapshot {
        val m=SnapshotMetrics(1,nodes.size,nodes.size,nodes.size,1,true,reason!=null,listOfNotNull(reason),SnapshotTrigger.MANUAL_REQUEST,
            at,nodes.size,nodes.size,0,nodes.size,0)
        return AccessibilitySnapshot(id,session.sessionId,at,pkg,foreground,"Window",SnapshotTrigger.MANUAL_REQUEST,nodes,nodes,
            ScreenSignature(pkg,"Window",nodes.mapNotNull { it.viewIdResourceName },emptyList()),m)
    }
    private fun search(id:String="search",at:Long=time)=snapshot(id,listOf(node(),node("input",listOf(0,0)).copy(
        className="EditText",editable=true,focused=true,clickable=false,bounds=NodeBounds(40,40,180,90))),at)
    private val tap=PhysicalGesture(listOf(TouchPoint(100f,60f,0),TouchPoint(100f,60f,100)),GestureKind.TAP)
    private fun begin(transport:TeachingTransport=TeachingTransport.GESTURE):Long {
        if (!teacher.active) { teacher.start(session); teacher.snapshot(snapshot()) }
        assertTrue(teacher.gesture(tap,snapshot()))
        time+=80; assertTrue(teacher.relayDispatching(teacher.token!!,snapshot("dispatch-before")))
        return teacher.transportStarted(teacher.token!!,transport)!!
    }
    private fun accepted(attempt:Long) = teacher.transportAccepted(teacher.token!!,attempt,true)
    private fun complete(attempt:Long) {
        teacher.transportCallbackObserved(teacher.token!!,attempt); port.callbacks.last()(true)
    }
    @Test fun preDispatchCaptureIsNeverEligibleEvenIfDeliveredLater() {
        val old=search(at=time); val attempt=begin(); accepted(attempt); time++
        teacher.snapshot(old,true); time++; complete(attempt)
        assertEquals(0,teacher.count); assertEquals(TeachingState.WAITING_AFTER,teacher.state)
    }
    @Test fun fastSearchIsBufferedWithoutRecordingThenCompletesWithoutAnotherEvent() {
        val attempt=begin(); accepted(attempt); time++; teacher.snapshot(search(),true)
        assertEquals(0,teacher.count); assertEquals(TeachingState.FORWARDING_GESTURE,teacher.state)
        assertEquals(TeachingTransportResult.ACCEPTED,diagnostics.teachingTransport.lastTeachingTransportResult)
        time++; complete(attempt)
        assertEquals(1,teacher.count); assertEquals(TeachingState.ARMING,teacher.state); assertEquals("Ready",teacher.message)
        assertEquals(TeachingTransportResult.VERIFIED,diagnostics.teachingTransport.lastTeachingTransportResult)
        assertEquals(TeachingVerification.IME_ACTIVATED,diagnostics.teachingTransport.lastTeachingVerification)
        assertTrue(diagnostics.teachingTransport.effectObservedBeforeCallback)
    }
    @Test fun focusedEditableWithoutImeAlsoVerifiesBufferedSearch() {
        val attempt=begin(); accepted(attempt); time++; teacher.snapshot(search(),false); time++; complete(attempt)
        assertEquals(1,teacher.count); assertEquals(TeachingVerification.EDITABLE_FOCUSED,diagnostics.teachingTransport.lastTeachingVerification)
    }
    @Test fun callbackBeforeEffectWaitsForLaterAttributableSnapshot() {
        val attempt=begin(); accepted(attempt); time++; complete(attempt)
        assertEquals(0,teacher.count); assertEquals(TeachingState.WAITING_AFTER,teacher.state)
        time++; teacher.snapshot(search(),true)
        assertEquals(1,teacher.count); assertFalse(diagnostics.teachingTransport.effectObservedBeforeCallback)
    }
    @Test fun bufferedAdTextAndCountChurnDoNotVerify() {
        val attempt=begin(); accepted(attempt); time++
        teacher.snapshot(snapshot("ad",listOf(node().copy(text="New feed label"),node("extra",listOf(1)))))
        time++; complete(attempt)
        assertEquals(0,teacher.count); assertEquals(TeachingTransportResult.EFFECT_UNVERIFIED,diagnostics.teachingTransport.lastTeachingTransportResult)
        assertEquals(TeachingState.WAITING_AFTER,teacher.state)
    }
    @Test fun cancellationDiscardsStrongBufferedEvidenceAndAllowsManualRetry() {
        val attempt=begin(); accepted(attempt); time++; teacher.snapshot(search(),true)
        port.callbacks.single()(false)
        assertEquals(0,teacher.count); assertEquals(TeachingState.WAITING_DIRECT_RETRY,teacher.state); assertTrue(teacher.active)
        assertEquals(TeachingTransportResult.RETRY,diagnostics.teachingTransport.lastTeachingTransportResult)
        time+=4_000; teacher.snapshot(snapshot("direct-timeout"))
        time++; teacher.snapshot(search("late"),true); assertEquals(1,teacher.count)
        teacher.prepareReview(); assertEquals(1,teacher.effectReviews().size)
    }
    @Test fun platformRejectionCannotUseBufferedEvidence() {
        val attempt=begin(); time++; teacher.snapshot(search(),true)
        teacher.transportAccepted(teacher.token!!,attempt,false)
        assertEquals(TeachingTransportResult.REJECTED,diagnostics.teachingTransport.lastTeachingTransportResult)
        port.callbacks.single()(false)
        assertEquals(0,teacher.count); assertEquals(TeachingTransportResult.RETRY,diagnostics.teachingTransport.lastTeachingTransportResult)
    }
    @Test fun acceptedDiagnosticsUpdateImmediatelyWithoutWaitingForCallback() {
        val attempt=begin(); accepted(attempt)
        assertEquals(TeachingTransport.GESTURE,diagnostics.teachingTransport.lastTeachingTransport)
        assertEquals(TeachingTransportResult.ACCEPTED,diagnostics.teachingTransport.lastTeachingTransportResult)
        assertEquals(0,teacher.count); assertEquals(TeachingState.FORWARDING_GESTURE,teacher.state)
    }
    @Test fun noEvidenceTimesOutAndRetainsEffectReviewMessage() {
        val attempt=begin(); accepted(attempt); time++; complete(attempt)
        time=4_000; teacher.snapshot(snapshot("timeout"))
        assertEquals(TeachingState.WAITING_DIRECT_RETRY,teacher.state); assertEquals(0,teacher.count)
        time+=4_000; teacher.snapshot(snapshot("direct-timeout"))
        assertEquals(1,teacher.count); assertEquals(TeachingState.ARMING,teacher.state)
        assertEquals(TeachingTransportResult.RETRY,diagnostics.teachingTransport.lastTeachingTransportResult)
        val retry=teacher.message; assertTrue(retry.startsWith("Effect not verified automatically"))
        time++; teacher.snapshot(snapshot("ready")); assertEquals(retry,teacher.message)
    }
    @Test fun staleGenerationCannotAcceptCompleteOrVerifyNewAttempt() {
        val oldAttempt=begin(); val oldToken=teacher.token!!; accepted(oldAttempt)
        time++; teacher.snapshot(search(),true); val oldCallback=port.callbacks.single()
        port.callbacks.single()(false); time+=4_000; teacher.snapshot(snapshot("direct-timeout"))
        val newAttempt=begin(); accepted(newAttempt)
        teacher.transportAccepted(oldToken,oldAttempt,true); teacher.transportCallbackObserved(oldToken,oldAttempt); oldCallback(true)
        assertEquals(1,teacher.count); assertEquals(TeachingState.FORWARDING_GESTURE,teacher.state)
        time++; complete(newAttempt); assertEquals(1,teacher.count)
    }
    @Test fun sameBufferedSnapshotAndRepeatedCallbackCannotRecordTwice() {
        val attempt=begin(); accepted(attempt); time++; val after=search(); teacher.snapshot(after,true)
        time++; complete(attempt); port.callbacks.single()(true); teacher.snapshot(after,true)
        assertEquals(1,teacher.count)
    }
    @Test fun strongestCandidateSurvivesNewerUnrelatedSnapshotsWithOnlyOneBuffer() {
        val attempt=begin(); accepted(attempt); time++; teacher.snapshot(search(),true)
        repeat(20) { time++; teacher.snapshot(snapshot("churn-$it",listOf(node().copy(text="Feed $it")))) }
        time++; complete(attempt); assertEquals(1,teacher.count)
        assertEquals(TeachingVerification.IME_ACTIVATED,diagnostics.teachingTransport.lastTeachingVerification)
    }
    @Test fun callbackImmediateFreshCaptureAlsoWorksWithoutUiEvent() {
        val attempt=begin(); accepted(attempt); time++; teacher.transportCallbackObserved(teacher.token!!,attempt)
        teacher.snapshot(search(),true); port.callbacks.single()(true)
        assertEquals(1,teacher.count); assertFalse(diagnostics.teachingTransport.effectObservedBeforeCallback)
    }
    @Test fun bufferedCandidateCanOutliveCaptureAgeButNotAttemptDeadline() {
        val attempt=begin(); accepted(attempt); time++; teacher.snapshot(search(),true)
        time+=1_600; teacher.transportCallbackObserved(teacher.token!!,attempt)
        teacher.snapshot(snapshot("current-still-target")); port.callbacks.single()(true)
        assertEquals(1,teacher.count)
    }
    @Test fun callbackAtDeadlineRequiresHumanReviewEvenWithStrongBufferedCandidate() {
        val attempt=begin(); accepted(attempt); time++; teacher.snapshot(search(),true)
        time=4_000; complete(attempt)
        assertEquals(1,teacher.count); assertEquals(TeachingState.ARMING,teacher.state)
        assertEquals(TeachingTransportResult.RETRY,diagnostics.teachingTransport.lastTeachingTransportResult)
        teacher.prepareReview(); assertEquals(1,teacher.effectReviews().size)
    }
    @Test fun foreignCurrentStateInvalidatesBufferedEvidence() {
        val attempt=begin(); accepted(attempt); time++; teacher.snapshot(search(),true)
        teacher.snapshot(snapshot("foreign",foreground="example.other")); port.callbacks.last()(true)
        assertEquals(0,teacher.count); assertEquals(TeachingState.PAUSED_FOREIGN_APP,teacher.state)
        assertEquals(TeachingTransportResult.RETRY,diagnostics.teachingTransport.lastTeachingTransportResult)
        time++; teacher.snapshot(snapshot("return"))
        assertEquals(TeachingState.ARMING,teacher.state); assertTrue(teacher.message.startsWith("Tap was not applied"))
    }
    @Test fun incompleteGapDiscardsStaleBufferedEvidenceWithoutInterruption() {
        val attempt=begin(); accepted(attempt); time++; teacher.snapshot(search(),true)
        teacher.snapshot(snapshot("incomplete",reason=IncompleteReason.NODE_UNAVAILABLE)); port.callbacks.last()(true)
        // Pre-gap evidence cannot attribute across unknown state; the attempt keeps waiting for a later usable capture.
        assertEquals(0,teacher.count); assertEquals(TeachingState.WAITING_AFTER,teacher.state)
        time++; teacher.snapshot(search(),true)
        assertEquals(1,teacher.count); assertEquals(TeachingTransportResult.VERIFIED,diagnostics.teachingTransport.lastTeachingTransportResult)
    }
    @Test fun semanticActionAcceptanceAlsoSupportsFastEffects() {
        val attempt=begin(TeachingTransport.ACTION_CLICK); accepted(attempt); time++; teacher.snapshot(search(),false)
        time++; complete(attempt)
        assertEquals(1,teacher.count); assertEquals(TeachingTransport.ACTION_CLICK,diagnostics.teachingTransport.lastTeachingTransport)
    }
    @Test fun rejectedSemanticTryCannotSupplyEvidenceToGestureFallback() {
        val attempt=begin(TeachingTransport.ACTION_CLICK); time++; teacher.snapshot(search(),true)
        teacher.transportAccepted(teacher.token!!,attempt,false)
        time++; assertTrue(teacher.relayDispatching(teacher.token!!,snapshot("fallback-before")))
        val fallback=teacher.transportStarted(teacher.token!!,TeachingTransport.GESTURE)!!; accepted(fallback)
        time++; complete(fallback); assertEquals(0,teacher.count)
    }
}
