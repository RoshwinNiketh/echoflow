package com.echoflow

import com.echoflow.accessibility.*
import com.echoflow.flow.*
import com.echoflow.replay.*
import com.echoflow.reporting.*
import com.echoflow.safety.*
import org.junit.Assert.*
import org.junit.Test

class DynamicReplayTest {
    private val pkg = "org.example.target"
    private val session = AccessibilitySessionState.Active("session", pkg, 1)
    private var time = 1000L
    private fun node(id: String, selected: Boolean? = false) = UiNodeDescriptor(id, pkg, "Button", "$pkg:id/$id",
        "Ordinary control", null, NodeBounds(10,10,100,100), true,true,false,false,false,true,listOf(0), selected=selected)
    private fun pattern(vararg ids: String) = ScreenSignature(pkg,"Window",ids.map { "$pkg:id/$it" },emptyList())
    private fun snapshot(id: String, nodes: List<UiNodeDescriptor>, incomplete: Boolean = false, sid: String = "session") =
        AccessibilitySnapshot(id,sid,time,pkg,pkg,"Window",SnapshotTrigger.MANUAL_REQUEST,nodes,nodes,
            pattern(*nodes.map { it.viewIdResourceName!!.substringAfterLast('/') }.toTypedArray()),
            SnapshotMetrics(1,nodes.size,nodes.size,nodes.size,1,true,incomplete,emptyList(),SnapshotTrigger.MANUAL_REQUEST,time,0,0,0,0,0))
    private fun screen(id: String, vararg anchors: String) = snapshot(id, anchors.map { node(it) })
    private fun flow(kind: TerminalKind = TerminalKind.COMPLETION, action: ActionType = ActionType.CLICK) = Flow(
        id="flow",name="Generic navigation",description="Synthetic",sourcePackage=pkg,intentExamples=emptyList(),slots=emptyList(),
        canonicalUtterance="Open the taught control",concreteSteps=listOf(Step("step",action,StepRole.NAVIGATION,StepBinding.FIXED,
            if(action in setOf(ActionType.BACK,ActionType.WAIT)) emptyList() else listOf(Selector(SelectorRung.RESOURCE_ID,pkg,
                NodeCriteria(resourceId=SelectorValue.Literal("$pkg:id/a")))),expectedBefore=pattern("a","b","c","d"),expectedAfter=pattern("p","q","r","s","t"))),
        taskTemplate=TaskTemplate(listOf(GoalNode("end",GoalPredicate(if(kind==TerminalKind.COMPLETION) GoalKind.TASK_COMPLETE else GoalKind.USER_HANDOFF_READY),allowedSkills=setOf(GenericSkill.ASK_USER))),"end"),
        terminalCondition=TerminalCondition(kind,pattern("boundary","terminal")))
    private class Port : PlatformActionPort {
        val requests=mutableListOf<ActionRequest>()
        var callback: ((Boolean)->Unit)? = null
        override fun dispatch(request: ActionRequest, complete: (Boolean)->Unit) { requests.add(request); callback=complete }
    }
    private class Run(val r: ReplayCoordinator,val p: Port,val logs: MutableList<RunLog>)
    private fun run(f: Flow = flow()): Run {
        val p=Port(); val logs=mutableListOf<RunLog>(); val r=ReplayCoordinator(p,{time},{time},logs::add)
        r.start(f,session,emptyMap()); return Run(r,p,logs)
    }
    @Test fun uniqueTargetDispatchesThroughStructuralDriftAndLogsOnlyGenericEvidence() {
        val run=run(); val current=screen("before","a","b","c","x")
        assertFalse(StateVerifier.matches(flow().steps.single().expectedBefore,current))
        run.r.tick(current); assertEquals(1,run.p.requests.size)
        run.p.callback!!(true)
        run.r.tick(screen("after","p","q","r","s","x"))
        assertEquals(TerminalState.COMPLETED,run.logs.single().terminalState)
        assertEquals("screen context drift tolerated; deterministic target uniquely resolved",run.logs.single().steps.single().redactedMessage)
    }
    @Test fun ambiguousTargetWithDriftAsksWithoutDispatch() {
        val run=run(); run.r.tick(snapshot("before",listOf(node("a"),node("a").copy(nodeId="duplicate"),node("b"),node("c"),node("x"))))
        assertTrue(run.p.requests.isEmpty()); assertEquals(TerminalState.ASKED_USER,run.logs.single().terminalState)
    }
    @Test fun unresolvedTargetWithDriftAsksWithoutDispatch() {
        val run=run(); run.r.tick(screen("before","b","c","x"))
        assertTrue(run.p.requests.isEmpty()); assertEquals(TerminalState.ASKED_USER,run.logs.single().terminalState)
    }
    @Test fun approximateHandoffNeverBecomesBoundarySuccess() {
        val run=run(flow(TerminalKind.USER_HANDOFF)); val approximate=screen("partial","boundary","a","b","c")
        assertEquals(0.5,StateVerifier.coverage(flow().terminalCondition.pattern,approximate),0.0)
        assertFalse(StateVerifier.matches(flow().terminalCondition.pattern,approximate))
        assertEquals(SafetyDecision.ALLOW,SafetyGate.evaluate(approximate,"session",pkg,time,flow(TerminalKind.USER_HANDOFF).terminalCondition))
        run.r.tick(approximate); assertTrue(run.logs.isEmpty()); assertEquals(1,run.p.requests.size)
    }
    @Test fun unrelatedPaymentWithPartialBoundaryStopsWithoutClaimingSuccess() {
        val run=run(flow(TerminalKind.USER_HANDOFF))
        run.r.tick(snapshot("partial",listOf(node("boundary"),node("label").copy(text="Pay now"))))
        assertTrue(run.p.requests.isEmpty()); assertEquals(TerminalState.ASKED_USER,run.logs.single().terminalState)
        assertEquals(StopReason.CREDENTIAL_BOUNDARY,run.logs.single().reason)
    }
    @Test fun selectedTargetTransitionVerifiesDespiteUnrelatedDrift() {
        val run=run(); run.r.tick(screen("before","a","b","c","x")); run.p.callback!!(true)
        run.r.tick(snapshot("after",listOf(node("a",true),node("b"),node("y"))))
        assertEquals(TerminalState.COMPLETED,run.logs.single().terminalState)
    }
    @Test fun navigationDisappearanceWithSupportedAfterContextVerifies() {
        val run=run(); run.r.tick(screen("before","a","b","c","d")); run.p.callback!!(true)
        val after=screen("after","p","q","r","s","x")
        assertFalse(StateVerifier.matches(flow().steps.single().expectedAfter,after))
        run.r.tick(after); assertEquals(TerminalState.COMPLETED,run.logs.single().terminalState)
    }
    @Test fun structuralTransitionCanVerifyEvenWhenTargetStillExists() {
        val run=run(); run.r.tick(screen("before","a","b","c","d")); run.p.callback!!(true)
        run.r.tick(screen("after","a","p","q","r","s"))
        assertEquals(TerminalState.COMPLETED,run.logs.single().terminalState)
    }
    @Test fun randomTextChangeDoesNotVerifyClickOrSameContextPattern() {
        for(f in listOf(flow(),flow().let { it.copy(concreteSteps=it.steps.map { s -> s.copy(expectedAfter=s.expectedBefore) }) })) {
            val run=run(f); val before=screen("before","a","b","c","d")
            run.r.tick(before); run.p.callback!!(true)
            run.r.tick(snapshot("after",before.nodes.map { if(it.nodeId=="b") it.copy(text="Changed feed content") else it }))
            assertTrue(run.logs.isEmpty()); assertEquals(RunState.WAITING_POSTCONDITION,run.r.state)
        }
    }
    @Test fun targetDisappearanceWithoutAfterContextDoesNotVerify() {
        val run=run(); run.r.tick(screen("before","a","b","c","d")); run.p.callback!!(true)
        run.r.tick(screen("after","b","c","x")); assertTrue(run.logs.isEmpty())
    }
    @Test fun transportAcceptanceOrRepeatedSnapshotNeverVerifies() {
        val run=run(); val before=screen("same","a","b","c","d")
        run.r.tick(before); run.r.tick(screen("after","p","q","r","s","t")); assertTrue(run.logs.isEmpty())
        run.p.callback!!(true); run.r.tick(snapshot("same",listOf(node("a",true))))
        assertTrue(run.logs.isEmpty())
    }
    @Test fun ambiguousPostTargetNeverVerifiesEvenWithStrictAfterContext() {
        val run=run(); run.r.tick(screen("before","a","b","c","d")); run.p.callback!!(true)
        run.r.tick(snapshot("after",listOf(node("a",true),node("a",true).copy(nodeId="duplicate"))+listOf("p","q","r","s","t").map { node(it) }))
        assertEquals(TerminalState.ASKED_USER,run.logs.single().terminalState)
    }
    @Test fun ordinaryCompletionIsImmediateAfterVerifiedLastStep() {
        val run=run(); run.r.tick(screen("before","a","b","c","d")); run.p.callback!!(true)
        run.r.tick(snapshot("after",listOf(node("a",true))))
        assertEquals(RunState.COMPLETED,run.r.state); assertNull(run.r.token)
        assertEquals(1,run.logs.size); assertEquals(StepState.COMPLETED,run.logs.single().steps.single().state)
    }
    @Test fun ordinaryStepNeverBypassesLearnedHandoff() {
        val run=run(flow(TerminalKind.USER_HANDOFF)); run.r.tick(screen("before","a","b","c","d")); run.p.callback!!(true)
        run.r.tick(snapshot("after",listOf(node("a",true)))); assertTrue(run.logs.isEmpty())
        run.r.tick(screen("partial","boundary")); assertTrue(run.logs.isEmpty())
        run.r.tick(screen("terminal","boundary","terminal"))
        assertEquals(TerminalState.COMPLETED_TO_BOUNDARY,run.logs.single().terminalState)
    }
    @Test fun backAndWaitStillRequireStrictBeforeContext() {
        for(action in listOf(ActionType.BACK,ActionType.WAIT)) {
            val run=run(flow(action=action)); run.r.tick(screen("before","a","b","c","x"))
            assertTrue(run.p.requests.isEmpty()); assertEquals(TerminalState.ASKED_USER,run.logs.single().terminalState)
        }
    }
    @Test fun coverageUsesUniqueExactResourceAnchorsOnly() {
        val p=pattern("a","a","b","c","d").copy(anchorLabels=listOf("irrelevant"))
        val s=screen("before","a","b","c","x")
        assertEquals(0.75,StateVerifier.coverage(p,s),0.0)
        assertEquals(0.0,StateVerifier.coverage(p.copy(packageName="org.example.foreign"),s),0.0)
        assertEquals(0.0,StateVerifier.coverage(p.copy(windowClassName="Other"),s),0.0)
        assertEquals(0.0,StateVerifier.coverage(pattern(),s),0.0)
        assertEquals(0.0,StateVerifier.coverage(p,snapshot("partial",s.nodes,true)),0.0)
        assertEquals(0.0,StateVerifier.coverage(pattern("a"),screen("fuzzy","aa")),0.0)
    }
    @Test fun freshSafetyStateStillRequiredAndNoFallbackPrivilege() {
        val run=run(); run.r.tick(snapshot("partial",listOf(node("a")),true)); assertTrue(run.p.requests.isEmpty())
        val f=flow().let { it.copy(concreteSteps=it.steps.map { s -> s.copy(selectors=s.selectors.map { sel -> sel.copy(rung=SelectorRung.AI_FALLBACK) }) }) }
        val fallback=run(f); fallback.r.tick(screen("before","a","b","c","x"))
        assertTrue(fallback.p.requests.isEmpty())
    }
    @Test fun wrongTextCannotVerifySetTextEvenWithStrictAfterPattern() {
        val f=flow(action=ActionType.SET_TEXT).let { it.copy(concreteSteps=it.steps.map { s -> s.copy(input=StepInput.Literal("Intended value")) }) }
        val run=run(f); val edit=node("a").copy(editable=true)
        run.r.tick(snapshot("before",listOf(edit,node("b"),node("c"),node("d")))); run.p.callback!!(true)
        run.r.tick(snapshot("after",listOf(edit.copy(text="Wrong value"))+listOf("p","q","r","s","t").map { node(it) }))
        assertTrue(run.logs.isEmpty())
    }
    @Test fun navigationDisappearanceRuleRequiresFreshSupportedAfterContext() {
        val f=flow().let { it.copy(concreteSteps=it.steps.map { s -> s.copy(expectedAfter=pattern("b","c","d","p","q")) }) }
        val run=run(f); run.r.tick(screen("before","a","b","c","x")); run.p.callback!!(true)
        val after=screen("after","b","c","d","p","x")
        assertEquals(0.8,StateVerifier.coverage(f.steps.single().expectedAfter,after),0.0)
        assertEquals(0.75,StateVerifier.coverage(f.steps.single().expectedBefore,after),0.0)
        run.r.tick(after); assertEquals(TerminalState.COMPLETED,run.logs.single().terminalState)
    }
    @Test fun preExistingAfterOverlapDoesNotVerifyUnrelatedChanges() {
        val run=run(); run.r.tick(screen("before","a","p","q","r","s")); run.p.callback!!(true)
        run.r.tick(screen("after","a","p","q","r","s","x")); assertTrue(run.logs.isEmpty())
    }
    @Test fun checkedAndFocusedActivationVerifyLongClickButDeactivationDoesNot() {
        for(changed in listOf(node("a").copy(checked=true),node("a").copy(focused=true))) {
            val run=run(flow(action=ActionType.LONG_CLICK))
            run.r.tick(snapshot("before",listOf(node("a").copy(checked=false),node("b"),node("c"),node("d"))))
            run.p.callback!!(true); run.r.tick(snapshot("after",listOf(changed)))
            assertEquals(TerminalState.COMPLETED,run.logs.single().terminalState)
        }
        val run=run(); run.r.tick(snapshot("before",listOf(node("a",true),node("b"),node("c"),node("d"))))
        run.p.callback!!(true); run.r.tick(snapshot("after",listOf(node("a",false))))
        assertTrue(run.logs.isEmpty())
    }
    @Test fun olderCaptureIsNotFreshClickEvidence() {
        val run=run(); run.r.tick(screen("before","a","b","c","d")); run.p.callback!!(true)
        time=999; val old=snapshot("old",listOf(node("a",true))); time=1000
        run.r.tick(old); assertTrue(run.logs.isEmpty())
    }
}
