package com.echoflow.recording

import com.echoflow.accessibility.*
import org.junit.Assert.*
import org.junit.Test

class TeachingTouchEpisodeTest {
    private val pkg = "org.example.target"
    private val session = "session"
    private val tracker = TeachingTouchEpisodeTracker(session, pkg)
    private fun node(id: String = "input", focused: Boolean? = false, editable: Boolean = true) = UiNodeDescriptor(
        "local", pkg, "Widget", id, "literal-input", "private-description", NodeBounds(1, 2, 30, 40),
        true, true, false, editable, false, true, listOf(0), siblingTexts = listOf("private-sibling"),
        focused = focused, selected = false)
    private fun snapshot(id: String = "before", nodes: List<UiNodeDescriptor> = listOf(node()),
        sessionId: String = session, target: String = pkg, foreground: String = pkg, incomplete: Boolean = false,
        epoch: Long = 100): AccessibilitySnapshot = AccessibilitySnapshot(id, sessionId, epoch, target, foreground, null,
        SnapshotTrigger.WINDOW_CONTENT_CHANGED, frozen(nodes), frozen(nodes),
        ScreenSignature(pkg, "Window", listOf("input"), listOf("private-label")),
        SnapshotMetrics(1, nodes.size, nodes.size, nodes.size, 1, true, incomplete, emptyList(),
            SnapshotTrigger.WINDOW_CONTENT_CHANGED, epoch, 0, 0, 0, 0, 0))
    private fun begin(before: AccessibilitySnapshot? = snapshot(), current: Boolean = true) = tracker.start(10, 0, current, before)
    private fun end(current: Boolean = true) = tracker.end(110, 100, current, 101)
    private fun after(nodes: List<UiNodeDescriptor> = listOf(node(focused = true))) = snapshot("after", nodes, epoch = 102)
    private fun count(key: TouchCounter, now: Long = 300) = tracker.view(now).counters.getValue(key)
    private fun diff(before: List<UiNodeDescriptor>, after: List<UiNodeDescriptor>): TouchDiff = TouchStructuralDiff.compare(
        TouchStructure.from(snapshot(nodes = before), session, pkg, true)!!,
        TouchStructure.from(snapshot("after", after), session, pkg, true)!!)

