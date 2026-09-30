package com.echoflow.accessibility

import com.echoflow.flow.ActionType
import com.echoflow.recording.*
import com.echoflow.storage.*
import kotlinx.serialization.SerializationException
import kotlinx.serialization.serializer
import org.junit.Assert.*
import org.junit.Test

class TeachingEffectTransportTest {
    private val pkg="example.target"
    private var time=1_000L
    private val session=AccessibilitySessionState.Active("session",pkg,1)
    private fun node(id:String="control",path:List<Int> = listOf(0)) = UiNodeDescriptor(id,pkg,"Button","$pkg:id/$id",
        "Ordinary label",null,NodeBounds(30,30,200,100),true,true,false,false,false,true,path,
        selected=false,checked=false,supportedActions=listOf(16))
    private fun snapshot(nodes:List<UiNodeDescriptor> = listOf(node()),id:String="before",window:String="Window",at:Long=time):AccessibilitySnapshot {
        val m=SnapshotMetrics(1,nodes.size,nodes.size,nodes.size,1,true,false,emptyList(),SnapshotTrigger.MANUAL_REQUEST,at,nodes.size,nodes.size,0,nodes.size,0)
        return AccessibilitySnapshot(id,session.sessionId,at,pkg,pkg,window,SnapshotTrigger.MANUAL_REQUEST,nodes,nodes,
            ScreenSignature(pkg,window,nodes.mapNotNull { it.viewIdResourceName },emptyList()),m)
    }
    private fun verify(after:List<UiNodeDescriptor>,before:List<UiNodeDescriptor> = listOf(node()),
        candidates:List<UiNodeDescriptor> = listOf(node()),imeBefore:Boolean=false,imeAfter:Boolean=false,window:String="Window") =
        TeachingEffectVerifier.verify(ActionType.CLICK,candidates,snapshot(before),snapshot(after,"after",window),imeBefore,imeAfter)
    private fun editable(path:List<Int> = listOf(0,0)) = node("input",path).copy(className="EditText",editable=true,
        focused=true,clickable=false,bounds=NodeBounds(40,40,180,90))
    private val tap=PhysicalGesture(listOf(TouchPoint(100f,60f,0),TouchPoint(100f,60f,100)),GestureKind.TAP)

