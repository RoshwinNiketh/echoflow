package com.echoflow

import com.echoflow.accessibility.*
import com.echoflow.ai.*
import com.echoflow.flow.*
import com.echoflow.intent.*
import com.echoflow.recording.*
import com.echoflow.replay.*
import com.echoflow.reporting.*
import com.echoflow.safety.*
import com.echoflow.storage.*
import com.echoflow.util.EchoFlowJson
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class SemanticEngineTest {
    private val pkg = "example.target"
    private var time = 1_000L
    private val session = AccessibilitySessionState.Active("session", pkg, 1)
    private fun node(id: String = "n0", text: String? = "Open", resource: String = "example.target:id/open") =
        UiNodeDescriptor(id, pkg, "Button", resource, text, null, NodeBounds(30, 30, 200, 100),
            true, true, false, false, false, true, listOf(0), parentNodeId = "root", supportedActions = listOf(16))
    private fun snapshot(id: String = "s1", nodes: List<UiNodeDescriptor> = listOf(node()), packageName: String = pkg,
        incomplete: Boolean = false, timestamp: Long = time, sid: String = session.sessionId): AccessibilitySnapshot {
        val metrics = SnapshotMetrics(1, nodes.size, nodes.size, nodes.size, 1, true, incomplete, emptyList(),
            SnapshotTrigger.MANUAL_REQUEST, timestamp, nodes.size, nodes.size, 0, nodes.size, 0)
        return AccessibilitySnapshot(id, sid, timestamp, packageName, packageName, "Window", SnapshotTrigger.MANUAL_REQUEST,
            nodes, nodes, ScreenSignature(packageName, "Window", nodes.mapNotNull { it.viewIdResourceName }, emptyList()), metrics)
    }
    private fun pattern(id: String = "example.target:id/open") = ScreenSignature(pkg, "Window", listOf(if (':' in id) id else "$pkg:id/$id"), emptyList())
    private fun selector(text: SelectorValue? = null) = Selector(if (text == null) SelectorRung.RESOURCE_ID else SelectorRung.TEXT,
        pkg, if (text == null) NodeCriteria(resourceId = SelectorValue.Literal("example.target:id/open")) else NodeCriteria(text = text))
    private fun flow() = Flow(id = "flow", name = "Open something", description = "Generic fixture", sourcePackage = pkg,
        intentExamples = emptyList(), slots = emptyList(), canonicalUtterance = "Open something",
        concreteSteps = listOf(Step("step", ActionType.CLICK, StepRole.NAVIGATION, StepBinding.FIXED, listOf(selector()),
            expectedBefore = pattern(), expectedAfter = pattern("example.target:id/after"))),
        taskTemplate = TaskTemplate(listOf(GoalNode("end", GoalPredicate(GoalKind.TASK_COMPLETE), allowedSkills = setOf(GenericSkill.ASK_USER))), "end"),
        terminalCondition = TerminalCondition(TerminalKind.USER_HANDOFF, pattern("example.target:id/boundary")))
    private fun replay(port: PlatformActionPort, reports: MutableList<RunLog>) = ReplayCoordinator(port, { time }, { time }, reports::add)
    private class FakePort : PlatformActionPort {
        val requests = mutableListOf<ActionRequest>()
        var callback: ((Boolean) -> Unit)? = null
        override fun dispatch(request: ActionRequest, complete: (Boolean) -> Unit) { requests.add(request); callback = complete }
    }
    @Test fun v3RoundTrip() { val f = flow(); assertEquals(f, EchoFlowJson.format.decodeFromString<Flow>(EchoFlowJson.format.encodeToString(f))); FlowValidator.requireValid(f) }
    @Test fun persistedVersionMustBePresent() { val raw = StorageCodec.encode(StoreEnvelope(flows = listOf(flow()), recentRuns = emptyList())).replace("\"schemaVersion\":3,", ""); assertThrows(IllegalArgumentException::class.java) { StorageCodec.decode(raw) } }
    @Test fun oldPersistedVersionRejected() { val raw = StorageCodec.encode(StoreEnvelope(flows = listOf(flow()), recentRuns = emptyList())).replace("\"schemaVersion\":3", "\"schemaVersion\":2"); assertThrows(IllegalArgumentException::class.java) { StorageCodec.decode(raw) } }
    @Test fun unknownStorageKeysRejected() { val raw = StorageCodec.encode(StoreEnvelope(flows = listOf(flow()), recentRuns = emptyList())).replace("\"version\":1", "\"version\":1,\"secret\":true"); assertThrows(Exception::class.java) { StorageCodec.decode(raw) } }
    @Test fun storageRoundTripAndReports() { val e = StoreEnvelope(flows = listOf(flow()), recentRuns = listOf(RunLog(id = "r", flowId = "flow", startedAtEpochMs = 1, endedAtEpochMs = 2, terminalState = TerminalState.CANCELLED, steps = emptyList(), reason = StopReason.USER_CANCELLED))); assertEquals(e, StorageCodec.decode(StorageCodec.encode(e))) }
    @Test fun persistedGraphCycleRejected() { val f = flow(); val end = f.taskTemplate.goals.single(); assertTrue(FlowValidator.errors(f.copy(taskTemplate = TaskTemplate(listOf(end.copy(dependencies = listOf("end"))), "end"))).isNotEmpty()) }
    @Test fun missingDependencyRejected() { val f = flow(); assertTrue(FlowValidator.errors(f.copy(taskTemplate = f.taskTemplate.copy(goals = f.taskTemplate.goals.map { it.copy(dependencies = listOf("missing")) }))).isNotEmpty()) }
    @Test fun unreachableRequiredGoalRejected() { val f = flow(); assertTrue(FlowValidator.errors(f.copy(taskTemplate = f.taskTemplate.copy(goals = f.taskTemplate.goals + f.taskTemplate.goals.single().copy(id = "other")))).isNotEmpty()) }
    @Test fun duplicateStepsRejected() { val f = flow(); assertTrue(FlowValidator.errors(f.copy(concreteSteps = f.steps + f.steps)).isNotEmpty()) }
    @Test fun sensitiveDemonstratedValueRejected() { assertTrue(FlowValidator.errors(flow().copy(slots = listOf(Slot("secret", "Secret", SlotType.TEXT, sensitive = true, demonstratedValue = "hidden")))).isNotEmpty()) }
    @Test fun durablePathRejected() { val f = flow(); assertTrue(FlowValidator.errors(f.copy(concreteSteps = f.steps.map { it.copy(selectors = listOf(selector().copy(childIndexPath = listOf(0)))) })).isNotEmpty()) }
    @Test fun wrongSelectorPackageRejected() { val f = flow(); assertTrue(FlowValidator.errors(f.copy(concreteSteps = f.steps.map { it.copy(selectors = listOf(selector().copy(packageName = "example.foreign"))) })).isNotEmpty()) }
    @Test fun unknownScrollNotExecutable() { val f = flow(); assertTrue(FlowValidator.errors(f.copy(concreteSteps = f.steps.map { it.copy(action = ActionType.SCROLL_UNKNOWN) })).isNotEmpty()) }
    @Test fun unscopedOrdinalRejected() { val f = flow(); assertTrue(FlowValidator.errors(f.copy(concreteSteps = f.steps.map { it.copy(selectors = listOf(selector().copy(rung = SelectorRung.ORDINAL, ordinal = 0))) })).isNotEmpty()) }
    @Test fun uniqueSelector() { assertTrue(SelectorResolver.resolve(listOf(selector()), snapshot(), emptyMap()) is Selection.Unique) }
    @Test fun ambiguousSelectorNeverPicks() { assertEquals(Selection.Ambiguous, SelectorResolver.resolve(listOf(selector()), snapshot(nodes = listOf(node(), node("n1"))), emptyMap())) }
    @Test fun missingSelectorUnresolved() { assertEquals(Selection.Unresolved, SelectorResolver.resolve(listOf(selector()), snapshot(nodes = listOf(node(resource = "other"))), emptyMap())) }
    @Test fun slotBoundSelector() { assertTrue(SelectorResolver.resolve(listOf(selector(SelectorValue.SlotReference("entity"))), snapshot(), mapOf("entity" to "Open")) is Selection.Unique) }
    @Test fun missingSlotCannotMatch() { assertEquals(Selection.Unresolved, SelectorResolver.resolve(listOf(selector(SelectorValue.SlotReference("entity"))), snapshot(), emptyMap())) }
    @Test fun ordinalScopedInTraversalOrder() {
        val root = node("container", resource = "example.target:id/results").copy(childIndexPath = emptyList())
        val a = node("a").copy(childIndexPath = listOf(0)); val b = node("b").copy(childIndexPath = listOf(1))
        val s = selector().copy(rung = SelectorRung.ORDINAL, ordinal = 0, container = NodeCriteria(resourceId = SelectorValue.Literal("example.target:id/results")))
        assertEquals("a", (SelectorResolver.resolve(listOf(s), snapshot(nodes = listOf(root,a,b)), emptyMap()) as Selection.Unique).node.nodeId)
    }
    @Test fun foreignPackageCannotResolve() { assertEquals(Selection.Unresolved, SelectorResolver.resolve(listOf(selector()), snapshot(packageName = "example.other"), emptyMap())) }
    @Test fun repeatedControlsAnchoredToSibling() {
        val a = node("a", "Control").copy(parentNodeId = "row1"); val b = node("b", "Control").copy(parentNodeId = "row2")
        val label = node("label", "Entity", "label").copy(parentNodeId = "row2", clickable = false)
        val s = selector(SelectorValue.Literal("Control")).copy(anchor = SelectorAnchor(NodeCriteria(text = SelectorValue.Literal("Entity")), AnchorRelation.SAME_ROW))
        assertEquals("b", (SelectorResolver.resolve(listOf(s), snapshot(nodes = listOf(a,b,label)), emptyMap()) as Selection.Unique).node.nodeId)
    }
    @Test fun partialCannotAuthorize() { assertEquals(SafetyDecision.BLOCK, SafetyGate.evaluate(snapshot(incomplete = true), "session", pkg, time)) }
    @Test fun staleCannotAuthorize() { assertEquals(SafetyDecision.BLOCK, SafetyGate.evaluate(snapshot(timestamp = 1), "session", pkg, 5_000)) }
    @Test fun foreignCannotAuthorize() { assertEquals(SafetyDecision.BLOCK, SafetyGate.evaluate(snapshot(packageName = "example.other"), "session", pkg, time)) }
    @Test fun wrongSessionCannotAuthorize() { assertEquals(SafetyDecision.BLOCK, SafetyGate.evaluate(snapshot(sid = "old"), "session", pkg, time)) }
    @Test fun passwordForcesHandoff() { assertEquals(SafetyDecision.HANDOFF, SafetyGate.evaluate(snapshot(nodes = listOf(node().copy(password = true, text = null))), "session", pkg, time)) }
    @Test fun genericPaymentForcesHandoff() { assertEquals(SafetyDecision.HANDOFF, SafetyGate.evaluate(snapshot(nodes = listOf(node(text = "Pay"))), "session", pkg, time)) }
    @Test fun learnedBoundaryDispatchesZeroActions() {
        val port = FakePort(); val reports = mutableListOf<RunLog>(); val r = replay(port,reports); r.start(flow(),session,emptyMap())
        r.tick(snapshot(nodes = listOf(node(resource = "example.target:id/boundary"))))
        assertTrue(port.requests.isEmpty()); assertEquals(TerminalState.COMPLETED_TO_BOUNDARY, reports.single().terminalState); assertEquals(StepState.NOT_DISPATCHED, reports.single().steps.single().state)
    }
    @Test fun gestureTransportIsNotSemanticSuccess() {
        val port = FakePort(); val reports = mutableListOf<RunLog>(); val r = replay(port,reports); r.start(flow(),session,emptyMap()); r.tick(snapshot()); port.callback!!(true)
        r.tick(snapshot("s2")); assertTrue(reports.isEmpty()); assertEquals(RunState.WAITING_POSTCONDITION,r.state)
    }
    @Test fun verifiedExactReplayThenHandoff() {
        val port = FakePort(); val reports = mutableListOf<RunLog>(); val r = replay(port,reports); r.start(flow(),session,emptyMap()); r.tick(snapshot()); port.callback!!(true)
        r.tick(snapshot("s2", listOf(node(resource = "example.target:id/after")))); r.tick(snapshot("s3", listOf(node(resource = "example.target:id/boundary"))))
        assertEquals(1,port.requests.size); assertEquals(StepState.COMPLETED,reports.single().steps.first().state)
    }
    @Test fun dispatchFailureAccuratelyReported() {
        val p = FakePort(); val out = mutableListOf<RunLog>(); val r = replay(p,out); r.start(flow(),session,emptyMap()); r.tick(snapshot()); p.callback!!(false)
        assertEquals(TerminalState.FAILED,out.single().terminalState); assertEquals("step",out.single().stoppedAtStepId)
    }
    @Test fun globalBudgetNotResetByMissingState() { val p = FakePort(); val out = mutableListOf<RunLog>(); val r = replay(p,out); r.start(flow(),session,emptyMap()); time += 30_000; r.tick(null); assertEquals(TerminalState.STUCK,out.single().terminalState) }
    @Test fun cancelIdempotentAndCallbackStale() { val p = FakePort(); val out = mutableListOf<RunLog>(); val r = replay(p,out); r.start(flow(),session,emptyMap()); r.tick(snapshot()); r.cancel(); r.cancel(); p.callback!!(true); assertEquals(1,out.size); assertEquals(TerminalState.CANCELLED,out.single().terminalState) }
    @Test fun sameAppEngineRejectsCrossAppSession() { val r = replay(FakePort(),mutableListOf()); assertThrows(IllegalArgumentException::class.java) { r.start(flow(),session.copy(targetPackage = "example.other"),emptyMap()) } }
    @Test fun changedScreenAsksInsteadOfGuessing() { val p = FakePort(); val out = mutableListOf<RunLog>(); val r = replay(p,out); r.start(flow(),session,emptyMap()); r.tick(snapshot(nodes = listOf(node(resource = "different")))); assertEquals(TerminalState.ASKED_USER,out.single().terminalState); assertTrue(p.requests.isEmpty()) }
    @Test fun exactNormalizationWorksWithoutAi() { assertTrue(IntentRouter.exact(" OPEN   SOMETHING ",listOf(flow())) is IntentDecision.Match) }
    @Test fun unknownNotForcedIntoFlow() { assertTrue(IntentRouter.exact("unrelated task",listOf(flow())) is IntentDecision.Unknown) }
    @Test fun ambiguousFlowsClarify() { assertTrue(IntentRouter.exact("Open something",listOf(flow(),flow().copy(id = "other"))) is IntentDecision.Clarify) }
    @Test fun forgedIntentFlowRejected() { assertTrue(IntentRouter.validate(IntentDecision.Match("forged",emptyMap()),listOf(flow())) is IntentDecision.Unknown) }
    @Test fun requiredSlotClarificationPreservesPartial() {
        val f = flow().copy(slots = listOf(Slot("query","Query",SlotType.TEXT),Slot("option","Option",SlotType.TEXT)))
        val c = IntentRouter.validate(IntentDecision.Match(f.id,mapOf("query" to "term")),listOf(f)) as IntentDecision.Clarify
        assertEquals(mapOf("query" to "term"),c.resolvedSlotValues); assertEquals(listOf("option"),c.missingSlotIds)
    }
    @Test fun tapAndLongPressClassified() { assertEquals(GestureKind.TAP,gesture(100).kind); assertEquals(GestureKind.LONG_PRESS,gesture(650).kind) }
    private fun gesture(duration: Long = 100) = GestureClassifier.classify(listOf(TouchPoint(100f,60f,0),TouchPoint(100f,60f,duration)),500,800)!!
    @Test fun swipeDirectionClassified() { assertEquals(GestureKind.UP, GestureClassifier.classify(listOf(TouchPoint(100f,400f,0),TouchPoint(100f,100f,300)),500,800)!!.kind) }
    @Test fun nonFiniteAndEdgesRejected() { assertNull(GestureClassifier.classify(listOf(TouchPoint(Float.NaN,100f,0),TouchPoint(100f,100f,100)),500,800)); assertNull(GestureClassifier.classify(listOf(TouchPoint(2f,100f,0),TouchPoint(2f,100f,100)),500,800)) }
    private class Relay : TeachingRelayPort {
        var removed = false; var allowRemoval = true; var callback: ((Boolean) -> Unit)? = null; var relays = 0
        override fun removeOverlay(): Boolean { removed = allowRemoval; return removed }
        override fun relay(token: String, gesture: PhysicalGesture, completed: (Boolean) -> Unit) { check(removed); relays++; callback = completed }
    }
    private fun teacher(port: Relay) = TeachingCoordinator(port,{time},{time}).also { it.start(session); it.snapshot(snapshot()) }
    @Test fun overlayRemovalMustPrecedeRelay() { val port = Relay(); val t = teacher(port); assertTrue(t.gesture(gesture(),snapshot())); assertEquals(1,port.relays); assertTrue(port.removed) }
    @Test fun overlayRemovalFailurePreventsRelay() { val port = Relay().apply { allowRemoval = false }; val t = teacher(port); assertFalse(t.gesture(gesture(),snapshot())); assertEquals(0,port.relays) }
    @Test fun ambiguousTouchStillRelayedButDraftRejected() {
        val p = Relay(); val t = teacher(p); t.gesture(gesture(),snapshot(nodes = listOf(node(),node("n1")))); p.callback!!(true)
        time++
        t.snapshot(snapshot("after",listOf(node("a",resource="example.target:id/new1"),node("b",resource="example.target:id/new2"),
            node("c",resource="example.target:id/new3")))); assertEquals(1,p.relays); assertEquals(1,t.count)
        assertThrows(IllegalArgumentException::class.java) { t.review("command",TerminalKind.USER_HANDOFF) }
    }
    @Test fun teachingInjectionCompletionDoesNotRecordSuccess() { val p = Relay(); val t = teacher(p); t.gesture(gesture(),snapshot()); p.callback!!(true); t.snapshot(snapshot("after")); assertEquals(0,t.count) }
    @Test fun interruptedTeachingCannotSavePartialTrace() {
        // Genuine interruptions of an in-flight relay: affirmative foreground change, session change, unresolved deadline.
        for (interrupt in listOf<(TeachingCoordinator) -> Unit>({ it.snapshot(null, foregroundChanged = true) },
            { it.snapshot(snapshot("other", sid = "other-session")) }, { time += 3_000; it.snapshot(null) })) {
            val p = Relay(); val t = teacher(p); t.gesture(gesture(),snapshot()); interrupt(t); p.callback!!(true); t.snapshot(snapshot("return"))
            val error = assertThrows(IllegalArgumentException::class.java) { t.review("command",TerminalKind.USER_HANDOFF) }
            assertEquals("Unverified interaction was interrupted; re-teach the flow", error.message)
        }
    }
    @Test fun transientSnapshotGapAloneIsNotAnInterruption() {
        val p = Relay(); val t = teacher(p); t.gesture(gesture(),snapshot()); t.snapshot(null); t.snapshot(snapshot("partial", incomplete = true))
        p.callback!!(true); t.snapshot(null); t.prepareReview(); assertEquals(1, t.effectReviews().size)
    }
    @Test fun staleTeachingCallbackAfterStopIgnored() { val p = Relay(); val t = teacher(p); t.gesture(gesture(),snapshot()); t.stop(); p.callback!!(true); assertEquals(TeachingState.STOPPED,t.state); assertEquals(0,t.count) }
    @Test fun compilerPersistsNoNodeIdOrCoordinates() {
        val a = DemonstratedAction(ActionType.CLICK,listOf(node()),node(),pattern(),pattern("after"),verified = true)
        val f = TeachingCompiler.compile("Open something",pkg,listOf(a),pattern("boundary"),TerminalKind.USER_HANDOFF)
        val raw = EchoFlowJson.format.encodeToString(f); assertFalse(raw.contains("nodeId")); assertFalse(raw.contains("bounds")); assertFalse(raw.contains("childIndexPath\":["))
    }
    @Test fun textBurstRecordsSemanticInput() {
        val p = Relay(); val t = teacher(p); val e = node(text = "").copy(editable = true, focused = true)
        t.snapshot(snapshot("input",listOf(e))); t.snapshot(snapshot("edit1",listOf(e.copy(text = "te")))); time += 100
        t.snapshot(snapshot("edit2",listOf(e.copy(text = "term")))); time += 600; t.snapshot(snapshot("settled",listOf(e.copy(text = "term"))))
        assertEquals(1,t.count)
        val f = t.review("Search",TerminalKind.USER_HANDOFF); assertEquals(ActionType.SET_TEXT,f.steps.single().action); assertEquals("term",f.slots.single().demonstratedValue)
    }
    @Test fun sensitiveInputNeverRecorded() { val p = Relay(); val t = teacher(p); t.snapshot(snapshot("secret",listOf(node(text = null).copy(editable = true, focused = true, password = true)))); time += 1_000; assertEquals(0,t.count) }
    @Test fun projectionExcludesEditableAndCoordinates() {
        val e = node("edit","private typed content").copy(editable = true)
        val raw = EchoFlowJson.format.encodeToString(PrivacyProjection.snapshot(snapshot(nodes = listOf(e,node("label"))),time))
        assertFalse(raw.contains("private typed")); assertFalse(raw.contains("bounds")); assertFalse(raw.contains("childIndexPath")); assertFalse(raw.contains("snapshotId"))
    }
    @Test fun sensitiveProjectionRejectedBeforeNetwork() { assertThrows(IllegalArgumentException::class.java) { PrivacyProjection.snapshot(snapshot(nodes = listOf(node(text = "password"))),time) } }
    @Test fun aiCandidateMustBelongToExactRequest() { val v = PrivacyProjection.snapshot(snapshot(),time); assertTrue(PrivacyProjection.validCandidate("c0",v)); assertFalse(PrivacyProjection.validCandidate("c100",v)) }
    @Test fun numericRealizationGroundedAndBounded() {
        val g = GoalNode("count",GoalPredicate(GoalKind.VALUE_EQUALS,SelectorValue.Literal("2")),allowedSkills = setOf(GenericSkill.ADJUST_NUMERIC_VALUE))
        val s = snapshot(nodes = listOf(node("count","1","count").copy(clickable = false), node("inc","+","inc")))
        assertTrue(SkillLibrary.ground(g,s,emptyMap()) is SkillGrounding.Action)
        assertTrue(SkillLibrary.ground(g.copy(predicate = g.predicate.copy(value = SelectorValue.Literal("999"))),s,emptyMap()) is SkillGrounding.Ask)
    }
    @Test fun wrongNumericDirectionFailsVerification() { val a = snapshot(nodes = listOf(node(text = "2"))); val b = snapshot("b",listOf(node(text = "1"))); assertFalse(SemanticCoordinator.numericProgress(a,b,"3")); assertTrue(SemanticCoordinator.numericProgress(a,b,"1")) }
    @Test fun unknownNewPrerequisiteAsksUser() { val g = GoalNode("option",GoalPredicate(GoalKind.OPTION_SELECTED,SelectorValue.SlotReference("unknown")),allowedSkills = setOf(GenericSkill.SELECT_OPTION)); assertTrue(SkillLibrary.ground(g,snapshot(),emptyMap()) is SkillGrounding.Ask) }
    @Test fun sourceSelectorsNeverReachSemanticPort() {
        val p = FakePort(); val logs = mutableListOf<RunLog>(); val c = SemanticCoordinator(p,{time},{time},logs::add)
        c.start(flow(),session.copy(targetPackage = "example.destination"),emptyMap()); c.tick(snapshot(packageName = "example.destination",nodes = listOf(node().copy(packageName = "example.destination"))))
        assertTrue(p.requests.isEmpty()); assertEquals(TerminalState.ASKED_USER,logs.single().terminalState)
    }
    @Test fun visualFallbackForbiddenForSensitiveAndSameApp() {
        assertFalse(VisualFallbackPolicy.permitted(34,true,snapshot(nodes = listOf(node(text = "Pay"))),session,time))
        assertFalse(VisualFallbackPolicy.permitted(34,false,snapshot(),session,time)); assertFalse(VisualFallbackPolicy.permitted(33,true,snapshot(),session,time))
    }
    @Test fun unrelatedAuthenticationIsNotSuccessfulCompletion() {
        val p = FakePort(); val out = mutableListOf<RunLog>(); val r = replay(p,out); r.start(flow(),session,emptyMap())
        r.tick(snapshot(nodes = listOf(node(text = "Sign in")))); assertEquals(TerminalState.ASKED_USER,out.single().terminalState); assertTrue(p.requests.isEmpty())
    }
    @Test fun unreadableScreenFailsClosed() { assertEquals(SafetyDecision.BLOCK,SafetyGate.evaluate(snapshot(nodes = listOf(node(text = null).copy(viewIdResourceName = null))),"session",pkg,time)) }
    @Test fun staleOldRunCallbackCannotAffectNewRun() {
        val p = FakePort(); val out = mutableListOf<RunLog>(); val r = replay(p,out); r.start(flow(),session,emptyMap()); r.tick(snapshot())
        val callback = p.callback!!; r.cancel(); r.start(flow(),session,emptyMap()); callback(true)
        assertEquals(RunState.WAITING_FOR_TARGET,r.state); assertEquals(1,out.size)
    }
    @Test fun unchangedPatternAndUnrelatedTextDoNotVerifyClick() {
        val f = flow().copy(concreteSteps = flow().steps.map { it.copy(expectedAfter = it.expectedBefore) })
        val p = FakePort(); val out = mutableListOf<RunLog>(); val r = replay(p,out); r.start(f,session,emptyMap()); r.tick(snapshot()); p.callback!!(true)
        r.tick(snapshot("changed",listOf(node(text = "Unrelated label changed")))); assertEquals(RunState.WAITING_POSTCONDITION,r.state)
    }
    @Test fun duplicateStoredFlowIdsRejected() { assertThrows(IllegalArgumentException::class.java) { StorageCodec.encode(StoreEnvelope(flows = listOf(flow(),flow()),recentRuns = emptyList())) } }
    @Test fun falseBoundaryRunReportRejected() {
        val bad = RunLog(id="r",flowId="flow",startedAtEpochMs=1,endedAtEpochMs=2,terminalState=TerminalState.COMPLETED_TO_BOUNDARY,steps=emptyList())
        assertThrows(IllegalArgumentException::class.java) { StorageCodec.encode(StoreEnvelope(flows=emptyList(),recentRuns=listOf(bad))) }
    }
    @Test fun malformedAiResponseRejected() { assertThrows(Exception::class.java) { EchoFlowJson.format.decodeFromString<GeminiIntentProposal>("""{"kind":"EXECUTE","flowId":"flow"}""") } }
    @Test fun aiUnknownFlowReferenceRejected() {
        val req=PrivacyProjection.intent("Open something",listOf(flow()))
        val p=GeminiIntentProposal(IntentKind.MATCH,"forged",emptyList(),emptyList(),emptyList(),"")
        assertTrue(GeminiAiProvider.validate(p,req) is IntentDecision.Unknown)
    }
    @Test fun missingOptionAsksInsteadOfInventing() {
        val g=GoalNode("choice",GoalPredicate(GoalKind.DESTINATION_SELECTED,SelectorValue.Literal("Requested")),allowedSkills=setOf(GenericSkill.SELECT_DESTINATION))
        assertTrue(SkillLibrary.ground(g,snapshot(),emptyMap()) is SkillGrounding.Ask)
    }
    @Test fun optionSelectionRequiresAfterStateEvidence() {
        val g=GoalNode("choice",GoalPredicate(GoalKind.OPTION_SELECTED,SelectorValue.Literal("Open")),allowedSkills=setOf(GenericSkill.SELECT_OPTION))
        assertTrue(SkillLibrary.ground(g,snapshot(),emptyMap()) is SkillGrounding.Action)
        assertEquals(SkillGrounding.Satisfied,SkillLibrary.ground(g,snapshot(nodes=listOf(node().copy(selected=true))),emptyMap()))
    }
    @Test fun semanticGlobalBudgetBounded() {
        val p=FakePort(); val logs=mutableListOf<RunLog>(); val c=SemanticCoordinator(p,{time},{time},logs::add)
        c.start(flow(),session.copy(targetPackage="example.destination"),emptyMap()); time+=30_000; c.tick(null)
        assertEquals(TerminalState.STUCK,logs.single().terminalState); assertTrue(p.requests.isEmpty())
    }
    @Test fun imeSubmissionRequiresSettledTextSupportAndQueryTransition() {
        val p=Relay(); val t=teacher(p); val e=node(text="").copy(editable=true,focused=true,supportedActions=listOf(16908372))
        t.snapshot(snapshot("input",listOf(e)),true); t.snapshot(snapshot("edit",listOf(e.copy(text="term"))),true)
        time+=600; t.snapshot(snapshot("settle",listOf(e.copy(text="term"))),true)
        t.snapshot(snapshot("results",listOf(node(text="term",resource="example.target:id/results"))),false)
        assertEquals(2,t.count); val f=t.review("Search",TerminalKind.USER_HANDOFF); assertEquals(ActionType.IME_ACTION,f.steps.last().action)
    }
    @Test fun keyboardDismissalAloneDoesNotInventImeAction() {
        val p=Relay(); val t=teacher(p); val e=node(text="").copy(editable=true,focused=true,supportedActions=listOf(16908372))
        t.snapshot(snapshot("input",listOf(e)),true); t.snapshot(snapshot("edit",listOf(e.copy(text="term"))),true)
        time+=600; t.snapshot(snapshot("settle",listOf(e.copy(text="term"))),true)
        t.snapshot(snapshot("hide",listOf(e.copy(text="term"))),false); assertEquals(1,t.count)
    }
    @Test fun actionAuthorizationRequiresActiveTokenAndCurrentMembership() {
        val s=snapshot(); val r=ActionRequest("run",session.sessionId,pkg,s.snapshotId,ActionType.CLICK,s.nodes.single())
        assertTrue(ActionAuthorization.current(r,session,s,true)); assertFalse(ActionAuthorization.current(r,session,s,false))
        assertFalse(ActionAuthorization.current(r.copy(snapshotId="old"),session,s,true))
        assertFalse(ActionAuthorization.current(r.copy(node=node("forged")),session,s,true))
        assertFalse(ActionAuthorization.current(r,session.copy(sessionId="new"),s,true))
    }
    @Test fun actionAuthorizationRejectsMissingInputAndUnknownScroll() {
        val s=snapshot(); val r=ActionRequest("run",session.sessionId,pkg,s.snapshotId,ActionType.SET_TEXT,s.nodes.single())
        assertFalse(ActionAuthorization.current(r,session,s,true)); assertFalse(ActionAuthorization.current(r.copy(action=ActionType.SCROLL_UNKNOWN),session,s,true))
        assertFalse(ActionAuthorization.current(r,session,snapshot(incomplete=true),true))
    }
}