    @Test fun startCreatesOneActiveEpisode() {
        begin(); assertEquals(TouchState.TOUCH_ACTIVE, tracker.view(0).state)
        assertEquals(1L, count(TouchCounter.TOUCH_EPISODES_STARTED))
    }
    @Test fun endCompletesEpisodeAndWaitsForAfter() {
        begin(); assertTrue(end()); assertEquals(TouchState.IDLE, tracker.view(100).state)
        assertEquals(1L, count(TouchCounter.TOUCH_EPISODES_COMPLETED)); assertNotNull(tracker.pendingDelay(100))
    }
    @Test fun endWithoutStartIsIgnored() {
        assertFalse(end()); assertNull(tracker.view(100).last); assertNull(tracker.pendingDelay(100))
    }
    @Test fun nestedStartAbortsPriorEpisodeAndResetsBefore() {
        begin(); tracker.start(20, 10, false, snapshot()); end(false)
        assertEquals(1L, count(TouchCounter.TOUCH_EPISODES_ABORTED))
        assertNull(tracker.view(300).last!!.beforeSnapshotId)
        assertEquals(2L, count(TouchCounter.TOUCH_EPISODES_STARTED))
    }
    @Test fun hardReceiptTimeoutAbortsAndEndCannotRevive() {
        begin(); tracker.tick(5_000); assertFalse(tracker.end(20, 5_001, true, 101))
        assertEquals(1L, count(TouchCounter.TOUCH_EPISODES_ABORTED, 5_001)); assertNull(tracker.pendingDelay(5_001))
    }
    @Test fun platformEventDurationAlsoHasHardBound() {
        begin(); assertFalse(tracker.end(5_010, 100, true, 101)); assertEquals(1L, count(TouchCounter.TOUCH_EPISODES_ABORTED))
    }
    @Test fun reversedEndTimestampFailsClosed() {
        begin(); assertFalse(tracker.end(9, 100, true, 101)); assertEquals(1L, count(TouchCounter.TOUCH_EPISODES_ABORTED))
    }
    @Test fun wrongSessionCannotSupplyBeforeOrAfter() {
        begin(snapshot(sessionId = "old")); end(); tracker.snapshot(snapshot("after", sessionId = "old", epoch = 102), true, 300)
        assertNull(tracker.view(300).last!!.beforeSnapshotId); assertNull(tracker.view(300).last!!.afterSnapshotId)
    }
    @Test fun wrongTargetCannotSupplyBeforeOrAfter() {
        begin(snapshot(target = "foreign")); end(); tracker.snapshot(snapshot("after", target = "foreign", epoch = 102), true, 300)
        assertNull(tracker.view(300).last!!.beforeSnapshotId); assertNull(tracker.view(300).last!!.afterSnapshotId)
    }
    @Test fun wrongForegroundCannotSupplyBeforeOrAfter() {
        begin(snapshot(foreground = "foreign")); end(); tracker.snapshot(snapshot("after", foreground = "foreign", epoch = 102), true, 300)
        assertNull(tracker.view(300).last!!.beforeSnapshotId); assertNull(tracker.view(300).last!!.afterSnapshotId)
    }
    @Test fun incompleteSnapshotsCannotSupplyBeforeOrAfter() {
        begin(snapshot(incomplete = true)); end(); tracker.snapshot(snapshot("after", incomplete = true, epoch = 102), true, 300)
        assertNull(tracker.view(300).last!!.beforeSnapshotId); assertNull(tracker.view(300).last!!.afterSnapshotId)
    }
    @Test fun foreignContextCannotSupplyBeforeOrAfter() {
        begin(current = false); assertFalse(end(false)); tracker.snapshot(after(), false, 300)
        assertNull(tracker.view(300).last!!.beforeSnapshotId); assertNull(tracker.view(300).last!!.afterSnapshotId)
    }
    @Test fun unknownContextDuringEpisodePreventsAfterEvenIfTargetReturns() {
        begin(); tracker.contextUnavailable(); assertFalse(end()); tracker.snapshot(after(), true, 300)
        assertNull(tracker.view(300).last!!.afterSnapshotId)
    }
    @Test fun contextLossWhileAwaitingAfterCancelsAssociation() {
        begin(); end(); tracker.contextUnavailable(); tracker.snapshot(after(), true, 300)
        assertNull(tracker.view(300).last!!.afterSnapshotId)
    }
    @Test fun nonCurrentAfterCannotSupplyEvidenceEvenWhenComplete() {
        begin(); end(); tracker.snapshot(after(), false, 300)
        assertNull(tracker.view(300).last!!.afterSnapshotId)
    }
    @Test fun structuralSignatureChangeIsCounted() {
        begin(snapshot(nodes = listOf(node("old"))))
        end()
        val changed = AccessibilitySnapshot("changed", session, 102, pkg, pkg, null,
            SnapshotTrigger.WINDOW_CONTENT_CHANGED, listOf(node()), listOf(node()),
            ScreenSignature(pkg, "OtherWindow", listOf("new"), listOf("private-label")),
            snapshot().metrics)
        tracker.snapshot(changed, true, 300)
        assertTrue(tracker.view(300).last!!.diff!!.screenSignatureChanged)
        assertEquals(1L, count(TouchCounter.TOUCH_WITH_SCREEN_CHANGE))
    }
    @Test fun afterMustBeNewAndAfterEndAndSettle() {
        begin(); end(); tracker.snapshot(snapshot(), true, 300)
        tracker.snapshot(snapshot("different", epoch = 100), true, 300)
        tracker.snapshot(after(), true, 249); assertNull(tracker.view(249).last!!.afterSnapshotId)
        tracker.snapshot(after(), true, 250); assertEquals("after", tracker.view(250).last!!.afterSnapshotId)
        assertEquals(1L, count(TouchCounter.TOUCH_WITH_TARGET_AFTER))
    }
    @Test fun afterWaitIsBoundedAndDoesNotRevive() {
        begin(); end(); tracker.snapshot(after(), true, 1_100)
        assertNull(tracker.view(1_100).last!!.afterSnapshotId); assertNull(tracker.pendingDelay(1_100))
    }
    @Test fun newStartCannotReceiveOldEpisodeAfter() {
        begin(); end(); tracker.start(210, 200, true, snapshot("new-before")); tracker.snapshot(after(), true, 300)
        assertNull(tracker.view(300).last!!.afterSnapshotId); assertEquals(TouchState.TOUCH_ACTIVE, tracker.view(300).state)
    }
    @Test fun duplicateEndDiscardsPendingAfterSafely() {
        begin(); end(); assertFalse(tracker.end(120, 110, true, 102)); tracker.snapshot(after(), true, 300)
        assertEquals(1L, count(TouchCounter.TOUCH_EPISODES_COMPLETED)); assertNull(tracker.view(300).last!!.afterSnapshotId)
    }
    @Test fun semanticTypesAreFixedAndCountedWithinEpisode() {
        begin()
        val types = listOf(SnapshotTrigger.VIEW_CLICKED, SnapshotTrigger.VIEW_FOCUSED, SnapshotTrigger.VIEW_SELECTED,
            SnapshotTrigger.VIEW_SCROLLED, SnapshotTrigger.VIEW_TEXT_CHANGED)
        types.forEach { tracker.semantic(it, true, 20, 10) }; end()
        assertEquals(types.associateWith { 1L }, tracker.view(300).last!!.semantics)
        listOf(TouchCounter.TOUCH_WITH_CLICK_EVENT, TouchCounter.TOUCH_WITH_FOCUS_EVENT, TouchCounter.TOUCH_WITH_SELECTION_EVENT,
            TouchCounter.TOUCH_WITH_SCROLL_EVENT, TouchCounter.TOUCH_WITH_TEXT_EVENT).forEach { assertEquals(1L, count(it)) }
    }
    @Test fun scrollInsideOutsideAndTargetSubsetAreDistinct() {
        tracker.semantic(SnapshotTrigger.VIEW_SCROLLED, true, 0, 0)
        begin(); tracker.semantic(SnapshotTrigger.VIEW_SCROLLED, true, 20, 10)
        tracker.semantic(SnapshotTrigger.VIEW_SCROLLED, false, 21, 11); end()
        tracker.semantic(SnapshotTrigger.VIEW_SCROLLED, false, 120, 110)
        assertEquals(2L, count(TouchCounter.SCROLL_INSIDE_TOUCH)); assertEquals(2L, count(TouchCounter.SCROLL_OUTSIDE_TOUCH))
        assertEquals(1L, count(TouchCounter.TARGET_SCROLL_INSIDE_TOUCH)); assertEquals(1L, count(TouchCounter.TARGET_SCROLL_OUTSIDE_TOUCH))
    }
    @Test fun lateOlderSemanticNotificationCannotJoinNewTouch() {
        begin(); tracker.semantic(SnapshotTrigger.VIEW_SCROLLED, true, 9, 10); end()
        assertEquals(0L, count(TouchCounter.SCROLL_INSIDE_TOUCH)); assertEquals(1L, count(TouchCounter.SCROLL_OUTSIDE_TOUCH))
    }
    @Test fun uniqueFocusedTransitionDetected() {
        val result = diff(listOf(node(editable = false)), listOf(node(focused = true, editable = false)))
        assertEquals(1, result.becameFocused); assertNotNull(result.uniqueFocused); assertNull(result.uniqueEditableFocused)
    }
    @Test fun uniqueEditableFocusedTransitionDetected() {
        val result = diff(listOf(node()), listOf(node(focused = true)))
        assertEquals(1, result.editableBecameFocused); assertNotNull(result.uniqueEditableFocused)
    }
    @Test fun multipleFocusedCandidatesAreAmbiguous() {
        val result = diff(listOf(node("a"), node("b")), listOf(node("a", true), node("b", true)))
        assertEquals(2, result.becameFocused); assertTrue(result.ambiguous); assertNull(result.uniqueFocused)
    }
    @Test fun unknownOrUnchangedFocusIsNotATransition() {
        assertEquals(0, diff(listOf(node(focused = null)), listOf(node(focused = true))).becameFocused)
        assertEquals(0, diff(listOf(node(focused = true)), listOf(node(focused = true))).becameFocused)
    }
    @Test fun selectedTransitionDetected() {
        val result = diff(listOf(node()), listOf(node().copy(selected = true)))
        assertEquals(1, result.becameSelected); assertNotNull(result.uniqueSelected)
    }
    @Test fun newAndDisappearedEditableDetected() {
        val result = diff(listOf(node("old")), listOf(node("new")))
        assertEquals(1, result.newEditable); assertEquals(1, result.disappearedEditable)
        assertTrue(result.actionableSetChanged); assertTrue(result.resourceIdSetChanged); assertTrue(result.structuralTreeChanged)
    }
    @Test fun unchangedStructureAndLiteralOnlyChangesDoNotChangeDiff() {
        val result = diff(listOf(node()), listOf(node().copy(text = "new literal", contentDescription = "new description")))
        assertFalse(result.screenSignatureChanged); assertFalse(result.structuralTreeChanged); assertFalse(result.actionableSetChanged)
    }
    @Test fun snapshotLocalIdsAreIgnored() {
        assertFalse(diff(listOf(node()), listOf(node().copy(nodeId = "different", parentNodeId = "different"))).structuralTreeChanged)
    }
    @Test fun duplicateStructuralIdentitiesAreAmbiguous() {
        val result = diff(listOf(node(), node()), listOf(node(focused = true)))
        assertTrue(result.ambiguous); assertNull(result.uniqueFocused)
    }
    @Test fun projectionsAndDiffNeverRetainLiteralLabelsOrSensitiveNodes() {
        val secret = node("password").copy(password = true, text = "password-value")
        val structure = TouchStructure.from(snapshot(nodes = listOf(node(), secret)), session, pkg, true)!!
        assertEquals(1, structure.nodes.size)
        val result = diff(listOf(node(), secret), listOf(node(focused = true), secret.copy(focused = true)))
        val output = structure.toString() + result.toString()
        listOf("literal-input", "private-description", "private-sibling", "private-label", "password-value", "password").forEach {
            assertFalse(output.contains(it))
        }
    }
    @Test fun sensitiveInputTypeIsExcludedEvenWithoutPasswordFlag() {
        val secret = node().copy(inputType = 129)
        assertTrue(TouchStructure.from(snapshot(nodes = listOf(secret)), session, pkg, true)!!.nodes.isEmpty())
    }
    @Test fun foreignNodeRejectsEntireProjection() {
        assertNull(TouchStructure.from(snapshot(nodes = listOf(node().copy(packageName = "foreign"))), session, pkg, true))
    }
    @Test fun projectionHasHardNodeBound() {
        assertNull(TouchStructure.from(snapshot(nodes = List(5_001) { node() }), session, pkg, true))
    }
    @Test fun stopFreezesAllDiagnosticsAndCancelsAfter() {
        begin(); end(); tracker.stop(); val frozen = tracker.view(100)
        tracker.start(200, 200, true, snapshot()); tracker.end(300, 300, true, 102)
        tracker.semantic(SnapshotTrigger.VIEW_SCROLLED, true, 210, 200); tracker.snapshot(after(), true, 300)
        assertEquals(frozen, tracker.view(10_000)); assertNull(tracker.pendingDelay(10_000))
    }
    @Test fun stopAbortsActiveEpisode() {
        begin(); tracker.stop(); assertEquals(1L, count(TouchCounter.TOUCH_EPISODES_ABORTED))
        assertEquals(TouchState.IDLE, tracker.view(300).state)
    }
    @Test fun displayIsOnlyFixedCountersAndStructuralBooleansOrCounts() {
        begin(); end(); tracker.snapshot(after(), true, 300)
        val rendered = tracker.view(300).touchDisplay()
        listOf("literal-input", "private-description", "private-sibling", "private-label", "NodeBounds", pkg, "Widget").forEach {
            assertFalse(rendered.contains(it))
        }
        assertTrue(rendered.contains("before=true after=true")); assertTrue(rendered.contains("focused=1"))
    }
    @Test fun completedDiffCountersAreCountedOnlyOnce() {
        begin(); end(); tracker.snapshot(after(), true, 300); tracker.snapshot(after(), true, 400)
        assertEquals(1L, count(TouchCounter.TOUCH_UNIQUE_FOCUSED_NODE, 400))
        assertEquals(1L, count(TouchCounter.TOUCH_UNIQUE_EDITABLE_FOCUSED_NODE, 400))
    }
    @Test fun countersAndPathsAreImmutableCopies() {
        begin(); val view = tracker.view(0); end(); assertEquals(0L, view.counters.getValue(TouchCounter.TOUCH_EPISODES_COMPLETED))
        try { (view.counters as MutableMap)[TouchCounter.TOUCH_EPISODES_COMPLETED] = 9; fail() } catch (_: UnsupportedOperationException) { }
        val path = mutableListOf(1); val projected = TouchStructure.from(snapshot(nodes = listOf(node().copy(childIndexPath = path))), session, pkg, true)!!
        path.add(2); assertEquals(listOf(1), projected.nodes.single().identity.path)
    }
}
