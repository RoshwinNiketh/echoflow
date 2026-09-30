package com.echoflow.accessibility

import com.echoflow.flow.*
import com.echoflow.recording.*
import com.echoflow.replay.*
import com.echoflow.safety.*
import com.echoflow.storage.*
import kotlinx.serialization.SerializationException
import kotlinx.serialization.serializer
import org.junit.Assert.*
import org.junit.Test

class TeachingEffectReviewTest {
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
    private fun node(id: String="entry",path: List<Int> = listOf(0)) = UiNodeDescriptor(id,pkg,"Button","$pkg:id/$id",
        "Ordinary control",null,NodeBounds(30,30,200,100),true,true,false,false,false,true,path,
        selected=false,supportedActions=listOf(16))
    private fun snapshot(nodes: List<UiNodeDescriptor> = listOf(node()),id: String="before",foreground: String=pkg): AccessibilitySnapshot {
        val m=SnapshotMetrics(1,nodes.size,nodes.size,nodes.size,1,true,false,emptyList(),SnapshotTrigger.MANUAL_REQUEST,
            time,nodes.size,nodes.size,0,nodes.size,0)
        return AccessibilitySnapshot(id,session.sessionId,time,pkg,foreground,"Window",SnapshotTrigger.MANUAL_REQUEST,
            nodes,nodes,ScreenSignature(pkg,"Window",nodes.mapNotNull { it.viewIdResourceName },listOf("Ephemeral label")),m)
    }
    private val tap=PhysicalGesture(listOf(TouchPoint(100f,60f,0),TouchPoint(100f,60f,100)),GestureKind.TAP)
    private fun begin(nodes: List<UiNodeDescriptor> = listOf(node()),complete: Boolean=true): Long {
        if (!teacher.active) { teacher.start(session); teacher.snapshot(snapshot(nodes)) }
        val start=time
        assertTrue(teacher.gesture(tap,snapshot(nodes)))
        time+=80; assertTrue(teacher.relayDispatching(teacher.token!!,snapshot(nodes,"dispatch")))
        val generation=teacher.transportStarted(teacher.token!!,TeachingTransport.GESTURE)!!
        teacher.transportAccepted(teacher.token!!,generation,true)
        if(complete) { teacher.transportCallbackObserved(teacher.token!!,generation); port.callbacks.last()(true) }
        return start
    }
    private fun retain(nodes: List<UiNodeDescriptor> = listOf(node())) {
        val previous=teacher.count
        val start=begin(nodes); time=start+3_000; teacher.snapshot(snapshot(nodes,"deadline"))
        assertEquals(TeachingState.WAITING_DIRECT_RETRY,teacher.state); assertEquals(previous,teacher.count)
        time+=4_000; teacher.snapshot(snapshot(nodes,"direct-deadline"))
        assertEquals(TeachingState.ARMING,teacher.state)
    }
    private fun compile()=teacher.review("Open ordinary section",TerminalKind.COMPLETION)
    @Suppress("UNCHECKED_CAST")
    private fun evidence(): List<DemonstratedAction> = TeachingCoordinator::class.java.getDeclaredField("actions")
        .apply { isAccessible=true }.get(teacher) as List<DemonstratedAction>

