package com.echoflow.accessibility

import com.echoflow.flow.ActionType
import com.echoflow.recording.*
import org.junit.Assert.*
import org.junit.Test

class TeachingEditableNavigationTest {
    private val pkg = "example.target"
    private var time = 1_000L
    private val session = AccessibilitySessionState.Active("session",pkg,1)
    private fun node(id: String = "entry", path: List<Int> = listOf(0)) = UiNodeDescriptor(
        id,pkg,"Button","$pkg:id/$id","Ordinary label",null,NodeBounds(30,30,200,100),
        true,true,false,false,false,true,path,supportedActions=listOf(16))
    // Outside both the demonstrated card's bounds and its descendant path.
    private fun editor(id: String = "editor") = node(id,listOf(2)).copy(className="EditText",
        editable=true,focused=true,clickable=false,supportedActions=emptyList(),bounds=NodeBounds(20,250,400,350))
    private fun snapshot(nodes: List<UiNodeDescriptor> = listOf(node()), id: String = "before",
        window: String = "Window", at: Long = time, sessionId: String = session.sessionId,
        foreground: String = pkg, reason: IncompleteReason? = null): AccessibilitySnapshot {
        val metrics = SnapshotMetrics(1,nodes.size,nodes.size,nodes.size,1,true,reason != null,listOfNotNull(reason),
            SnapshotTrigger.MANUAL_REQUEST,at,nodes.size,nodes.size,0,nodes.size,0)
        return AccessibilitySnapshot(id,sessionId,at,pkg,foreground,window,SnapshotTrigger.MANUAL_REQUEST,
            nodes,nodes,ScreenSignature(pkg,window,nodes.mapNotNull { it.viewIdResourceName },emptyList()),metrics)
    }
    private fun verify(after: List<UiNodeDescriptor>, before: List<UiNodeDescriptor> = listOf(node()),
        imeBefore: Boolean = false, imeAfter: Boolean = false, window: String = "Window") =
        TeachingEffectVerifier.verify(ActionType.CLICK,listOf(node()),snapshot(before),
            snapshot(after,"after",window),imeBefore,imeAfter)

