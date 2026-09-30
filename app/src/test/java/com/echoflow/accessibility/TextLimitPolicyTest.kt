package com.echoflow.accessibility

import com.echoflow.flow.*
import com.echoflow.replay.*
import com.echoflow.reporting.*
import com.echoflow.safety.*
import com.echoflow.recording.TeachingState
import org.junit.Assert.*
import org.junit.Test

class TextLimitPolicyTest {
    private val pkg = "org.example.target"
    private val sessions = AccessibilitySessionController()
    private val session = sessions.start(pkg, 1)
    private fun node(id: String = "a", text: String? = "Ordinary control") = UiNodeDescriptor(id,pkg,"Button",
        "$pkg:id/$id",text,null,NodeBounds(10,10,100,100),true,true,false,false,false,true,emptyList(),selected=false)
    private class FakeNode(val value: UiNodeDescriptor, val children: List<FakeNode?> = emptyList(),
        val fails: Boolean = false, val readTextClipped: Boolean = false, val readMetadataClipped: Boolean = false) : SnapshotNode {
        override val packageName get() = value.packageName
        override val windowId = 1
        override val childCount get() = children.size
        override fun child(index: Int) = children[index]
        override fun read(limits: SnapshotLimits): NodeRead {
            if (fails) throw IllegalStateException("Not stored")
            return NodeRead(value, textClipped=readTextClipped, metadataClipped=readMetadataClipped)
        }
        override fun close() { }
    }
    private fun capture(root: FakeNode, limits: SnapshotLimits = SnapshotLimits(), clock: () -> Long = { 0L }) =
        AccessibilitySnapshotEngine(sessions,limits,clock,{1000L}).capture(pkg,SnapshotTrigger.MANUAL_REQUEST) { root }
    private fun gate(s: AccessibilitySnapshot) = SafetyGate.evaluate(s,session.sessionId,pkg,1000)
    @Test fun textLimitOnlyRemainsDiagnosticTruncationButIsAutomationUsable() {
        val result = capture(FakeNode(node(text="Ordinary label ".repeat(30))))
        val s = result.snapshot!!
        assertEquals(CaptureStatus.TRUNCATED,result.status); assertTrue(s.metrics.truncated)
        assertEquals(listOf(IncompleteReason.TEXT_LIMIT),s.metrics.incompleteReasons)
        assertFalse(s.incomplete); assertEquals(SafetyDecision.ALLOW,gate(s))
        val diagnostic = CaptureDiagnostic.from(result,pkg,1000,true)
        assertEquals(listOf(IncompleteReason.TEXT_LIMIT),diagnostic.incompleteReasons)
        assertTrue(diagnostic.automationUsable)
        val state = ObservationDiagnostics().apply { this.capture = diagnostic }
        assertTrue(state.describe(TeachingState.ARMING).contains("automationUsable=true"))
    }
    @Test fun textLimitWithNodeReadFailureRemainsFatal() {
        val result = capture(FakeNode(node(text="x".repeat(200)),listOf(FakeNode(node("child"),fails=true))))
        assertTrue(result.snapshot!!.metrics.incompleteReasons.containsAll(listOf(IncompleteReason.TEXT_LIMIT,IncompleteReason.NODE_UNAVAILABLE)))
        assertTrue(result.snapshot!!.incomplete); assertEquals(SafetyDecision.BLOCK,gate(result.snapshot!!))
        assertFalse(CaptureDiagnostic.from(result,pkg,1000,true).automationUsable)
    }
    @Test fun timeLimitRemainsFatal() {
        var time = 0L
        val result = capture(FakeNode(node()),SnapshotLimits(maxTraversalMs=1),{time++})
        assertTrue(IncompleteReason.TIME_LIMIT in result.snapshot!!.metrics.incompleteReasons)
        assertTrue(result.snapshot!!.incomplete); assertEquals(SafetyDecision.BLOCK,gate(result.snapshot!!))
    }
    @Test fun foreignSubtreeRemainsFatal() {
        val result = capture(FakeNode(node(),listOf(FakeNode(node("child").copy(packageName="org.example.foreign")))))
        assertTrue(IncompleteReason.FOREIGN_SUBTREE in result.snapshot!!.metrics.incompleteReasons)
        assertTrue(result.snapshot!!.incomplete); assertEquals(SafetyDecision.BLOCK,gate(result.snapshot!!))
    }
    @Test fun nodeLimitAndMissingChildrenRemainFatal() {
        val limited = capture(FakeNode(node(),listOf(FakeNode(node("child")))),SnapshotLimits(maxNodes=1))
        assertTrue(IncompleteReason.NODE_LIMIT in limited.snapshot!!.metrics.incompleteReasons)
        assertEquals(SafetyDecision.BLOCK,gate(limited.snapshot!!))
        val missing = capture(FakeNode(node(),listOf(null)))
        assertTrue(IncompleteReason.CHILD_UNAVAILABLE in missing.snapshot!!.metrics.incompleteReasons)
        assertEquals(SafetyDecision.BLOCK,gate(missing.snapshot!!))
    }
    @Test fun configuredTextBoundIsStillAppliedToTextAndDescription() {
        val result = capture(FakeNode(node(text="x".repeat(200)).copy(contentDescription="y".repeat(200))),SnapshotLimits(maxTextLength=64))
        val n = result.snapshot!!.nodes.single()
        assertEquals("x".repeat(64),n.text); assertEquals("y".repeat(64),n.contentDescription)
        assertFalse(result.snapshot!!.incomplete)
    }
    @Test fun adapterReportedTextClippingStillProducesNonFatalReason() {
        val result = capture(FakeNode(node(text="x".repeat(160)),readTextClipped=true))
        assertEquals(listOf(IncompleteReason.TEXT_LIMIT),result.snapshot!!.metrics.incompleteReasons)
        assertEquals(CaptureStatus.TRUNCATED,result.status); assertFalse(result.snapshot!!.incomplete)
    }
    @Test fun longSensitiveValuesRemainRedactedAndRequireHandoff() {
        for (n in listOf(node().copy(password=true),node().copy(inputType=0x81))) {
            val result = capture(FakeNode(n.copy(text="PRIVATE VALUE ".repeat(30),contentDescription="PRIVATE DESCRIPTION ".repeat(30))))
            val s = result.snapshot!!
            assertNull(s.nodes.single().text); assertNull(s.nodes.single().contentDescription)
            assertTrue(s.nodes.single().password); assertTrue(s.nodes.single().siblingTexts.isEmpty())
            assertTrue(s.screenSignature.anchorLabels.isEmpty()); assertEquals(SafetyDecision.HANDOFF,gate(s))
        }
    }
    @Test fun credentialPrefixesInClippedOrdinaryTextStillHandoff() {
        for(prefix in listOf("Password","OTP","Payment","Authentication","Pay now")) {
            val result = capture(FakeNode(node(text="$prefix ${"ordinary words ".repeat(30)}")))
            assertFalse(result.snapshot!!.incomplete); assertEquals(SafetyDecision.HANDOFF,gate(result.snapshot!!))
        }
    }
    @Test fun clippedStructuralMetadataRemainsFatal() {
        for(root in listOf(FakeNode(node().copy(viewIdResourceName="x".repeat(200))),
            FakeNode(node().copy(className="x".repeat(200))),FakeNode(node(),readMetadataClipped=true))) {
            val result = capture(root)
            assertTrue(IncompleteReason.METADATA_LIMIT in result.snapshot!!.metrics.incompleteReasons)
            assertTrue(result.snapshot!!.incomplete); assertEquals(SafetyDecision.BLOCK,gate(result.snapshot!!))
        }
    }
    @Test fun everyOtherReasonAndUnknownDegradationStaysFatal() {
        val base = capture(FakeNode(node())).snapshot!!
        fun withMetrics(m: SnapshotMetrics) = AccessibilitySnapshot(base.snapshotId,base.sessionId,base.capturedAtEpochMs,
            pkg,pkg,base.windowClassName,base.trigger,base.nodes,base.prunedNodes,base.screenSignature,m)
        for(reason in IncompleteReason.entries.filter { it !in setOf(IncompleteReason.TEXT_LIMIT,IncompleteReason.SIBLING_LIMIT) }) {
            assertTrue(reason.isAutomationFatal)
            val s = withMetrics(base.metrics.copy(truncated=true,incompleteReasons=listOf(reason)))
            assertTrue(s.incomplete); assertEquals(SafetyDecision.BLOCK,gate(s))
        }
        assertFalse(IncompleteReason.TEXT_LIMIT.isAutomationFatal)
        assertFalse(IncompleteReason.SIBLING_LIMIT.isAutomationFatal)
        assertTrue(withMetrics(base.metrics.copy(truncated=true,incompleteReasons=emptyList())).incomplete)
    }
    @Test fun serviceFilterPassesTextLimitedCaptureToDeterministicReplay() {
        val root = FakeNode(node(),listOf(FakeNode(node("label","Ordinary label ".repeat(30)).copy(clickable=false))))
        val result = capture(root)
        val s = result.snapshot!!.takeUnless { it.incomplete }
        assertNotNull(s); assertSame(s,sessions.repository.read().currentSnapshot)
        val before = ScreenSignature(pkg,"Button",listOf("$pkg:id/a","$pkg:id/label"),emptyList())
        val after = ScreenSignature(pkg,"Button",listOf("$pkg:id/after"),emptyList())
        val f = Flow(id="flow",name="Generic",description="Synthetic",sourcePackage=pkg,intentExamples=emptyList(),slots=emptyList(),
            canonicalUtterance="Open control",concreteSteps=listOf(Step("step",ActionType.CLICK,StepRole.NAVIGATION,StepBinding.FIXED,
                listOf(Selector(SelectorRung.RESOURCE_ID,pkg,NodeCriteria(resourceId=SelectorValue.Literal("$pkg:id/a")))),
                expectedBefore=before,expectedAfter=after)),
            taskTemplate=TaskTemplate(listOf(GoalNode("end",GoalPredicate(GoalKind.TASK_COMPLETE),allowedSkills=setOf(GenericSkill.ASK_USER))),"end"),
            terminalCondition=TerminalCondition(TerminalKind.COMPLETION,after))
        val requests = mutableListOf<ActionRequest>(); val logs = mutableListOf<RunLog>()
        val replay = ReplayCoordinator(object : PlatformActionPort {
            override fun dispatch(request: ActionRequest, complete: (Boolean)->Unit) { requests.add(request); complete(true) }
        },{1000L},{1000L},logs::add)
        replay.start(f,session,emptyMap()); replay.tick(s)
        assertEquals("$pkg:id/a",requests.single().node?.viewIdResourceName)
        val fresh = capture(FakeNode(node().copy(selected=true),listOf(FakeNode(node("label","Ordinary label ".repeat(30)).copy(clickable=false)))))
        replay.tick(fresh.snapshot!!.takeUnless { it.incomplete })
        assertEquals(TerminalState.COMPLETED,logs.single().terminalState)
    }
    private fun crowded(selected: Boolean = false, longText: Boolean = false, failedChild: Boolean = false): FakeNode {
        val children = (0..5).map { i ->
            FakeNode(node(if(i==0) "a" else "label$i",if(longText && i==5) "Ordinary label ".repeat(30) else "Label $i")
                .copy(clickable=i==0,selected=if(i==0) selected else false))
        }
        return FakeNode(node("root",null).copy(clickable=false),children +
            if(failedChild) listOf(FakeNode(node("failed"),fails=true)) else emptyList())
    }
    @Test fun siblingLimitKeepsFullNodesBoundedContextAndDiagnosticWarning() {
        val result = capture(crowded())
        val s = result.snapshot!!
        assertEquals(CaptureStatus.TRUNCATED,result.status); assertTrue(s.metrics.truncated)
        assertEquals(listOf(IncompleteReason.SIBLING_LIMIT),s.metrics.incompleteReasons)
        assertFalse(s.incomplete); assertEquals(SafetyDecision.ALLOW,gate(s))
        val diagnostic = CaptureDiagnostic.from(result,pkg,1000,true)
        assertTrue(diagnostic.automationUsable)
        assertEquals(listOf(IncompleteReason.SIBLING_LIMIT),diagnostic.incompleteReasons)
        assertEquals(7,s.nodes.size); assertEquals(7,s.metrics.normalizedCount)
        assertEquals((listOf("root","a")+(1..5).map { "label$it" }).map { "$pkg:id/$it" },s.nodes.map { it.viewIdResourceName })
        assertTrue(s.nodes.all { it.siblingTexts.size <= SnapshotLimits().maxSiblingTexts })
        assertEquals(SnapshotLimits().maxSiblingTexts,s.nodes.first { it.viewIdResourceName=="$pkg:id/a" }.siblingTexts.size)
    }
    @Test fun combinedTextAndSiblingLimitRemainUsable() {
        val result = capture(crowded(longText=true))
        assertEquals(setOf(IncompleteReason.TEXT_LIMIT,IncompleteReason.SIBLING_LIMIT),result.snapshot!!.metrics.incompleteReasons.toSet())
        assertEquals(CaptureStatus.TRUNCATED,result.status); assertFalse(result.snapshot!!.incomplete)
        assertTrue(CaptureDiagnostic.from(result,pkg,1000,true).automationUsable)
        assertEquals(SafetyDecision.ALLOW,gate(result.snapshot!!))
    }
    @Test fun siblingLimitWithNodeUnavailableRemainsBlocked() {
        val result = capture(crowded(failedChild=true))
        assertEquals(setOf(IncompleteReason.SIBLING_LIMIT,IncompleteReason.NODE_UNAVAILABLE),result.snapshot!!.metrics.incompleteReasons.toSet())
        assertTrue(result.snapshot!!.incomplete); assertEquals(SafetyDecision.BLOCK,gate(result.snapshot!!))
        assertFalse(CaptureDiagnostic.from(result,pkg,1000,true).automationUsable)
    }
    @Test fun siblingLimitWithTimeLimitRemainsBlocked() {
        val original = capture(crowded()).snapshot!!
        val s = AccessibilitySnapshot(original.snapshotId,original.sessionId,original.capturedAtEpochMs,pkg,pkg,
            original.windowClassName,original.trigger,original.nodes,original.prunedNodes,original.screenSignature,
            original.metrics.copy(incompleteReasons=listOf(IncompleteReason.SIBLING_LIMIT,IncompleteReason.TIME_LIMIT)))
        assertTrue(s.incomplete); assertEquals(SafetyDecision.BLOCK,gate(s))
        assertFalse(CaptureDiagnostic.from(CaptureResult(CaptureStatus.TRUNCATED,s),pkg,1000,true).automationUsable)
    }
    @Test fun siblingLimitedFreshAfterCaptureVerifiesClickUsingExistingReplay() {
        val before = capture(FakeNode(node("root",null).copy(clickable=false),listOf(FakeNode(node())))).snapshot!!
        val afterPattern = ScreenSignature(pkg,"Button",listOf("$pkg:id/after"),emptyList())
        val f = Flow(id="flow",name="Generic",description="Synthetic",sourcePackage=pkg,intentExamples=emptyList(),slots=emptyList(),
            canonicalUtterance="Open control",concreteSteps=listOf(Step("step",ActionType.CLICK,StepRole.NAVIGATION,StepBinding.FIXED,
                listOf(Selector(SelectorRung.RESOURCE_ID,pkg,NodeCriteria(resourceId=SelectorValue.Literal("$pkg:id/a")))),
                expectedBefore=before.screenSignature.copy(anchorLabels=emptyList()),expectedAfter=afterPattern)),
            taskTemplate=TaskTemplate(listOf(GoalNode("end",GoalPredicate(GoalKind.TASK_COMPLETE),allowedSkills=setOf(GenericSkill.ASK_USER))),"end"),
            terminalCondition=TerminalCondition(TerminalKind.COMPLETION,afterPattern))
        val requests = mutableListOf<ActionRequest>(); val logs = mutableListOf<RunLog>()
        val replay = ReplayCoordinator(object : PlatformActionPort {
            override fun dispatch(request: ActionRequest, complete: (Boolean)->Unit) { requests.add(request); complete(true) }
        },{1000L},{1000L},logs::add)
        replay.start(f,session,emptyMap()); replay.tick(before)
        assertEquals(1,requests.size); assertEquals(RunState.WAITING_POSTCONDITION,replay.state)
        val unrelated = capture(crowded())
        replay.tick(unrelated.snapshot!!.takeUnless { it.incomplete })
        assertTrue(logs.isEmpty()); assertEquals(RunState.WAITING_POSTCONDITION,replay.state)
        val after = capture(crowded(selected=true))
        assertEquals(listOf(IncompleteReason.SIBLING_LIMIT),after.snapshot!!.metrics.incompleteReasons)
        val delivered = after.snapshot!!.takeUnless { it.incomplete }
        assertNotNull(delivered); replay.tick(delivered)
        assertEquals(TerminalState.COMPLETED,logs.single().terminalState)
        assertEquals(StepState.COMPLETED,logs.single().steps.single().state)
    }
}
