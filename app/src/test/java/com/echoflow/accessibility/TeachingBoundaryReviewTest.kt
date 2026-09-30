package com.echoflow.accessibility

import com.echoflow.flow.*
import com.echoflow.recording.*
import com.echoflow.replay.*
import com.echoflow.safety.*
import org.junit.Assert.*
import org.junit.Test

class TeachingBoundaryReviewTest {
    private var time=1_000L
    private val pkg="example.target"
    private val session=AccessibilitySessionState.Active("session",pkg,1)
    private val diagnostics=ObservationDiagnostics()
    private class Port : TeachingRelayPort {
        val callbacks=mutableListOf<(Boolean)->Unit>()
        override fun removeOverlay()=true
        override fun relay(token: String,gesture: PhysicalGesture,completed: (Boolean)->Unit) { callbacks.add(completed) }
    }
    private val port=Port()
    private val teacher=TeachingCoordinator(port,{time},{time},diagnostics)
    private var lastGeneration=0L
    private fun node(id: String="entry",path: List<Int> = listOf(0)) = UiNodeDescriptor(id,pkg,"Button","$pkg:id/$id",
        "Ordinary $id",null,NodeBounds(30,30,200,100),true,true,false,false,false,true,path,
        selected=false,supportedActions=listOf(16))
    private fun snapshot(nodes: List<UiNodeDescriptor> = listOf(node()),id: String="snapshot-$time",
        foreground: String=pkg,sid: String=session.sessionId,reason: IncompleteReason?=null): AccessibilitySnapshot {
        val m=SnapshotMetrics(1,nodes.size,nodes.size,nodes.size,1,true,reason!=null,listOfNotNull(reason),
            SnapshotTrigger.MANUAL_REQUEST,time,nodes.size,nodes.size,0,nodes.size,0)
        return AccessibilitySnapshot(id,sid,time,pkg,foreground,"Window",SnapshotTrigger.MANUAL_REQUEST,nodes,nodes,
            ScreenSignature(pkg,"Window",nodes.mapNotNull { it.viewIdResourceName },listOf("Ephemeral text")),m)
    }
    private fun boundary()=snapshot(listOf(node("boundary").copy(text="Payment")))
    private val tap=PhysicalGesture(listOf(TouchPoint(100f,60f,0),TouchPoint(100f,60f,100)),GestureKind.TAP)
    private fun begin(id: String="entry",completed: Boolean=true,candidates: List<UiNodeDescriptor> = listOf(node(id))): Long {
        val before=snapshot(candidates)
        if (!teacher.active) teacher.start(session)
        teacher.snapshot(before); val start=time
        assertTrue(teacher.gesture(tap,before)); time+=80
        assertTrue(teacher.relayDispatching(teacher.token!!,snapshot(candidates,"dispatch-$time")))
        val gen=teacher.transportStarted(teacher.token!!,TeachingTransport.GESTURE)!!
        lastGeneration=gen
        teacher.transportAccepted(teacher.token!!,gen,true)
        if(completed) { teacher.transportCallbackObserved(teacher.token!!,gen); port.callbacks.last()(true) }
        return start
    }
    private fun retain(id: String="entry") {
        val start=begin(id); time=start+3_000; teacher.snapshot(snapshot(listOf(node(id)),"timeout-$id")); time++
        assertEquals(TeachingState.WAITING_DIRECT_RETRY,teacher.state)
        time+=4_000; teacher.snapshot(snapshot(listOf(node(id)),"direct-timeout-$id")); time++
    }
    private fun verified(id: String) {
        begin(id); time++; teacher.snapshot(snapshot(listOf(node(id).copy(selected=true)),"verified-$id")); time++
    }
    private fun edit(settle: Boolean) {
        val old=node("field").copy(className="EditText",editable=true,focused=true,clickable=false,text="old",supportedActions=listOf(131072))
        if (!teacher.active) teacher.start(session)
        teacher.snapshot(snapshot(listOf(old),"text-before")); time++
        teacher.snapshot(snapshot(listOf(old.copy(text="ordinary query")),"text-after"))
        assertEquals(TeachingState.TEXT_EDITING,teacher.state)
        if(settle) { time+=600; teacher.settleText(); time++ }
    }
    private fun interrupted(): Boolean = TeachingCoordinator::class.java.getDeclaredField("unresolved")
        .apply { isAccessible=true }.getBoolean(teacher)
    @Suppress("UNCHECKED_CAST")
    private fun evidence(): List<DemonstratedAction> = TeachingCoordinator::class.java.getDeclaredField("actions")
        .apply { isAccessible=true }.get(teacher) as List<DemonstratedAction>
    private fun confirmAll() {
        teacher.prepareReview(); teacher.effectReviews().forEach { teacher.confirmEffect(it.stepIndex) }
    }
    private fun compile(kind: TerminalKind=TerminalKind.COMPLETION)=teacher.review("Open ordinary flow",kind)
    private fun ids(flow: Flow)=flow.steps.map { step ->
        (step.selectors.first { it.rung==SelectorRung.RESOURCE_ID }.target.resourceId as SelectorValue.Literal).value.substringAfterLast('/')
    }