    @Test fun completedUnverifiedTapRetainsReviewRequiredActionWithoutClaimingVerification() {
        retain(); assertEquals(1,teacher.count); assertTrue(teacher.active)
        assertEquals("Effect not verified automatically — confirm this step during review.",teacher.message)
        assertEquals(TeachingTransportResult.RETRY,diagnostics.teachingTransport.lastTeachingTransportResult)
        assertEquals(TeachingVerification.NONE,diagnostics.teachingTransport.lastTeachingVerification)
        assertFalse(evidence().single().verified)
        assertEquals(TeachingEffectVerification.NEEDS_USER_CONFIRMATION,evidence().single().effectVerification)
        teacher.prepareReview(); assertEquals(listOf(TeachingEffectReview(0)),teacher.effectReviews())
    }
    @Test fun explicitConfirmationIncludesActionExactlyOnceAndRetainsHumanSourceInMemoryOnly() {
        retain(); teacher.prepareReview(); teacher.confirmEffect(0); teacher.confirmEffect(0)
        assertEquals(1,teacher.count); assertTrue(teacher.effectReviews().isEmpty())
        assertEquals(TeachingEffectVerification.USER_CONFIRMED,evidence().single().effectVerification)
        assertFalse(evidence().single().verified)
        assertEquals(1,compile().steps.size)
    }
    @Test fun unresolvedEffectBlocksCompilationEvenWithUniqueTarget() {
        retain(); teacher.prepareReview()
        assertThrows(IllegalArgumentException::class.java) { compile() }
        assertEquals(1,teacher.effectReviews().size)
    }
    @Test fun discardRemovesOnlyThatStepAndAllDiscardedCannotCompile() {
        retain(); teacher.prepareReview(); teacher.discardEffect(0)
        assertEquals(0,teacher.count); assertTrue(teacher.effectReviews().isEmpty())
        assertThrows(IllegalArgumentException::class.java) { compile() }
    }
    @Test fun continuedTeachingKeepsOrderAndRequiresEveryFallbackConfirmation() {
        retain(); time++; retain(); assertEquals(2,teacher.count)
        teacher.prepareReview(); teacher.confirmEffect(0)
        assertThrows(IllegalArgumentException::class.java) { compile() }
        teacher.confirmEffect(1); assertEquals(2,compile().steps.size)
    }
    @Test fun targetAmbiguityAndEffectConfirmationAreIndependentlyResolved() {
        val nodes=listOf(node("first"),node("second",listOf(1)))
        retain(nodes); val targets=teacher.prepareReview(); assertEquals(2,targets.single().labels.size)
        teacher.confirmEffect(0)
        assertThrows(IllegalArgumentException::class.java) { compile() }
        teacher.confirmTarget(0,1)
        val flow=compile(); assertEquals(1,flow.steps.size)
        assertTrue(flow.steps.single().selectors.any { (it.target.resourceId as? SelectorValue.Literal)?.value == "$pkg:id/second" })
    }
    @Test fun resolvingTargetCannotResolveUnverifiedEffect() {
        retain(listOf(node("first"),node("second",listOf(1)))); teacher.prepareReview(); teacher.confirmTarget(0,0)
        assertEquals(1,teacher.effectReviews().size)
        assertThrows(IllegalArgumentException::class.java) { compile() }
    }
    @Test fun discardReindexesLaterReviewsAndKeepsConfirmedSteps() {
        retain(); time++; retain(); time++; retain(); teacher.prepareReview()
        teacher.confirmEffect(2); teacher.discardEffect(0)
        assertEquals(listOf(TeachingEffectReview(0)),teacher.effectReviews())
        teacher.confirmEffect(0); assertEquals(2,compile().steps.size)
    }
    @Test fun cancelReviewClearsAllTeachingEvidenceAndCannotConfirmLater() {
        retain(); teacher.prepareReview(); teacher.stop()
        assertEquals(0,teacher.count); assertEquals(TeachingState.STOPPED,teacher.state)
        assertThrows(IllegalStateException::class.java) { teacher.confirmEffect(0) }
    }
    @Test fun confirmationIsOnlyAvailableInExplicitReview() {
        retain(); assertThrows(IllegalStateException::class.java) { teacher.confirmEffect(0) }
        assertThrows(IllegalStateException::class.java) { teacher.discardEffect(0) }
    }
    @Test fun timeoutAndStaleCallbackCannotCreateAnotherReviewCandidate() {
        val start=begin(); val token=teacher.token!!; val generation=teacher.pendingSnapshotGeneration(token)!!
        time=start+3_000; val after=snapshot(id="deadline")
        teacher.pendingSnapshot(token,generation,session,after,false)
        repeat(3) { port.callbacks.single()(true); teacher.pendingSnapshot(token,generation,session,after,false) }
        assertEquals(0,teacher.count); assertEquals(TeachingState.WAITING_DIRECT_RETRY,teacher.state)
        time+=4_000; teacher.snapshot(snapshot(id="direct-timeout"))
        assertEquals(1,teacher.count)
    }
    @Test fun rejectedTapNeedsReviewAfterDirectTimeoutButMissingCallbackCannotBecomeReviewStep() {
        val start=begin(complete=false); port.callbacks.single()(false)
        assertEquals(0,teacher.count); assertEquals(TeachingState.WAITING_DIRECT_RETRY,teacher.state)
        time+=4_000; teacher.snapshot(snapshot(id="direct-deadline")); teacher.prepareReview()
        assertEquals(1,teacher.effectReviews().size)
        teacher.stop(); time=start+10_000
        val next=begin(complete=false); time=next+3_000; teacher.snapshot(snapshot(id="missing-callback"))
        assertEquals(0,teacher.count); teacher.prepareReview(); assertTrue(teacher.effectReviews().isEmpty())
    }
    @Test fun boundaryAndForeignAfterStateRetainsOnlyTheOriginalSafeCompletedTap() {
        for(unsafe in listOf(node().copy(password=true),node().copy(inputType=0x81),node().copy(text="Authentication"),node().copy(text="Payment"))) {
            val start=begin(); time=start+3_000; teacher.snapshot(snapshot(listOf(unsafe),"unsafe"))
            assertEquals(1,teacher.count); assertEquals(SafetyDecision.HANDOFF,SafetyGate.evaluate(snapshot(listOf(unsafe)),session.sessionId,pkg,time))
            assertNull(evidence().single().after); assertEquals(node().viewIdResourceName,evidence().single().selected!!.viewIdResourceName)
            teacher.prepareReview(); assertEquals(1,teacher.effectReviews().size)
            teacher.stop(); time++
        }
        begin(); time++; teacher.snapshot(snapshot(foreground="foreign")); assertEquals(1,teacher.count)
        teacher.prepareReview(); assertEquals(1,teacher.effectReviews().size)
    }
    @Test fun passwordAuthAndPaymentBeforeStateCannotAuthorizeTransport() {
        teacher.start(session); teacher.snapshot(snapshot())
        for(unsafe in listOf(node().copy(password=true),node().copy(text="Sign in"),node().copy(text="Payment")))
            assertFalse(teacher.gesture(tap,snapshot(listOf(unsafe))))
        assertEquals(0,port.callbacks.size); assertEquals(0,teacher.count)
    }
    @Test fun retainedEvidenceHasOnlySemanticCandidatesAndStructuralSummaries() {
        retain(); val action=evidence().single()
        assertTrue((action.candidates+action.context).all { it.bounds == NodeBounds(0,0,0,0) && it.siblingTexts.isEmpty() })
        assertTrue(action.before.anchorLabels.isEmpty()); assertTrue(action.after!!.anchorLabels.isEmpty())
        assertNull(action.input)
        assertTrue(DemonstratedAction::class.java.declaredFields.none { it.type == AccessibilitySnapshot::class.java || it.type == PhysicalGesture::class.java })
        assertThrows(SerializationException::class.java) { serializer<DemonstratedAction>() }
    }
    @Test fun compiledStorageHasNoTeachingFlagsSnapshotsOrTouchGeometry() {
        retain(); teacher.prepareReview(); teacher.confirmEffect(0); val flow=compile()
        val encoded=StorageCodec.encode(StoreEnvelope(flows=listOf(flow),recentRuns=emptyList()))
        for(forbidden in listOf("effectVerification","USER_CONFIRMED","NEEDS_USER_CONFIRMATION","snapshotId","TouchPoint","bounds"))
            assertFalse(encoded.contains(forbidden))
        assertEquals(flow,StorageCodec.decode(encoded).flows.single())
    }
    @Test fun userConfirmedCompiledStepStillNeedsActualAutomaticReplayEffect() {
        val before=snapshot(); retain(); teacher.prepareReview(); teacher.confirmEffect(0); val step=compile().steps.single()
        time++; val churn=snapshot(listOf(node().copy(text="Unrelated churn")),"churn")
        assertFalse(ClickPostcondition.verified(step,before,churn,emptyMap(),Selection.Unique(churn.nodes.single(),SelectorRung.RESOURCE_ID)))
        val activated=snapshot(listOf(node().copy(selected=true)),"activated")
        assertTrue(ClickPostcondition.verified(step,before,activated,emptyMap(),Selection.Unique(activated.nodes.single(),SelectorRung.RESOURCE_ID)))
    }
    @Test fun automaticallyVerifiedTapKeepsOriginalPathWithoutEffectReview() {
        begin(); time++; teacher.snapshot(snapshot(listOf(node().copy(selected=true)),"verified"))
        assertEquals(1,teacher.count); assertEquals("Ready",teacher.message)
        assertEquals(TeachingTransportResult.VERIFIED,diagnostics.teachingTransport.lastTeachingTransportResult)
        assertEquals(TeachingEffectVerification.AUTOMATIC,evidence().single().effectVerification)
        teacher.prepareReview(); assertTrue(teacher.effectReviews().isEmpty()); assertEquals(1,compile().steps.size)
    }
    @Test fun compilerCannotTreatNeedsConfirmationAsAutomaticallyVerified() {
        retain(); val evidence=evidence().single().copy(verified=true)
        assertThrows(IllegalArgumentException::class.java) {
            TeachingCompiler.compile("Open",pkg,listOf(evidence),evidence.before,TerminalKind.COMPLETION)
        }
    }
}