    @Test fun textAdFeedAndLayoutChurnCannotVerifyClick() {
        val unrelated=node("feed",listOf(1)).copy(bounds=NodeBounds(30,200,200,300))
        val before=listOf(node(),unrelated)
        for (changed in listOf(unrelated.copy(text="New feed text"),unrelated.copy(bounds=NodeBounds(35,205,210,310)),unrelated.copy(focused=true)))
            assertEquals(TeachingEffectResult.NOT_YET,verify(listOf(node(),changed),before).result)
        assertEquals(TeachingEffectResult.NOT_YET,verify(listOf(node().copy(text="New label"))).result)
    }
    @Test fun snapshotIdTimestampAndSmallNodeCountChangeAreInsufficient() {
        assertEquals(TeachingEffectResult.NOT_YET,verify(listOf(node())).result)
        assertEquals(TeachingEffectResult.NOT_YET,verify(listOf(node(),node("extra",listOf(1)))).result)
    }
    @Test fun relatedFocusedEditableVerifiesSearchActivation() {
        val result=verify(listOf(node(),editable()))
        assertEquals(TeachingEffectResult.VERIFIED,result.result)
        assertEquals(TeachingVerification.EDITABLE_FOCUSED,result.evidence)
        assertEquals(node(),result.selected)
    }
    @Test fun imeActivationRequiresRelatedFocusedEditable() {
        val result=verify(listOf(node(),editable()),imeAfter=true)
        assertEquals(TeachingVerification.IME_ACTIVATED,result.evidence)
        assertEquals(TeachingEffectResult.VERIFIED,result.result)
        val unrelated=editable(listOf(1)).copy(bounds=NodeBounds(30,200,200,300))
        assertEquals(TeachingEffectResult.NOT_YET,verify(listOf(node(),unrelated),imeAfter=true).result)
        assertEquals(TeachingEffectResult.NOT_YET,verify(listOf(node()),imeAfter=true).result)
    }
    @Test fun spatiallyContainedEditableCanActivateWithoutResourceRelationship() {
        assertEquals(TeachingEffectResult.VERIFIED,verify(listOf(editable(listOf(2)))).result)
    }
    @Test fun existingFocusedInputDoesNotVerifyTextChurnButNewImeCanVerify() {
        val edit=editable(listOf(0)).copy(clickable=true)
        val unchanged=verify(listOf(edit.copy(text="Updated")),listOf(edit),listOf(edit))
        assertEquals(TeachingEffectResult.NOT_YET,unchanged.result)
        assertEquals(TeachingVerification.IME_ACTIVATED,verify(listOf(edit),listOf(edit),listOf(edit),imeAfter=true).evidence)
    }
    @Test fun selectedCheckedFocusedAndDisabledTargetTransitionsVerify() {
        for (target in listOf(node().copy(selected=true),node().copy(checked=true),node().copy(focused=true),node().copy(enabled=false),
            node().copy(clickable=false,supportedActions=emptyList()))) {
            assertEquals(TeachingEffectResult.VERIFIED,verify(listOf(target)).result)
            assertEquals(TeachingVerification.TARGET_STATE_CHANGE,verify(listOf(target)).evidence)
        }
    }
    @Test fun longClickAlsoRejectsTextChurnAndRequiresAttribution() {
        val before=snapshot()
        assertEquals(TeachingEffectResult.NOT_YET,TeachingEffectVerifier.verify(ActionType.LONG_CLICK,listOf(node()),before,
            snapshot(listOf(node().copy(text="Changed")),"after"),false,false).result)
        assertEquals(TeachingEffectResult.VERIFIED,TeachingEffectVerifier.verify(ActionType.LONG_CLICK,listOf(node()),before,
            snapshot(listOf(node().copy(selected=true)),"after"),false,false).result)
    }
    @Test fun scrollVerificationStaysWithinDemonstratedViewport() {
        val container=node("viewport",listOf(0)).copy(scrollable=true)
        val child=node("entry",listOf(0,0)); val unrelated=node("ad",listOf(1))
        val before=snapshot(listOf(container,child,unrelated))
        assertEquals(TeachingEffectResult.NOT_YET,TeachingEffectVerifier.verify(ActionType.SCROLL_FORWARD,listOf(container),before,
            snapshot(listOf(container,child,unrelated.copy(text="Changed")),"after"),false,false).result)
        assertEquals(TeachingEffectResult.VERIFIED,TeachingEffectVerifier.verify(ActionType.SCROLL_FORWARD,listOf(container),before,
            snapshot(listOf(container,child.copy(text="Next visible entry"),unrelated),"after"),false,false).result)
    }
    private fun navigation() = listOf(node("new_toolbar"),node("new_panel",listOf(1)),node("new_result",listOf(2)))
    @Test fun strongResourceNavigationAndTargetDisappearanceVerify() {
        assertEquals(TeachingVerification.NAVIGATION_TRANSITION,verify(navigation()).evidence)
        assertEquals(TeachingEffectResult.VERIFIED,verify(navigation()).result)
        assertEquals(TeachingEffectResult.NOT_YET,verify(navigation()+node()).result)
    }
    @Test fun windowTransitionRequiresTargetGone() {
        assertEquals(TeachingEffectResult.VERIFIED,verify(listOf(node("new")),window="DifferentWindow").result)
        assertEquals(TeachingEffectResult.NOT_YET,verify(listOf(node()),window="DifferentWindow").result)
    }
    @Test fun tinyStructuralDriftCannotVerifyNavigation() {
        assertEquals(TeachingEffectResult.NOT_YET,verify(listOf(node("new"))).result)
    }
    @Test fun ambiguousCandidatesAreResolvedOnlyBySpecificActivation() {
        val a=node("a"); val b=node("b",listOf(1)); val before=listOf(a,b)
        val specific=verify(listOf(a,b.copy(selected=true)),before,before)
        assertEquals(b,specific.selected)
        val ambiguous=verify(navigation(),before,before)
        assertEquals(TeachingVerification.AMBIGUOUS_VERIFIED,ambiguous.evidence); assertNull(ambiguous.selected)
        val both=verify(listOf(a.copy(selected=true),b.copy(selected=true)),before,before)
        assertEquals(TeachingVerification.AMBIGUOUS_VERIFIED,both.evidence); assertNull(both.selected)
    }
    @Test fun duplicateResourceIdsStillPresentCannotMasqueradeAsDisappearedTargets() {
        val a=node(); val b=node().copy(nodeId="other",childIndexPath=listOf(1))
        assertEquals(TeachingEffectResult.NOT_YET,verify(listOf(a,b)+navigation(),listOf(a,b),listOf(a,b)).result)
    }
    @Test fun repeatedIdsCanBeAttributedWithUnchangedLocalIdentity() {
        val a=node(); val b=node().copy(nodeId="other",childIndexPath=listOf(1),text="Other option")
        val effect=verify(listOf(a,b.copy(selected=true)),listOf(a,b),listOf(a,b))
        assertEquals(TeachingEffectResult.VERIFIED,effect.result); assertEquals(b,effect.selected)
    }
    @Test fun noCredibleCandidateOrForeignStateFailsClosed() {
        assertEquals(TeachingEffectResult.NOT_YET,verify(navigation(),candidates=emptyList()).result)
        val foreign=AccessibilitySnapshot("f","foreign",time,pkg,pkg,"Window",SnapshotTrigger.MANUAL_REQUEST,
            listOf(node()),listOf(node()),snapshot().screenSignature,snapshot().metrics)
        assertEquals(TeachingEffectResult.FAILED_OR_UNATTRIBUTED,TeachingEffectVerifier.verify(ActionType.CLICK,listOf(node()),snapshot(),foreign,false,false).result)
    }
    @Test fun uniqueActionClickNodeIsChosenWhilePeersForceGesture() {
        assertEquals(node(),TeachingTransportPolicy.clickTarget(tap,snapshot()))
        assertNull(TeachingTransportPolicy.clickTarget(tap,snapshot(listOf(node("a"),node("b",listOf(1))))))
    }
    @Test fun actionableLeafUnderAncestorsIsDeterministicButCompetingPeerIsNot() {
        val parent=node("parent",emptyList()); val leaf=node("leaf",listOf(0))
        assertEquals(leaf,TeachingTransportPolicy.clickTarget(tap,snapshot(listOf(parent,leaf))))
        assertNull(TeachingTransportPolicy.clickTarget(tap,snapshot(listOf(parent,leaf,node("peer",listOf(1))))))
    }
    @Test fun unsupportedHiddenDisabledSensitiveForeignAndNonTapTargetsCannotUseActionClick() {
        for (candidate in listOf(node().copy(supportedActions=emptyList()),node().copy(visibleToUser=false),node().copy(enabled=false),
            node().copy(password=true),node().copy(packageName="example.other")))
            assertNull(TeachingTransportPolicy.clickTarget(tap,snapshot(listOf(candidate))))
        assertNull(TeachingTransportPolicy.clickTarget(tap.copy(kind=GestureKind.LONG_PRESS),snapshot()))
    }
    @Test fun acceptedSemanticClickNeverRunsGestureFallback() {
        var semantic=0; var gesture=0; val completed=mutableListOf<Boolean>()
        TeachingTapTransport.forward(node(),{semantic++;TeachingClickTransport.ACCEPTED},{gesture++},completed::add)
        assertEquals(1,semantic); assertEquals(0,gesture); assertEquals(listOf(true),completed)
    }
    @Test fun rejectedSemanticClickRunsOnlyOneGestureFallback() {
        var semantic=0; var gesture=0; val completed=mutableListOf<Boolean>()
        TeachingTapTransport.forward(node(),{semantic++;TeachingClickTransport.REJECTED},{gesture++},completed::add)
        assertEquals(1,semantic); assertEquals(1,gesture); assertTrue(completed.isEmpty())
    }
    @Test fun unavailableSemanticTargetFallsBackButSafetyBlockDoesNot() {
        var semantic=0; var gesture=0; val completed=mutableListOf<Boolean>()
        TeachingTapTransport.forward(null,{semantic++;TeachingClickTransport.ACCEPTED},{gesture++},completed::add)
        assertEquals(0,semantic); assertEquals(1,gesture)
        TeachingTapTransport.forward(node(),{semantic++;TeachingClickTransport.BLOCKED},{gesture++},completed::add)
        assertEquals(1,semantic); assertEquals(1,gesture); assertEquals(listOf(false),completed)
    }
    private class Port:TeachingRelayPort {
        val callbacks=mutableListOf<(Boolean)->Unit>()
        override fun removeOverlay()=true
        override fun relay(token:String,gesture:PhysicalGesture,completed:(Boolean)->Unit) { callbacks.add(completed) }
    }
    @Test fun acceptedTransportAndUnrelatedFeedChangeTimeoutRetainsExplicitEffectReview() {
        for (transport in listOf(TeachingTransport.ACTION_CLICK,TeachingTransport.GESTURE)) {
            val p=Port(); val d=ObservationDiagnostics(); val t=TeachingCoordinator(p,{time},{time},d)
            t.start(session); t.snapshot(snapshot()); t.gesture(tap,snapshot()); t.transportStarted(t.token!!,transport)
            p.callbacks.single()(true); time++
            t.snapshot(snapshot(listOf(node().copy(text="Feed churn")),"text-churn"))
            assertEquals(0,t.count); assertEquals(TeachingState.WAITING_AFTER,t.state)
            time++; t.snapshot(snapshot(listOf(node(),node("unrelated",listOf(1))),"count-churn"))
            assertEquals(0,t.count); assertEquals(TeachingState.WAITING_AFTER,t.state)
            assertEquals(TeachingTransportResult.EFFECT_UNVERIFIED,d.teachingTransport.lastTeachingTransportResult)
            time+=3_000; t.snapshot(snapshot(id="timeout"))
            assertEquals(TeachingState.WAITING_DIRECT_RETRY,t.state); assertEquals(0,t.count)
            time+=4_000; t.snapshot(snapshot(id="direct-timeout"))
            assertEquals(TeachingState.ARMING,t.state); assertTrue(t.active); assertEquals(1,t.count)
            val retry=t.message; assertTrue(retry.startsWith("Effect not verified automatically"))
            repeat(3) { time++; t.snapshot(snapshot(id="ready-$it")); assertEquals(retry,t.message) }
            t.snapshot(null); time++; t.snapshot(snapshot(id="resumed")); assertEquals(retry,t.message)
            assertEquals(TeachingTransport.DIRECT_PHYSICAL_RETRY,d.teachingTransport.lastTeachingTransport)
            assertEquals(TeachingTransportResult.RETRY,d.teachingTransport.lastTeachingTransportResult)
            t.gesture(tap,snapshot()); assertEquals("Processing…",t.message)
        }
    }
    @Test fun verificationDiagnosticsRecordAttributableSuccess() {
        val p=Port(); val d=ObservationDiagnostics(); val t=TeachingCoordinator(p,{time},{time},d)
        t.start(session); t.snapshot(snapshot()); t.gesture(tap,snapshot()); t.transportStarted(t.token!!,TeachingTransport.ACTION_CLICK)
        p.callbacks.single()(true); time++; t.snapshot(snapshot(listOf(node().copy(selected=true)),"after"))
        assertEquals(1,t.count); assertEquals(TeachingTransportResult.VERIFIED,d.teachingTransport.lastTeachingTransportResult)
        assertEquals(TeachingVerification.TARGET_STATE_CHANGE,d.teachingTransport.lastTeachingVerification)
    }
    @Test fun semanticTransportCandidateMustBelongToOriginalDemonstrationAndToken() {
        val p=Port(); val t=TeachingCoordinator(p,{time},{time})
        t.start(session); t.snapshot(snapshot()); t.gesture(tap,snapshot())
        assertTrue(t.transportCandidateMatches(t.token!!,node()))
        assertFalse(t.transportCandidateMatches("stale",node()))
        assertFalse(t.transportCandidateMatches(t.token!!,node("replacement")))
        assertFalse(t.transportCandidateMatches(t.token!!,node().copy(bounds=NodeBounds(40,40,180,90))))
        p.callbacks.single()(false); assertFalse(t.transportCandidateMatches(t.token!!,node()))
    }
    @Test fun transportDiagnosticsAreEnumsOnlyAndHaveNoPersistenceCodec() {
        assertEquals(4,TeachingTransportDiagnostic::class.java.declaredFields.count { !it.isSynthetic })
        assertTrue(TeachingTransportDiagnostic::class.java.declaredFields.filterNot { it.isSynthetic }.all { it.type.isEnum || it.type == Boolean::class.javaPrimitiveType })
        assertThrows(SerializationException::class.java) { serializer<TeachingTransportDiagnostic>() }
        val encoded=StorageCodec.encode(StoreEnvelope(flows=emptyList(),recentRuns=emptyList()))
        assertFalse(encoded.contains("TeachingTransport")); assertFalse(encoded.contains("TeachingVerification"))
    }
}