    @Test fun completedTimeoutRetainsReviewItemWithoutInterruption() {
        retain(); assertFalse(interrupted()); assertEquals(1,teacher.count)
        teacher.prepareReview(); assertEquals(listOf(TeachingEffectReview(0)),teacher.effectReviews())
    }
    @Test fun interleavedVerifiedClicksCompletedUnverifiedClicksAndTextKeepOrder() {
        verified("first"); retain("second"); edit(settle=true); retain("fourth")
        assertEquals(4,teacher.count); assertFalse(interrupted())
        assertEquals(listOf(TeachingEffectVerification.AUTOMATIC,TeachingEffectVerification.NEEDS_USER_CONFIRMATION,
            TeachingEffectVerification.AUTOMATIC,TeachingEffectVerification.NEEDS_USER_CONFIRMATION),evidence().map { it.effectVerification })
        assertEquals(listOf(ActionType.CLICK,ActionType.CLICK,ActionType.SET_TEXT,ActionType.CLICK),evidence().map { it.action })
        confirmAll(); assertEquals(listOf("first","second","field","fourth"),ids(compile()))
    }
    @Test fun completedPendingTapAtPaymentBoundaryIsRetainedAndReviewAllowed() {
        begin(); time++; teacher.snapshot(boundary())
        assertEquals(TeachingState.WAITING_FOR_TARGET,teacher.state); assertEquals(1,teacher.count)
        assertEquals("Boundary reached. Stop teaching for review.",teacher.message); assertFalse(interrupted())
        assertNull(evidence().single().after); assertFalse(evidence().single().verified)
        assertEquals(SafetyDecision.HANDOFF,SafetyGate.evaluate(boundary(),session.sessionId,pkg,time))
        teacher.prepareReview(); assertEquals(1,teacher.effectReviews().size)
    }
    @Test fun successfulPlatformCallbackMarkerBeforeBoundaryCaptureRetainsExactlyOnce() {
        begin(completed=false)
        val token=teacher.token!!
        // Matches service ordering: callback observed, immediate capture, coordinator completion closure.
        teacher.transportCallbackObserved(token,lastGeneration); time++; teacher.snapshot(boundary())
        repeat(3) { port.callbacks.single()(true); teacher.snapshot(boundary()) }
        assertEquals(1,teacher.count); assertFalse(interrupted()); teacher.prepareReview()
        assertEquals(1,teacher.effectReviews().size)
    }
    @Test fun boundaryViaPendingSnapshotRetainsSameReviewItem() {
        begin(); val token=teacher.token!!; val gen=teacher.pendingSnapshotGeneration(token)!!; time++
        teacher.pendingSnapshot(token,gen,session,boundary(),false)
        assertEquals(1,teacher.count); assertFalse(interrupted()); teacher.prepareReview()
    }
    @Test fun targetDepartureFromReadyWithReviewItemsDoesNotBlockReview() {
        retain(); teacher.snapshot(null); time++; teacher.snapshot(snapshot(foreground="example.host"))
        assertFalse(interrupted()); assertEquals(1,teacher.count)
        confirmAll(); assertEquals(1,compile().steps.size)
    }
    @Test fun completedPendingTapIsRetainedOnTargetDepartureBeforeTimeout() {
        begin(); time++; teacher.snapshot(snapshot(foreground="example.host"))
        assertFalse(interrupted()); assertEquals(1,teacher.count); assertNull(evidence().single().after)
        confirmAll(); assertEquals(1,compile().steps.size)
    }
    @Test fun completedPendingTapSurvivesTemporarilyMissingOrIncompleteRootAndStaysReviewable() {
        for(missing in listOf(true,false)) {
            begin(); time++; teacher.snapshot(if(missing) null else snapshot(reason=IncompleteReason.NODE_UNAVAILABLE))
            // A gap is not an interruption: the completed tap stays pending for verification, and review remains available.
            assertFalse(interrupted()); assertEquals(0,teacher.count); assertEquals(TeachingState.WAITING_AFTER,teacher.state)
            teacher.prepareReview(); assertEquals(1,teacher.count); assertEquals(1,teacher.effectReviews().size)
            teacher.stop(); time++
        }
    }
    @Test fun inFlightTapSurvivesGapThenCompletesAndVerifiesNormally() {
        begin(completed=false); time++; teacher.snapshot(null); teacher.snapshot(snapshot(reason=IncompleteReason.NODE_UNAVAILABLE))
        assertEquals(TeachingState.FORWARDING_GESTURE,teacher.state); assertFalse(interrupted())
        teacher.transportCallbackObserved(teacher.token!!,lastGeneration); port.callbacks.single()(true)
        assertEquals(TeachingState.WAITING_AFTER,teacher.state)
        time++; teacher.snapshot(snapshot(listOf(node().copy(selected=true)),"verified-after-gap"))
        assertEquals(1,teacher.count); assertTrue(evidence().single().verified); assertFalse(interrupted())
        assertEquals(TeachingTransportResult.VERIFIED,diagnostics.teachingTransport.lastTeachingTransportResult)
    }
    @Test fun inFlightTapSurvivesGapThenCompletesWithoutProofAndFallsBackToDirectRetryReview() {
        val start=begin(completed=false); time++; teacher.snapshot(null)
        teacher.transportCallbackObserved(teacher.token!!,lastGeneration); port.callbacks.single()(true)
        time=start+2_000; teacher.snapshot(snapshot(id="unchanged")); time=start+3_000; teacher.snapshot(null)
        assertEquals(TeachingState.WAITING_DIRECT_RETRY,teacher.state); assertFalse(interrupted()); assertEquals(1,port.callbacks.size)
        time+=4_000; teacher.snapshot(null)
        assertEquals(DirectRetryEnd.TIMEOUT,diagnostics.directRetry.end); assertEquals(TeachingState.ARMING,teacher.state)
        assertFalse(interrupted()); teacher.prepareReview(); assertEquals(listOf(TeachingEffectReview(0)),teacher.effectReviews())
    }
    @Test fun completedTapWithOnlyGapsUntilDeadlineIsRetainedForReviewWithoutUnsafeRetryEntry() {
        val start=begin(); repeat(5) { time+=500; teacher.snapshot(null) }
        time=start+3_000; teacher.snapshot(null)
        // No current ALLOW state exists, so direct retry is ineligible; the completed tap still reaches review.
        assertEquals(TeachingState.ARMING,teacher.state); assertEquals(DirectRetryEnd.NOT_ENTERED,diagnostics.directRetry.end)
        assertEquals(TeachingReviewPath.RETRY_INELIGIBLE,diagnostics.directRetry.reviewPath)
        assertFalse(interrupted()); teacher.prepareReview(); assertEquals(listOf(TeachingEffectReview(0)),teacher.effectReviews())
    }
    @Test fun sessionChangeWhileForwardingAfterGapIsStillInterruption() {
        begin(completed=false); time++; teacher.snapshot(null); teacher.snapshot(snapshot(sid="other-session"))
        port.callbacks.single()(true); assertTrue(interrupted()); assertEquals(0,teacher.count)
        assertThrows(IllegalArgumentException::class.java) { teacher.prepareReview() }
    }
    @Test fun inFlightAffirmativeForegroundChangeStillBlocksReview() {
        begin(completed=false); time++; teacher.snapshot(null,foregroundChanged=true)
        assertEquals(TeachingState.PAUSED_FOREIGN_APP,teacher.state); port.callbacks.single()(true)
        assertTrue(interrupted()); assertEquals(0,teacher.count)
        assertThrows(IllegalArgumentException::class.java) { teacher.prepareReview() }
    }
    @Test fun callbackNeverResolvingBeforeDeadlineThroughGapsIsGenuineInterruption() {
        val start=begin(completed=false)
        repeat(3) { time+=500; teacher.snapshot(null) }
        assertFalse(interrupted()); assertEquals(TeachingState.FORWARDING_GESTURE,teacher.state)
        time=start+3_000; teacher.snapshot(null); port.callbacks.single()(true)
        assertTrue(interrupted()); assertEquals(0,teacher.count); assertEquals(1,port.callbacks.size)
        assertThrows(IllegalArgumentException::class.java) { teacher.prepareReview() }
    }
    @Test fun trueInFlightDepartureBlocksReviewAndLateCallbackCannotRetain() {
        begin(completed=false); time++; teacher.snapshot(snapshot(foreground="example.host"))
        port.callbacks.single()(true)
        assertTrue(interrupted()); assertEquals(0,teacher.count)
        assertThrows(IllegalArgumentException::class.java) { teacher.prepareReview() }
    }
    @Test fun sessionChangeBeforeCompletionIsTrueInterruption() {
        begin(completed=false); time++; teacher.snapshot(snapshot(sid="other-session"))
        assertTrue(interrupted()); assertEquals(0,teacher.count)
        assertThrows(IllegalArgumentException::class.java) { teacher.prepareReview() }
    }
    @Test fun trueInFlightBoundaryBlocksReview() {
        begin(completed=false); time++; teacher.snapshot(boundary()); port.callbacks.single()(true)
        assertTrue(interrupted()); assertEquals(0,teacher.count)
        assertThrows(IllegalArgumentException::class.java) { teacher.prepareReview() }
    }
    @Test fun halfFinishedTextEditBlocksReviewAfterAppReturn() {
        edit(settle=false); time++; teacher.snapshot(null)
        assertTrue(interrupted()); assertEquals(0,teacher.count)
        assertThrows(IllegalArgumentException::class.java) { teacher.prepareReview() }
    }
    @Test fun settledTextAndReadyDepartureRemainReviewable() {
        edit(settle=true); teacher.snapshot(null)
        assertFalse(interrupted()); assertEquals(1,teacher.count)
        teacher.prepareReview(); assertTrue(teacher.effectReviews().isEmpty()); assertEquals(1,compile().steps.size)
    }
    @Test fun enteringReviewBeforeDeadlineRetainsCompletedTapWithoutAfterSignature() {
        begin(); teacher.prepareReview(); assertFalse(interrupted()); assertEquals(1,teacher.count)
        assertNull(evidence().single().after); teacher.confirmEffect(0); teacher.confirmEffect(0)
        val flow=compile(); assertEquals(1,flow.steps.size)
        assertEquals(flow.steps.single().expectedBefore,flow.steps.single().expectedAfter)
    }
    @Test fun completedBoundaryReturnConfirmationPreservesUserHandoffTerminal() {
        begin(); time++; teacher.snapshot(boundary()); teacher.snapshot(null)
        assertFalse(interrupted()); confirmAll(); val flow=compile(TerminalKind.USER_HANDOFF)
        assertEquals(1,flow.steps.size); assertEquals(TerminalKind.USER_HANDOFF,flow.terminalCondition.kind)
        assertEquals(listOf("$pkg:id/boundary"),flow.terminalCondition.pattern!!.anchorViewIds)
    }
    @Test fun discardRetainedMiddleStepPreservesRestOfTeachingOrder() {
        verified("first"); retain("second"); verified("third"); teacher.prepareReview()
        teacher.discardEffect(1); assertEquals(listOf("first","third"),ids(compile()))
    }
    @Test fun effectAndTargetMustBothBeResolvedAfterBoundary() {
        begin(candidates=listOf(node("first"),node("second",listOf(1)))); time++; teacher.snapshot(boundary())
        teacher.prepareReview()
        assertThrows(IllegalArgumentException::class.java) { compile(TerminalKind.USER_HANDOFF) }
        teacher.confirmEffect(0)
        assertThrows(IllegalArgumentException::class.java) { compile(TerminalKind.USER_HANDOFF) }
        teacher.confirmTarget(0,1); assertEquals(listOf("second"),ids(compile(TerminalKind.USER_HANDOFF)))
    }
    @Test fun mostlyUserConfirmedSyntheticFlowCompilesWithHandoff() {
        retain("first"); retain("second"); edit(settle=true)
        begin("fourth"); time++; teacher.snapshot(boundary()); teacher.snapshot(null)
        assertEquals(4,teacher.count); assertFalse(interrupted()); confirmAll()
        val flow=compile(TerminalKind.USER_HANDOFF)
        assertEquals(listOf("first","second","field","fourth"),ids(flow))
        assertEquals(TerminalKind.USER_HANDOFF,flow.terminalCondition.kind)
    }
    @Test fun replayCannotUseHumanConfirmationAsPostconditionProofWithoutAfterSignature() {
        val before=snapshot(); begin(); teacher.prepareReview(); teacher.confirmEffect(0); val step=compile().steps.single()
        assertEquals(step.expectedBefore,step.expectedAfter); time++; val after=snapshot(listOf(node().copy(text="Feed churn")))
        assertFalse(ClickPostcondition.verified(step,before,after,emptyMap(),Selection.Unique(after.nodes.single(),SelectorRung.RESOURCE_ID)))
    }
    @Test fun userConfirmedStepWithoutAfterUsesNextObservedBeforeContext() {
        begin("first"); teacher.snapshot(null,foregroundChanged=true); time++; verified("next")
        assertNull(evidence().first().after); confirmAll(); val flow=compile()
        assertEquals(flow.steps[1].expectedBefore,flow.steps[0].expectedAfter)
        assertEquals(listOf("$pkg:id/next"),flow.steps[0].expectedAfter!!.anchorViewIds)
    }
    @Test fun unsafeAfterNodesAndGeometryNeverEnterOriginalReviewItem() {
        begin(); time++; teacher.snapshot(boundary())
        val action=evidence().single()
        assertTrue(action.candidates.all { it.viewIdResourceName=="$pkg:id/entry" && it.bounds==NodeBounds(0,0,0,0) })
        assertTrue((action.candidates+action.context).none { it.text=="Payment" || it.viewIdResourceName=="$pkg:id/boundary" })
        assertTrue(action.before.anchorLabels.isEmpty()); assertNull(action.after)
    }
}