    @Test fun disappearingEntryCardAndOneNewEditorVerifyWithoutSpatialContainment() {
        val effect = verify(listOf(editor()))
        assertEquals(TeachingEffectResult.VERIFIED,effect.result)
        assertEquals(TeachingVerification.EDITABLE_FOCUSED,effect.evidence)
        assertEquals(node(),effect.selected)
    }
    @Test fun materialStructuralNavigationVerifiesWithEntryStillPresent() {
        val effect = verify(listOf(node(),editor(),node("toolbar",listOf(3)),node("results",listOf(4))))
        assertEquals(TeachingEffectResult.VERIFIED,effect.result)
        assertEquals(TeachingVerification.EDITABLE_FOCUSED,effect.evidence)
    }
    @Test fun applicationWindowChangeVerifiesWithEntryStillPresent() {
        assertEquals(TeachingEffectResult.VERIFIED,verify(listOf(node(),editor()),window="EditorWindow").result)
    }
    @Test fun newImeClassifiesNewScreenAsImeActivated() {
        assertEquals(TeachingVerification.IME_ACTIVATED,verify(listOf(editor()),imeAfter=true).evidence)
        assertEquals(TeachingVerification.EDITABLE_FOCUSED,verify(listOf(editor()),imeBefore=true,imeAfter=true).evidence)
    }
    @Test fun unrelatedEditableFocusWithoutNavigationCannotVerify() {
        assertEquals(TeachingEffectResult.NOT_YET,verify(listOf(node(),editor()),imeAfter=true).result)
        assertEquals(TeachingEffectResult.NOT_YET,verify(listOf(node().copy(text="Changed"),editor())).result)
    }
    @Test fun multipleNewFocusedEditorsCannotSupplyUniqueNavigationEvidence() {
        assertEquals(TeachingEffectResult.NOT_YET,verify(listOf(editor(),editor("other"))).result)
        assertEquals(TeachingEffectResult.NOT_YET,verify(listOf(editor(),editor("other"),node("results")),window="EditorWindow").result)
    }
    @Test fun passwordAndSensitiveInputTypesNeverSupplyNewEditorEvidence() {
        for (edit in listOf(editor().copy(password=true),editor().copy(inputType=0x81),editor().copy(inputType=0x12))) {
            assertEquals(TeachingEffectResult.NOT_YET,verify(listOf(edit)).result)
            assertEquals(TeachingEffectResult.NOT_YET,verify(listOf(edit,node("toolbar"),node("results")),window="EditorWindow").result)
        }
    }
    @Test fun safetyHandoffElsewhereBlocksNewEditorNavigationEvidence() {
        assertEquals(TeachingEffectResult.NOT_YET,verify(listOf(editor(),node("notice",listOf(3)).copy(text="Payment"))).result)
    }
    @Test fun existingSemanticEditorCannotCountAsNewEvenWithChangedPositionAndLabel() {
        val old = editor().copy(focused=false)
        assertEquals(TeachingEffectResult.NOT_YET,verify(listOf(editor().copy(text="Changed")),listOf(node(),old)).result)
    }
    @Test fun repeatedSemanticIdsInBeforeFailClosedEvenWhenLocalMatchIsAmbiguous() {
        val old = editor().copy(focused=false,bounds=NodeBounds(1,400,200,450))
        val duplicate = old.copy(nodeId="duplicate",childIndexPath=listOf(3),text="Other")
        assertEquals(TeachingEffectResult.NOT_YET,verify(listOf(editor()),listOf(node(),old,duplicate)).result)
    }
    @Test fun previouslyFocusedOrdinaryEditorPreventsNewScreenFocusAttribution() {
        assertEquals(TeachingEffectResult.NOT_YET,verify(listOf(editor()),listOf(node(),editor("previous"))).result)
    }
    @Test fun hiddenDisabledAndUnfocusedEditorsDoNotVerify() {
        for (edit in listOf(editor().copy(visibleToUser=false),editor().copy(enabled=false),editor().copy(focused=false)))
            assertEquals(TeachingEffectResult.NOT_YET,verify(listOf(edit)).result)
    }
    @Test fun smallResourceDriftDoesNotMeetExistingStructuralThreshold() {
        assertEquals(TeachingEffectResult.NOT_YET,verify(listOf(node(),editor(),node("extra",listOf(3)))).result)
    }
    @Test fun foreignSessionAndIncompleteSnapshotsCannotVerifyNewEditor() {
        for (invalid in listOf(snapshot(listOf(editor()),"after",sessionId="other"),
            snapshot(listOf(editor()),"after",foreground="other"),
            snapshot(listOf(editor()),"after",reason=IncompleteReason.NODE_UNAVAILABLE)))
            assertEquals(TeachingEffectResult.FAILED_OR_UNATTRIBUTED,
                TeachingEffectVerifier.verify(ActionType.CLICK,listOf(node()),snapshot(),invalid,false,false).result)
    }
    private class Port : TeachingRelayPort {
        val callbacks = mutableListOf<(Boolean)->Unit>()
        override fun removeOverlay() = true
        override fun relay(token: String, gesture: PhysicalGesture, completed: (Boolean)->Unit) { callbacks.add(completed) }
    }
    private val port = Port()
    private val diagnostics = ObservationDiagnostics()
    private val teacher = TeachingCoordinator(port,{time},{time},diagnostics)
    private val tap = PhysicalGesture(listOf(TouchPoint(100f,60f,0),TouchPoint(100f,60f,100)),GestureKind.TAP)
    private fun begin(): Long {
        teacher.start(session); teacher.snapshot(snapshot()); assertTrue(teacher.gesture(tap,snapshot()))
        time += 80
        assertTrue(teacher.relayDispatching(teacher.token!!,snapshot(id="dispatch-before")))
        return teacher.transportStarted(teacher.token!!,TeachingTransport.GESTURE)!!.also {
            teacher.transportAccepted(teacher.token!!,it,true)
        }
    }
    private fun complete(generation: Long) {
        teacher.transportCallbackObserved(teacher.token!!,generation); port.callbacks.single()(true)
    }
    @Test fun completedGestureNewScreenUpdatesVerifiedDiagnosticsAndRecordsExactlyOnce() {
        val generation = begin(); time++; complete(generation)
        time++; val after = snapshot(listOf(editor()),"after")
        teacher.snapshot(after,true)
        assertEquals(1,teacher.count)
        assertEquals(TeachingTransportResult.VERIFIED,diagnostics.teachingTransport.lastTeachingTransportResult)
        assertEquals(TeachingVerification.IME_ACTIVATED,diagnostics.teachingTransport.lastTeachingVerification)
        repeat(3) { time++; teacher.snapshot(after); port.callbacks.single()(true) }
        assertEquals(1,teacher.count)
    }
    @Test fun fastNewScreenRemainsBufferedUntilSuccessfulCallbackThenRecordsOnce() {
        val generation = begin(); time++; teacher.snapshot(snapshot(listOf(editor()),"fast"),false)
        assertEquals(0,teacher.count)
        time++; complete(generation)
        assertEquals(1,teacher.count)
        assertEquals(TeachingTransportResult.VERIFIED,diagnostics.teachingTransport.lastTeachingTransportResult)
        assertTrue(diagnostics.teachingTransport.effectObservedBeforeCallback)
        port.callbacks.single()(true); assertEquals(1,teacher.count)
    }
    @Test fun preDispatchAndExpiredNewScreenEvidenceNeverRecord() {
        val old = snapshot(listOf(editor()),"old")
        val generation = begin(); time++; complete(generation)
        teacher.snapshot(old); assertEquals(0,teacher.count)
        time += 3_000; teacher.snapshot(snapshot(listOf(editor()),"expired"))
        assertEquals(0,teacher.count); assertEquals(TeachingState.WAITING_DIRECT_RETRY,teacher.state)
        teacher.prepareReview(); assertEquals(1,teacher.effectReviews().size)
    }
    @Test fun directPhysicalRetryUsesSameNavigationEvidenceAndRecordsOnce() {
        begin(); port.callbacks.single()(false)
        assertEquals(TeachingState.WAITING_DIRECT_RETRY,teacher.state)
        time++; teacher.snapshot(snapshot(listOf(editor()),"physical-after"),true)
        assertEquals(1,teacher.count)
        assertEquals(TeachingTransport.DIRECT_PHYSICAL_RETRY,diagnostics.teachingTransport.lastTeachingTransport)
        assertEquals(TeachingTransportResult.VERIFIED,diagnostics.teachingTransport.lastTeachingTransportResult)
        time++; teacher.snapshot(snapshot(listOf(editor()),"duplicate")); assertEquals(1,teacher.count)
    }
}
