package com.echoflow

import com.echoflow.accessibility.*
import com.echoflow.ai.*
import com.echoflow.flow.*
import com.echoflow.intent.*
import com.echoflow.recording.*
import com.echoflow.replay.*
import com.echoflow.reporting.*
import com.echoflow.storage.*
import com.echoflow.safety.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PreDeviceReviewTest {
    private val pkg = "example.target"
    private var time = 1000L
    private val session = AccessibilitySessionState.Active("session", pkg, 1)
    private fun node(id: String, text: String? = id, path: List<Int> = listOf(0), parent: String? = "root") =
        UiNodeDescriptor(id, pkg, "Button", "$pkg:id/$id", text, null, NodeBounds(30,30,200,100),
            true,true,false,false,false,true,path,parentNodeId=parent,supportedActions=listOf(16))
    private fun pattern(id: String) = ScreenSignature(pkg,"Window",listOf("$pkg:id/$id"),emptyList())
    private fun snapshot(id: String, nodes: List<UiNodeDescriptor>): AccessibilitySnapshot {
        val m = SnapshotMetrics(1,nodes.size,nodes.size,nodes.size,1,true,false,emptyList(),SnapshotTrigger.MANUAL_REQUEST,time,nodes.size,nodes.size,0,nodes.size,0)
        return AccessibilitySnapshot(id,session.sessionId,time,pkg,pkg,"Window",SnapshotTrigger.MANUAL_REQUEST,nodes,nodes,
            ScreenSignature(pkg,"Window",nodes.mapNotNull { it.viewIdResourceName },emptyList()),m)
    }
    private fun action(n: UiNodeDescriptor, before: String, after: String, type: ActionType = ActionType.CLICK,
        context: List<UiNodeDescriptor> = emptyList(), input: String? = null) = DemonstratedAction(type,listOf(n),n,pattern(before),pattern(after),input,true,context=context)
    private fun compile(e: List<DemonstratedAction>) = TeachingCompiler.compile("Find a sample",pkg,e,pattern("boundary"),TerminalKind.USER_HANDOFF)
    private class Port : PlatformActionPort {
        val requests = mutableListOf<ActionRequest>()
        override fun dispatch(request: ActionRequest, complete: (Boolean) -> Unit) { requests.add(request); complete(true) }
    }
    private class Relay : TeachingRelayPort {
        override fun removeOverlay() = true
        override fun relay(token: String, gesture: PhysicalGesture, completed: (Boolean) -> Unit) = completed(true)
    }
    @Test fun actionableLeafResolvesOverlappingParent() {
        val parent=node("parent",path=emptyList()); val child=node("child",path=listOf(0),parent="parent")
        assertEquals(child,DemonstrationResolution.resolve(ActionType.CLICK,listOf(parent,child),emptyList()))
    }
    @Test fun afterSelectionDisambiguatesCrediblePeers() {
        val a=node("a"); val b=node("b",path=listOf(1))
        assertEquals(b,DemonstrationResolution.resolve(ActionType.CLICK,listOf(a,b),listOf(a,b.copy(selected=true))))
    }
    @Test fun tiedPeersNeedHumanConfirmationAndCanSave() {
        val t=TeachingCoordinator(Relay(),{time},{time}); t.start(session)
        val a=node("a"); val b=node("b",path=listOf(1))
        val before=snapshot("before",listOf(a,b)); t.snapshot(before)
        assertTrue(t.gesture(PhysicalGesture(listOf(TouchPoint(100f,60f,0),TouchPoint(100f,60f,100)),GestureKind.TAP),before))
        time++
        t.snapshot(snapshot("after",listOf(node("done"),node("new_context"),node("new_toolbar"))))
        val review=t.prepareReview(); assertEquals(TeachingState.REVIEWING,t.state); assertNull(t.token)
        assertEquals(2,review.single().labels.size)
        t.confirmTarget(review.single().stepIndex,1)
        val f=t.review("Open chosen control",TerminalKind.COMPLETION)
        assertEquals(SelectorValue.Literal("$pkg:id/b"),f.steps.single().selectors.first().target.resourceId)
        assertEquals(f,StorageCodec.decode(StorageCodec.encode(StoreEnvelope(flows=listOf(f),recentRuns=emptyList()))).flows.single())
    }
    @Test fun nonActionableContainerIsNotTarget() {
        val a=node("a"); assertEquals(a,DemonstrationResolution.resolve(ActionType.CLICK,listOf(a,node("container").copy(clickable=false)),emptyList()))
    }
    private fun inputFlow(): Flow {
        val edit=node("query","Alpha").copy(editable=true,clickable=false)
        return compile(listOf(action(edit,"query","query",ActionType.SET_TEXT,input="Alpha"),action(node("item","Alpha"),"item","done")))
    }
    @Test fun changedInputPropagatesThroughEveryLaterSelectorAndReplay() {
        val f=inputFlow(); val slot=f.slots.single(); val p=Port(); val out=mutableListOf<RunLog>()
        assertEquals(listOf("step0","step1"),slot.boundStepIds)
        assertTrue(f.steps[1].selectors.all { it.target.text == SelectorValue.SlotReference(slot.id) })
        val r=ReplayCoordinator(p,{time},{time},out::add); r.start(f,session,mapOf(slot.id to "Beta"))
        val edit=node("query","").copy(editable=true,clickable=false)
        r.tick(snapshot("edit",listOf(edit))); assertEquals("Beta",p.requests.single().input)
        r.tick(snapshot("typed",listOf(edit.copy(text="Beta"))))
        r.tick(snapshot("results",listOf(node("item","Beta"),node("old","Alpha",listOf(1)))))
        assertEquals("Beta",p.requests.last().node?.text)
        assertFalse(f.steps[1].selectors.any { it.target.text == SelectorValue.Literal("Alpha") })
    }
    @Test fun sameResourceWithWrongEntityCannotMatchChangedSlot() {
        val f=inputFlow(); assertEquals(Selection.Unresolved,SelectorResolver.resolve(f.steps[1].selectors,
            snapshot("wrong",listOf(node("item","Alpha"))),mapOf(f.slots.single().id to "Beta")))
    }
    @Test fun siblingAnchorAlsoBindsDemonstratedValue() {
        val input=action(node("query","Alpha").copy(editable=true),"query","query",ActionType.SET_TEXT,input="Alpha")
        val chosen=action(node("choose","Select"),"choose","done").copy(anchors=listOf(node("label","Alpha")))
        val f=compile(listOf(input,chosen))
        assertTrue(f.steps.last().selectors.all { it.anchor?.criteria?.text == SelectorValue.SlotReference(f.slots.single().id) })
    }
    private fun collection(): List<UiNodeDescriptor> {
        val root=node("results",path=emptyList(),parent=null).copy(className="androidx.recyclerview.widget.RecyclerView",clickable=false,scrollable=true)
        val a=node("card","Result Alpha",listOf(0),"results")
        val b=node("card","Result Second",listOf(1),"results").copy(nodeId="second")
        return listOf(root,a,b)
    }
    @Test fun firstRepeatedResultCompilesOrdinalAndResolvesNewQuery() {
        val nodes=collection(); val edit=node("query","Alpha").copy(editable=true)
        val f=compile(listOf(action(edit,"query","query",ActionType.SET_TEXT,input="Alpha"),
            action(nodes[1],"results","done",context=nodes)))
        val selector=f.steps.last().selectors.single(); assertEquals(0,selector.ordinal); assertEquals(SelectorRung.ORDINAL,selector.rung)
        assertNull(selector.target.text)
        val changed=nodes.map { if(it.nodeId=="card") it.copy(text="Result Beta") else it }
        val p=Port(); val r=ReplayCoordinator(p,{time},{time},{ }); r.start(f,session,mapOf(f.slots.single().id to "Beta"))
        r.tick(snapshot("input",listOf(edit.copy(text="Beta"))))
        r.tick(snapshot("newResults",changed)); assertEquals("Result Beta",p.requests.single().node?.text)
    }
    @Test fun arbitraryFirstChildDoesNotBecomeOrdinal() {
        val nodes=collection().map { if(it.nodeId=="results") it.copy(scrollable=false,className="Layout") else it }
        val f=compile(listOf(action(nodes[1],"results","done",context=nodes)))
        assertTrue(f.steps.single().selectors.none { it.ordinal != null })
    }
    @Test fun secondRepeatedChildDoesNotBecomeFirst() {
        val nodes=collection(); val f=compile(listOf(action(nodes.last(),"results","done",context=nodes)))
        assertTrue(f.steps.single().selectors.none { it.ordinal != null })
    }
    @Test fun nestedHomogeneousCardsLearnFirstActionableResult() {
        val root=collection().first()
        val card=node("card",path=listOf(0),parent="results").copy(clickable=false,className="Card")
        val second=card.copy(nodeId="card2",childIndexPath=listOf(1))
        val first=node("title","Result Alpha",listOf(0,0),"card")
        val next=first.copy(nodeId="next",text="Result Other",parentNodeId="card2",childIndexPath=listOf(1,0))
        val f=compile(listOf(action(first,"results","done",context=listOf(root,card,first,second,next))))
        assertEquals(0,f.steps.single().selectors.single().ordinal)
        assertEquals("title",(SelectorResolver.resolve(f.steps.single().selectors,snapshot("changed",listOf(root,card,first.copy(text="Result Beta"),second,next)),emptyMap()) as Selection.Unique).node.nodeId)
    }
    @Test fun heterogeneousCardTemplatesDoNotLearnOrdinal() {
        val nodes=collection()+node("extra",path=listOf(1,0),parent="second")
        val f=compile(listOf(action(nodes[1],"results","done",context=nodes)))
        assertTrue(f.steps.single().selectors.none { it.ordinal!=null }); assertFalse(f.steps.single().requiresUserConfirmation)
    }
    @Test fun namedNestedCollectionDoesNotRequireConfirmation() {
        val root=collection().first(); val card=node("card",path=listOf(0),parent="results").copy(clickable=false,className="Card")
        val target=node("title","Result",listOf(0,0),"card")
        val f=compile(listOf(action(target,"results","done",context=listOf(root,card,target))))
        assertFalse(f.steps.single().requiresUserConfirmation); assertTrue(f.steps.single().selectors.none { it.ordinal!=null })
    }
    @Test fun collectionContextBudgetCannotSilentlyRemoveReviewRequirement() {
        val target=node("title",null)
        val f=compile(listOf(action(target,"results","done").copy(collectionObserved=true)))
        assertTrue(f.steps.single().requiresUserConfirmation); assertTrue(f.steps.single().selectors.none { it.ordinal!=null })
    }
    @Test fun ambiguousResourceFallsThroughToUniqueText() {
        val nodes=collection()
        val result=SelectorResolver.resolve(TeachingCompiler.selectors(nodes.last(),pkg),snapshot("items",nodes),emptyMap()) as Selection.Unique
        assertEquals(SelectorRung.TEXT,result.rung); assertEquals(nodes.last(),result.node)
    }
    @Test fun ambiguousContainerFallsThroughToUniqueAnchor() {
        val a=node("control","Choose",listOf(0),"row1")
        val b=a.copy(nodeId="second",childIndexPath=listOf(1),parentNodeId="row2")
        val label=node("label","Chosen context",listOf(1,0),"row2").copy(clickable=false)
        val target=NodeCriteria(text=SelectorValue.Literal("Choose"))
        val early=Selector(SelectorRung.RESOURCE_ID,pkg,target,container=NodeCriteria(text=SelectorValue.Literal("Choose")))
        val later=Selector(SelectorRung.ANCHORED,pkg,target,anchor=SelectorAnchor(NodeCriteria(text=SelectorValue.Literal("Chosen context")),AnchorRelation.SAME_ROW))
        assertEquals(b,(SelectorResolver.resolve(listOf(early,later),snapshot("items",listOf(a,b,label)),emptyMap()) as Selection.Unique).node)
    }
    @Test fun ambiguousAnchorFallsThroughAndAllAmbiguityIsRetained() {
        val a=node("control","Choose"); val b=a.copy(nodeId="second",childIndexPath=listOf(1))
        val label=node("label","Context").copy(clickable=false)
        val early=Selector(SelectorRung.RESOURCE_ID,pkg,NodeCriteria(text=SelectorValue.Literal("Choose")),
            anchor=SelectorAnchor(NodeCriteria(text=SelectorValue.Literal("Context")),AnchorRelation.SAME_ROW))
        val unique=Selector(SelectorRung.TEXT,pkg,NodeCriteria(text=SelectorValue.Literal("Context"),resourceId=SelectorValue.Literal("$pkg:id/label")))
        val nodes=listOf(a,b,label,label.copy(nodeId="otherLabel",viewIdResourceName="$pkg:id/other"))
        assertEquals(label,(SelectorResolver.resolve(listOf(early,unique),snapshot("items",nodes),emptyMap()) as Selection.Unique).node)
        assertEquals(Selection.Ambiguous,SelectorResolver.resolve(listOf(early,unique.copy(target=NodeCriteria(text=SelectorValue.Literal("Choose")))),snapshot("items",nodes),emptyMap()))
        assertEquals(Selection.Ambiguous,SelectorResolver.resolve(listOf(early,unique.copy(target=NodeCriteria(text=SelectorValue.Literal("Absent")))),snapshot("items",nodes),emptyMap()))
    }
    @Test fun secondNamedCollectionItemReplaysUnattended() {
        val nodes=collection(); val f=compile(listOf(action(nodes.last(),"results","done",context=nodes)))
        assertFalse(f.steps.single().requiresUserConfirmation)
        val p=Port(); val out=mutableListOf<RunLog>(); val r=ReplayCoordinator(p,{time},{time},out::add)
        r.start(f,session,emptyMap()); r.tick(snapshot("items",nodes))
        assertEquals(nodes.last(),p.requests.single().node)
        r.tick(snapshot("done",listOf(node("done")))); r.tick(snapshot("boundary",listOf(node("boundary"))))
        assertEquals(TerminalState.COMPLETED_TO_BOUNDARY,out.single().terminalState)
    }
    @Test fun anonymousRepeatedControlCannotReplaySilently() {
        val nodes=collection().map { if(it.clickable) it.copy(text=null) else it }
        val f=compile(listOf(action(nodes.last(),"results","done",context=nodes)))
        assertTrue(f.steps.single().requiresUserConfirmation)
        val p=Port(); val out=mutableListOf<RunLog>(); val r=ReplayCoordinator(p,{time},{time},out::add)
        r.start(f,session,emptyMap()); r.tick(snapshot("items",nodes))
        assertTrue(p.requests.isEmpty()); assertEquals(TerminalState.ASKED_USER,out.single().terminalState)
    }
    @Test fun currentDuplicateNamesStillAskUser() {
        val nodes=collection(); val f=compile(listOf(action(nodes.last(),"results","done",context=nodes)))
        val p=Port(); val out=mutableListOf<RunLog>(); val r=ReplayCoordinator(p,{time},{time},out::add)
        r.start(f,session,emptyMap()); r.tick(snapshot("items",nodes.map { if(it.clickable) it.copy(text=nodes.last().text) else it }))
        assertTrue(p.requests.isEmpty()); assertEquals(TerminalState.ASKED_USER,out.single().terminalState)
    }
    @Test fun slotTextContainmentIsUniqueAndLiteralsStayExact() {
        val s=Selector(SelectorRung.TEXT,pkg,NodeCriteria(text=SelectorValue.SlotReference("item")))
        val slots=mapOf("item" to "  Farmhouse, PIZZA ")
        val n=node("item","Farmhouse")
        assertEquals(n,(SelectorResolver.resolve(listOf(s),snapshot("items",listOf(n)),slots) as Selection.Unique).node)
        assertEquals(Selection.Ambiguous,SelectorResolver.resolve(listOf(s),snapshot("items",listOf(n,n.copy(nodeId="other",text="Farmhouse pizza"))),slots))
        assertEquals(Selection.Unresolved,SelectorResolver.resolve(listOf(s.copy(target=NodeCriteria(text=SelectorValue.Literal("Farmhouse pizza")))),snapshot("items",listOf(n)),slots))
        assertFalse(SelectorResolver.matches(n,NodeCriteria(resourceId=SelectorValue.SlotReference("item")),slots))
        assertFalse(SelectorResolver.matches(n.copy(text="Farm"),s.target,slots))
        assertFalse(SelectorResolver.matches(n.copy(text="pizza"),s.target,slots))
    }
    @Test fun slotBoundAnchorAndDescriptionUseSemanticText() {
        val target=node("choose","Choose",parent="row")
        val label=node("label","Farmhouse",parent="row").copy(clickable=false)
        val s=Selector(SelectorRung.ANCHORED,pkg,NodeCriteria(text=SelectorValue.Literal("Choose")),
            anchor=SelectorAnchor(NodeCriteria(text=SelectorValue.SlotReference("item")),AnchorRelation.SAME_ROW))
        val slots=mapOf("item" to "Farmhouse pizza")
        assertEquals(target,(SelectorResolver.resolve(listOf(s),snapshot("items",listOf(target,label)),slots) as Selection.Unique).node)
        assertTrue(SelectorResolver.matches(target.copy(contentDescription="Farmhouse"),NodeCriteria(contentDescription=SelectorValue.SlotReference("item")),slots))
    }
    @Test fun intentProjectionPreservesTwoSafeSlotIdentitiesOnly() {
        val f=inputFlow().copy(slots=listOf(
            Slot("input0","Context",SlotType.TEXT,demonstratedValue="Market Alpha",semanticRole="context"),
            Slot("input3","Item",SlotType.TEXT,demonstratedValue="Item Beta",semanticRole="query"),
            Slot("secret","Secret",SlotType.TEXT,sensitive=true,demonstratedValue="hidden sensitive value"),
            Slot("unsafe","Value",SlotType.TEXT,demonstratedValue="123456"),
            Slot("auth","Value",SlotType.TEXT,demonstratedValue="authentication token")))
        val request=PrivacyProjection.intent("Find Item Gamma at Market Alpha",listOf(f))
        val slots=request.availableFlows.single().slots
        assertEquals("Market Alpha",slots.first { it.id=="input0" }.demonstratedValue)
        assertEquals("context",slots.first { it.id=="input0" }.semanticRole)
        assertEquals("Item Beta",slots.first { it.id=="input3" }.demonstratedValue)
        assertEquals("query",slots.first { it.id=="input3" }.semanticRole)
        assertEquals(SlotSynthesis.NONE,slots.first().synthesis)
        assertFalse(slots.any { it.id=="secret" }); assertNull(slots.first { it.id=="unsafe" }.demonstratedValue)
        assertNull(slots.first { it.id=="auth" }.demonstratedValue)
        assertTrue(GeminiAiProvider.validate(GeminiIntentProposal(IntentKind.MATCH,f.id,listOf(ProposedSlot("invented","Value")),emptyList(),emptyList(),""),request) is IntentDecision.Unknown)
    }
    @Test fun checkoutAloneAllowsButCredentialsAndLearnedBoundaryHandoff() {
        fun gate(text: String, terminal: TerminalCondition?=null)=SafetyGate.evaluate(snapshot("screen",listOf(node("boundary",text))),session.sessionId,pkg,time,terminal)
        assertEquals(SafetyDecision.ALLOW,gate("Checkout"))
        for(text in listOf("Pay now","password","OTP","authentication","card number","CVV","place order"))
            assertEquals(SafetyDecision.HANDOFF,gate(text))
        assertEquals(SafetyDecision.HANDOFF,gate("Checkout",TerminalCondition(TerminalKind.USER_HANDOFF,pattern("boundary"))))
    }
    @Test fun runtimeSignalsBoundaryBeforeSessionEndOnly() {
        val events=mutableListOf<String>()
        val log=RunLog(id="run",flowId=null,startedAtEpochMs=time,endedAtEpochMs=time,
            terminalState=TerminalState.COMPLETED_TO_BOUNDARY,steps=emptyList(),reason=StopReason.CREDENTIAL_BOUNDARY)
        HandoffSignal.notify(log,HandoffSignalPort { events.add("signal") }); events.add("session end")
        assertEquals(listOf("signal","session end"),events)
        events.clear()
        for(state in listOf(TerminalState.COMPLETED,TerminalState.FAILED,TerminalState.CANCELLED,TerminalState.STUCK,TerminalState.ASKED_USER))
            HandoffSignal.notify(log.copy(terminalState=state,reason=null),HandoffSignalPort { events.add("signal") })
        assertTrue(events.isEmpty())
        HandoffSignal.notify(log.copy(terminalState=TerminalState.ASKED_USER),HandoffSignalPort { events.add("signal") })
        assertEquals(listOf("signal"),events)
        HandoffSignal.notify(log,null)
    }
    private fun quantityNodes(value: String="1") = listOf(
        node("region",path=emptyList(),parent=null).copy(clickable=false),
        node("counter",value,listOf(0),"region").copy(clickable=false),node("plus","+",listOf(1),"region"),node("continue","Continue",listOf(2),"region"))
    private fun quantityFlow() = compile(listOf(action(node("open"),"open","region"),
        action(quantityNodes().last(),"region","done",context=quantityNodes())))
    @Test fun inferredCountRunsWithinNormalLearnedRoute() {
        val f=quantityFlow(); val slot=f.slots.single(); assertEquals(SlotSynthesis.STEPPER,slot.synthesis)
        val p=Port(); val reports=mutableListOf<RunLog>(); val r=ReplayCoordinator(p,{time},{time},reports::add)
        r.start(f,session,mapOf(slot.id to "2")); r.tick(snapshot("open",listOf(node("open"))))
        r.tick(snapshot("region",quantityNodes())); r.tick(snapshot("insert",quantityNodes()))
        assertEquals(listOf("open","plus"),p.requests.map { it.node?.nodeId })
        r.tick(snapshot("adjusted",quantityNodes("2"))); r.tick(snapshot("next",quantityNodes("2")))
        assertEquals("continue",p.requests.last().node?.nodeId)
        r.tick(snapshot("done",listOf(node("done")))); r.tick(snapshot("boundary",listOf(node("boundary"))))
        assertEquals(TerminalState.COMPLETED_TO_BOUNDARY,reports.single().terminalState)
        assertEquals(GenericSkill.ADJUST_NUMERIC_VALUE,reports.single().steps.first { it.goalId != null }.skill)
    }
    @Test fun countAlreadySatisfiedSkipsSkill() {
        val f=quantityFlow(); val p=Port(); val r=ReplayCoordinator(p,{time},{time},{ })
        r.start(f,session,mapOf(f.slots.single().id to "2")); r.tick(snapshot("satisfied",quantityNodes("2")))
        r.tick(snapshot("insertion",quantityNodes("2"))); r.tick(snapshot("continue",quantityNodes("2")))
        assertEquals(listOf("continue"),p.requests.map { it.node?.nodeId })
    }
    private fun destinations(selected: String="Home") = listOf(
        node("saved_address",path=emptyList(),parent=null).copy(clickable=false),
        node("home","Home",listOf(0),"saved_address").copy(checked=selected=="Home"),
        node("office","Office",listOf(1),"saved_address").copy(checked=selected=="Office"),
        node("continue","Continue",listOf(2),"saved_address"))
    @Test fun inferredDestinationRunsWithinNormalReplay() {
        val nodes=destinations(); val f=compile(listOf(action(nodes.last(),"saved_address","done",context=nodes)))
        val slot=f.slots.single(); assertEquals("destination",slot.semanticRole)
        val p=Port(); val reports=mutableListOf<RunLog>(); val r=ReplayCoordinator(p,{time},{time},reports::add)
        r.start(f,session,mapOf(slot.id to "Office")); r.tick(snapshot("choose",nodes)); assertEquals("office",p.requests.single().node?.nodeId)
        r.tick(snapshot("selected",destinations("Office"))); r.tick(snapshot("continue",destinations("Office")))
        assertEquals("continue",p.requests.last().node?.nodeId)
        r.tick(snapshot("done",listOf(node("done")))); r.tick(snapshot("boundary",listOf(node("boundary"))))
        assertEquals(TerminalState.COMPLETED_TO_BOUNDARY,reports.single().terminalState)
        assertEquals(GenericSkill.SELECT_DESTINATION,reports.single().steps.first().skill)
    }
    @Test fun missingInsertionScopeAsksWithoutSkillDispatch() {
        val f=quantityFlow(); val p=Port(); val out=mutableListOf<RunLog>(); val r=ReplayCoordinator(p,{time},{time},out::add)
        r.start(f,session,mapOf(f.slots.single().id to "2")); r.tick(snapshot("open",listOf(node("open"))))
        r.tick(snapshot("region",quantityNodes())); r.tick(snapshot("missing",listOf(node("unknown"))))
        assertEquals(TerminalState.ASKED_USER,out.single().terminalState); assertEquals(1,p.requests.size)
    }
    @Test fun insertionCannotBypassUnverifiedGoalDependency() {
        val original=quantityFlow(); val insertion=original.taskTemplate.goals.first { it.insertion!=null }
        val prerequisite=GoalNode("context",GoalPredicate(GoalKind.ENTITY_LOCATED,SelectorValue.Literal("Required context")),allowedSkills=setOf(GenericSkill.ASK_USER))
        val f=original.copy(taskTemplate=original.taskTemplate.copy(goals=original.taskTemplate.goals.map {
            if(it.id==insertion.id) it.copy(dependencies=listOf(prerequisite.id)) else it }+prerequisite))
        val p=Port(); val out=mutableListOf<RunLog>(); val r=ReplayCoordinator(p,{time},{time},out::add)
        r.start(f,session,mapOf(f.slots.single().id to "2")); r.tick(snapshot("alreadyOpen",quantityNodes()))
        r.tick(snapshot("insertion",quantityNodes()))
        assertEquals(TerminalState.ASKED_USER,out.single().terminalState); assertTrue(p.requests.isEmpty())
    }
    @Test fun defaultCountCanSatisfyPrerequisiteForChangedDestination() {
        val count=quantityNodes().dropLast(1).map { it.copy(childIndexPath=listOf(0)+it.childIndexPath) }
        val dest=destinations().map { it.copy(childIndexPath=listOf(1)+it.childIndexPath) }
        val nodes=count+dest
        val f=compile(listOf(action(dest.last(),"saved_address","done",context=nodes)))
        val slot=f.slots.single { it.semanticRole=="destination" }
        val p=Port(); val out=mutableListOf<RunLog>(); val r=ReplayCoordinator(p,{time},{time},out::add)
        r.start(f,session,mapOf(slot.id to "Office")); r.tick(snapshot("insertion",nodes))
        assertEquals("office",p.requests.single().node?.nodeId); assertTrue(out.isEmpty())
    }
    @Test fun arrivalAtBoundaryCannotHideUnmetParameter() {
        val f=quantityFlow(); val p=Port(); val out=mutableListOf<RunLog>(); val r=ReplayCoordinator(p,{time},{time},out::add)
        r.start(f,session,mapOf(f.slots.single().id to "2")); r.tick(snapshot("boundary",listOf(node("boundary"))))
        assertEquals(TerminalState.ASKED_USER,out.single().terminalState); assertEquals(StepState.NOT_DISPATCHED,out.single().steps.last().state)
    }
    @Test fun insertionActionsCannotResetAbsoluteDeadline() {
        val f=quantityFlow(); val p=Port(); val out=mutableListOf<RunLog>(); val r=ReplayCoordinator(p,{time},{time},out::add)
        r.start(f,session,mapOf(f.slots.single().id to "2")); r.tick(snapshot("open",listOf(node("open"))))
        r.tick(snapshot("region",quantityNodes())); r.tick(snapshot("insert",quantityNodes()))
        time+=30000; r.tick(null); assertEquals(TerminalState.STUCK,out.single().terminalState)
        assertEquals(f.slots.single().boundGoalIds.single(),out.single().stoppedAtStepId)
    }
    private class Provider(private val result: IntentDecision) : AiProvider {
        var calls=0
        override suspend fun matchIntent(request: MatchIntentRequest): IntentDecision { calls++; return result }
        override suspend fun synthesizeFlow(request: SynthesizeFlowRequest)=FlowSynthesisResult.Unavailable("unused")
        override suspend fun resolveUiFallback(request: ResolveUiFallbackRequest)=UiResolution.Unresolved("unused")
    }
    @Test fun paraphrasesConsultProviderValidateThenReachReplay() = runBlocking {
        val f=inputFlow(); val id=f.slots.single().id
        for (phrase in listOf("Please locate Beta", "I would like to find Beta")) {
            val provider=Provider(IntentDecision.Match(f.id,mapOf(id to "Beta")))
            val match=IntentDispatch.resolve(phrase,listOf(f),provider) as IntentDecision.Match
            assertEquals(1,provider.calls)
            val p=Port(); val r=ReplayCoordinator(p,{time},{time},{ }); r.start(f,session,match.slotValues)
            r.tick(snapshot("edit",listOf(node("query","").copy(editable=true,clickable=false))))
            assertEquals("Beta",p.requests.single().input)
        }
    }
    @Test fun exactCommandDoesNotConsultProvider() = runBlocking {
        val f=inputFlow(); val provider=Provider(IntentDecision.Unknown("unavailable"))
        assertTrue(IntentDispatch.resolve(f.canonicalUtterance,listOf(f),provider) is IntentDecision.Match); assertEquals(0,provider.calls)
    }
    @Test fun maliciousProviderFlowAndSlotsAreRejected() = runBlocking {
        val f=inputFlow()
        for (proposal in listOf(IntentDecision.Match("forged",emptyMap()),IntentDecision.Match(f.id,mapOf("forged" to "value"))))
            assertTrue(IntentDispatch.resolve("paraphrase",listOf(f),Provider(proposal)) is IntentDecision.Unknown)
    }
    @Test fun providerCannotSupplyCredentialLikeInput() = runBlocking {
        val f=inputFlow()
        assertTrue(IntentDispatch.resolve("paraphrase",listOf(f),Provider(IntentDecision.Match(f.id,mapOf(f.slots.single().id to "password 123456")))) is IntentDecision.Unknown)
    }
    @Test fun providerCannotSupplyInvalidCountOrUnobservedChoice() = runBlocking {
        val count=quantityFlow(); val id=count.slots.single().id
        for(value in listOf("999","NaN","1.5")) assertTrue(IntentDispatch.resolve("paraphrase",listOf(count),
            Provider(IntentDecision.Match(count.id,mapOf(id to value)))) is IntentDecision.Unknown)
        val nodes=destinations(); val f=compile(listOf(action(nodes.last(),"saved_address","done",context=nodes)))
        assertTrue(IntentDispatch.resolve("paraphrase",listOf(f),Provider(IntentDecision.Match(f.id,mapOf(f.slots.single().id to "Unobserved")))) is IntentDecision.Unknown)
    }
    @Test fun insertionMetadataWithWrongPackageOrUnknownStepIsRejected() {
        val f=quantityFlow(); val g=f.taskTemplate.goals.first { it.insertion!=null }
        for (insertion in listOf(g.insertion!!.copy(beforeStepId="forged"),g.insertion.copy(pattern=g.insertion.pattern.copy(packageName="example.foreign")))) {
            val bad=f.copy(taskTemplate=f.taskTemplate.copy(goals=f.taskTemplate.goals.map { if(it.id==g.id) it.copy(insertion=insertion) else it }))
            assertTrue(FlowValidator.errors(bad).isNotEmpty())
        }
    }
    @Test fun unrelatedCredentialBlockIsUndispatchedAndNotSuccess() {
        val f=inputFlow(); val p=Port(); val out=mutableListOf<RunLog>(); val r=ReplayCoordinator(p,{time},{time},out::add)
        r.start(f,session,emptyMap()); r.tick(snapshot("signin",listOf(node("signin","Sign in"))))
        assertEquals(TerminalState.ASKED_USER,out.single().terminalState); assertEquals(StepState.NOT_DISPATCHED,out.single().steps.last().state)
        assertTrue(p.requests.isEmpty()); assertFalse(RunReport.describe(out.single()).startsWith("Succeeded"))
    }
    @Test fun preservedSemanticModeAlsoReportsCredentialAsUndispatched() {
        val f=inputFlow(); val p=Port(); val out=mutableListOf<RunLog>(); val r=SemanticCoordinator(p,{time},{time},out::add)
        r.start(f,session,emptyMap()); r.tick(snapshot("signin",listOf(node("signin","Sign in"))))
        assertEquals(StepState.NOT_DISPATCHED,out.single().steps.last().state)
        assertEquals(f.taskTemplate.terminalGoalId,out.single().stoppedAtStepId); assertTrue(p.requests.isEmpty())
    }
    @Test fun freshServiceCredentialRejectionRetainsReasonAndNoDispatchMarker() {
        val f=inputFlow(); val out=mutableListOf<RunLog>()
        val port=object : PlatformActionPort {
            override fun dispatch(request: ActionRequest, complete: (Boolean)->Unit) { fail("Checked dispatch must be used") }
            override fun dispatchChecked(request: ActionRequest, complete: (ActionDispatchResult)->Unit) {
                complete(ActionDispatchResult.CredentialBlocked(snapshot("freshCredential",listOf(node("signin","Sign in")))))
            }
        }
        val r=ReplayCoordinator(port,{time},{time},out::add); r.start(f,session,emptyMap())
        r.tick(snapshot("safeBefore",listOf(node("query","").copy(editable=true,clickable=false))))
        assertEquals(TerminalState.ASKED_USER,out.single().terminalState)
        assertEquals(StopReason.CREDENTIAL_BOUNDARY,out.single().reason)
        assertEquals(StepState.NOT_DISPATCHED,out.single().steps.single().state)
        assertEquals("step0",out.single().stoppedAtStepId)
    }
    @Test fun freshCredentialRejectionDuringInsertedSkillReportsItsGoal() {
        val f=quantityFlow(); val out=mutableListOf<RunLog>()
        val port=object : PlatformActionPort {
            override fun dispatch(request: ActionRequest, complete: (Boolean)->Unit) { fail("Checked dispatch must be used") }
            override fun dispatchChecked(request: ActionRequest, complete: (ActionDispatchResult)->Unit) {
                complete(ActionDispatchResult.CredentialBlocked(snapshot("freshCredential",listOf(node("signin","Sign in")))))
            }
        }
        val r=ReplayCoordinator(port,{time},{time},out::add); r.start(f,session,mapOf(f.slots.single().id to "2"))
        r.tick(snapshot("alreadyOpen",quantityNodes())); r.tick(snapshot("insertion",quantityNodes()))
        assertEquals(f.slots.single().boundGoalIds.single(),out.single().stoppedAtStepId)
        assertEquals(StepState.NOT_DISPATCHED,out.single().steps.last().state)
    }
    @Test fun providerUnavailableIsUserVisible() = runBlocking {
        val result=IntentDispatch.resolve("paraphrase",listOf(inputFlow()),Provider(IntentDecision.Unknown("AI unavailable: configuration missing")))
        assertTrue((result as IntentDecision.Unknown).reason.contains("AI unavailable"))
    }
    @Test fun persistedBoundaryAndAskedReportsDescribeDifferentOutcomes() {
        val f=quantityFlow(); val p=Port(); val out=mutableListOf<RunLog>(); val r=ReplayCoordinator(p,{time},{time},out::add)
        r.start(f,session,emptyMap()); r.tick(snapshot("boundary",listOf(node("boundary"))))
        val restored=StorageCodec.decode(StorageCodec.encode(StoreEnvelope(flows=listOf(f),recentRuns=out))).recentRuns.last()
        assertTrue(RunReport.describe(restored).startsWith("Succeeded up to"))
        assertFalse(RunReport.describe(restored.copy(terminalState=TerminalState.ASKED_USER)).startsWith("Succeeded"))
    }
}
