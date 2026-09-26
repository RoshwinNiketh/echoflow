package com.echoflow.recording

import com.echoflow.accessibility.*
import com.echoflow.flow.ActionType
import com.echoflow.util.EchoFlowJson
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class TeachingCorrelationTest {
    private val pkg = "org.example.target"
    private val own = "org.example.own"
    private val sessions = AccessibilitySessionController()
    private var now = 0L
    private var wall = 100_000L
    private var serial = 0
    private val recorder = RecordingSessionController(sessions, own, nowMs = { now }, epochMs = { wall })
    private fun active() = sessions.state() as AccessibilitySessionState.Active
    private fun node(resource: String = "input", text: String? = "", editable: Boolean = true) = UiNodeDescriptor(
        "n${serial}", pkg, "Widget", "$pkg:id/$resource", text, "private description",
        NodeBounds(0, 0, 80, 40), true, true, false, editable, false, true, listOf(0), inputType = 1,
        siblingTexts = listOf("private sibling"))
    private fun publish(nodes: List<UiNodeDescriptor> = listOf(node()), partial: Boolean = false): AccessibilitySnapshot {
        val timestamp = ++wall
        val snapshot = AccessibilitySnapshot("snapshot${++serial}", active().sessionId, timestamp, pkg, pkg, "Window",
            SnapshotTrigger.WINDOW_CONTENT_CHANGED, frozen(nodes), frozen(nodes),
            ScreenSignature(pkg, "Window", listOf("anchor$serial"), listOf("private label")),
            SnapshotMetrics(1, nodes.size, nodes.size, nodes.size, 1, true, partial,
                if (partial) listOf(IncompleteReason.NODE_LIMIT) else emptyList(), SnapshotTrigger.WINDOW_CONTENT_CHANGED,
                timestamp, nodes.size, 0, 0, nodes.size, 0))
        val result = CaptureResult(if (partial) CaptureStatus.TRUNCATED else CaptureStatus.SUCCESS, snapshot)
        assertTrue(sessions.publish(active(), result)); recorder.onCapture(result)
        return snapshot
    }
    private fun ready(nodes: List<UiNodeDescriptor> = listOf(node())): AccessibilitySnapshot {
        sessions.start(pkg, wall); recorder.start(); return publish(nodes)
    }
    private fun event(trigger: SnapshotTrigger, source: UiNodeDescriptor? = node(), notification: Long = 10_000 + now,
                      packageName: String = pkg, sensitive: Boolean = false) = RecordingEvent(active().sessionId,
        packageName, trigger, ++wall, notification, source?.teachingSource(), sensitive)
    private fun focus(source: UiNodeDescriptor = node(), trigger: SnapshotTrigger = SnapshotTrigger.VIEW_FOCUSED) {
        recorder.onEvent(event(trigger, source))
    }
    private fun click(notification: Long = 10_000 + now) { recorder.onEvent(event(SnapshotTrigger.VIEW_CLICKED, null, notification)) }
    private fun tick(delta: Long = 401) { now += delta; recorder.tick() }
    private fun actions() = recorder.view().trace!!.actions
    private fun count(counter: CorrelationCounter) = recorder.view().eventDiagnostics.correlation.getValue(counter)

    @Test fun directClickRemainsExactlyOne() {
        ready(); recorder.onEvent(event(SnapshotTrigger.VIEW_CLICKED)); tick()
        assertEquals(listOf(ActionType.CLICK), actions().map { it.action })
        assertEquals(0L, count(CorrelationCounter.NULL_SOURCE_CLICKS))
    }
    @Test fun nullClickAloneTimesOutWithoutAction() {
        ready(); click(); assertTrue(actions().isEmpty()); assertNotNull(recorder.pendingCorrelationDelay())
        tick(); assertTrue(actions().isEmpty()); assertNull(recorder.pendingCorrelationDelay())
        assertEquals(1L, count(CorrelationCounter.CLICK_CORRELATION_TIMEOUT))
    }
    @Test fun focusBeforeClickCorrelatesOnlyAfterWindowCloses() {
        val before = ready(); focus(); now = 50; click()
        tick(399); assertTrue(actions().isEmpty()); tick(1)
        val action = actions().single(); assertEquals(ActionType.CLICK, action.action)
        assertEquals(before.screenSignature.anchorViewIds, action.screenBefore.anchorViewIds)
        assertEquals(1L, count(CorrelationCounter.CLICK_CORRELATED_FROM_FOCUS))
    }
    @Test fun focusAfterClickCorrelatesAgainstOriginalBefore() {
        val before = ready(); click(); now = 100; publish(); focus(); tick(301)
        assertEquals(before.screenSignature.anchorViewIds, actions().single().screenBefore.anchorViewIds)
        assertNotNull(actions().single().screenAfter)
    }
    @Test fun selectionCanSupplyUniqueClickCandidate() {
        ready(); click(); now = 100; focus(trigger = SnapshotTrigger.VIEW_SELECTED); tick()
        assertEquals(1, actions().size); assertEquals(1L, count(CorrelationCounter.CLICK_CORRELATED_FROM_SELECTION))
    }
    @Test fun focusAndSelectionAloneRemainNonActions() {
        ready(); focus(); focus(trigger = SnapshotTrigger.VIEW_SELECTED); publish(); tick()
        assertTrue(actions().isEmpty()); assertEquals(1L, count(CorrelationCounter.FOCUS_RESOLVED))
        assertEquals(1L, count(CorrelationCounter.SELECTION_RESOLVED))
    }
    @Test fun eventTimeNotWallOrReceiptTimeDeterminesCorrelation() {
        ready(); recorder.onEvent(event(SnapshotTrigger.VIEW_FOCUSED, notification = 1_000))
        click(notification = 9_000); tick()
        assertTrue(actions().isEmpty()); assertEquals(1L, count(CorrelationCounter.CLICK_CORRELATION_TIMEOUT))
    }
    @Test fun oldReceiptIsNotReusedEvenWithMatchingEventTime() {
        ready(); recorder.onEvent(event(SnapshotTrigger.VIEW_FOCUSED, notification = 7))
        now = 501; click(notification = 7); tick(); assertTrue(actions().isEmpty())
    }
    @Test fun twoCandidatesWithinWindowFailClosed() {
        val a = node("a"); val b = node("b"); ready(listOf(a, b))
        focus(a); click(); now = 100; focus(b); tick()
        assertTrue(actions().isEmpty()); assertEquals(1L, count(CorrelationCounter.CLICK_CORRELATION_AMBIGUOUS))
    }
    @Test fun moreThanTwoSignalsCannotEvictCompetingCandidate() {
        val nodes = listOf(node("a"), node("b"), node("c")); ready(nodes)
        nodes.forEach { focus(it); now += 10 }; click(); tick()
        assertTrue(actions().isEmpty()); assertEquals(1L, count(CorrelationCounter.CLICK_CORRELATION_AMBIGUOUS))
    }
    @Test fun ambiguousSourceDoesNotCorrelate() {
        val a = node(); ready(listOf(a, a.copy(nodeId = "other"))); click(); focus(a); tick()
        assertTrue(actions().isEmpty()); assertEquals(1L, count(CorrelationCounter.FOCUS_AMBIGUOUS))
    }
    @Test fun unresolvedFocusSourceDoesNotCorrelate() {
        ready(); click(); focus(node("missing")); tick(); assertTrue(actions().isEmpty())
        assertEquals(1L, count(CorrelationCounter.FOCUS_UNRESOLVED))
    }
    @Test fun missingFocusAndSelectionSourcesAreCounted() {
        ready(); recorder.onEvent(event(SnapshotTrigger.VIEW_FOCUSED, null))
        recorder.onEvent(event(SnapshotTrigger.VIEW_SELECTED, null))
        assertEquals(1L, count(CorrelationCounter.FOCUS_SOURCE_MISSING))
        assertEquals(1L, count(CorrelationCounter.SELECTION_SOURCE_MISSING)); assertTrue(actions().isEmpty())
    }
    @Test fun foreignFocusAndSelectionNeverSupplyCandidates() {
        ready(); click()
        recorder.onEvent(event(SnapshotTrigger.VIEW_FOCUSED, packageName = "org.foreign.app"))
        recorder.onEvent(event(SnapshotTrigger.VIEW_SELECTED, packageName = own)); tick()
        assertTrue(actions().isEmpty()); assertEquals(0L, count(CorrelationCounter.FOCUS_SOURCE_PRESENT))
    }
    @Test fun sensitiveSourceCannotSupplyCandidate() {
        ready(); click(); focus(node().copy(password = true, text = "secret password")); tick()
        assertTrue(actions().isEmpty()); assertEquals(1L, count(CorrelationCounter.SENSITIVE_EDITABLE_OMITTED))
    }
    @Test fun disabledAndInvisibleNodesAreNotPlausible() {
        for (target in listOf(node().copy(enabled = false), node().copy(visibleToUser = false))) {
            ready(listOf(target)); click(); focus(target); tick(); assertTrue(actions().isEmpty())
        }
    }
    @Test fun nonClickableNonEditableFocusIsNotAClickTarget() {
        val target = node(editable = false).copy(clickable = false); ready(listOf(target)); focus(target); click(); tick()
        assertTrue(actions().isEmpty())
    }
    @Test fun repeatedNullNotificationDoesNotResetDeadlineOrDuplicateClick() {
        ready(); focus(); click(notification = 10_000); now = 50; click(notification = 10_000)
        tick(350); assertEquals(1, actions().size); assertNull(recorder.pendingCorrelationDelay())
    }
    @Test fun directDuplicateAfterCorrelatedClickUsesExistingSuppression() {
        ready(); focus(); click(notification = 10_000); tick()
        recorder.onEvent(event(SnapshotTrigger.VIEW_CLICKED, notification = 10_000))
        assertEquals(1, actions().size)
        assertEquals(RecordingDiagnostic.DUPLICATE_OMITTED, recorder.view().lastDiagnostic)
    }
    @Test fun directClickPreemptsPendingFallback() {
        ready(); focus(); click(notification = 10_000)
        recorder.onEvent(event(SnapshotTrigger.VIEW_CLICKED, notification = 10_000)); tick()
        assertEquals(1, actions().size); assertEquals(1L, count(CorrelationCounter.CLICK_CORRELATION_CANCELLED))
    }
    @Test fun secondDistinctPendingClickFailsClosed() {
        ready(); focus(); click(notification = 10_000); now = 20; click(notification = 456); tick()
        assertTrue(actions().isEmpty()); assertEquals(1L, count(CorrelationCounter.CLICK_COMPETING_NOTIFICATION))
    }
    @Test fun stopCancelsPendingClickAndFreezesCounters() {
        ready(); focus(); click(); recorder.stop(); val saved = recorder.view().eventDiagnostics
        tick(); assertTrue(actions().isEmpty()); assertEquals(saved, recorder.view().eventDiagnostics)
    }
    @Test fun newTeachingStartClearsPendingAndFocusEvidence() {
        ready(); focus(); click(); recorder.start(); click(); tick()
        assertTrue(actions().isEmpty()); assertEquals(1L, count(CorrelationCounter.CLICK_CORRELATION_TIMEOUT))
    }
    @Test fun observationReplacementRejectsOldSessionSignal() {
        ready(); val old = event(SnapshotTrigger.VIEW_FOCUSED); click()
        sessions.start(pkg, ++wall); recorder.start(); publish(); recorder.onEvent(old); click(); tick()
        assertTrue(actions().isEmpty()); assertEquals(0L, count(CorrelationCounter.FOCUS_RESOLVED))
    }
    @Test fun directTextStillWorks() {
        ready(); recorder.onEvent(event(SnapshotTrigger.VIEW_TEXT_CHANGED)); publish(listOf(node(text = "phrase")))
        assertEquals(ActionType.SET_TEXT, actions().single().action)
    }
    @Test fun unchangedEditableContentDoesNotRecordText() {
        ready(); focus(); repeat(4) { now += 50; publish() }; assertTrue(actions().isEmpty())
        assertEquals(0L, count(CorrelationCounter.EDITABLE_FINGERPRINT_CHANGES))
    }
    @Test fun changedEditableContentRecordsRedactedTextWithRealSignatures() {
        val before = ready(); focus(); now = 100; val after = publish(listOf(node(text = "network speed test")))
        val action = actions().single()
        assertEquals(ActionType.SET_TEXT, action.action); assertEquals("[REDACTED]", action.redactedInput)
        assertEquals(before.screenSignature.anchorViewIds, action.screenBefore.anchorViewIds)
        assertEquals(after.screenSignature.anchorViewIds, action.screenAfter!!.anchorViewIds)
        assertEquals(1L, count(CorrelationCounter.FALLBACK_TEXT_ACCEPTED))
    }
    @Test fun multipleTypingChangesCoalesceToOneAction() {
        ready(); focus()
        for (value in listOf("n", "net", "network")) { now += 100; publish(listOf(node(text = value))) }
        assertEquals(1, actions().size); assertEquals(2L, count(CorrelationCounter.FALLBACK_TEXT_COALESCED))
    }
    @Test fun directThenFallbackDoesNotDuplicateEvenAfterQuietFlush() {
        ready(); focus(); recorder.onEvent(event(SnapshotTrigger.VIEW_TEXT_CHANGED)); tick(700)
        publish(listOf(node(text = "network"))); assertEquals(1, actions().size)
        assertEquals(1L, count(CorrelationCounter.FALLBACK_TEXT_COALESCED))
    }
    @Test fun fallbackThenDirectUsesSamePendingTextAction() {
        ready(); focus(); now = 100; publish(listOf(node(text = "network")))
        recorder.onEvent(event(SnapshotTrigger.VIEW_TEXT_CHANGED)); publish(listOf(node(text = "network")))
        assertEquals(1, actions().size)
    }
    @Test fun noFocusNoTextFallbackDespiteContentChanges() {
        ready(); recorder.onEvent(event(SnapshotTrigger.WINDOW_CONTENT_CHANGED))
        publish(listOf(node(text = "changed"))); assertTrue(actions().isEmpty())
    }
    @Test fun nonEditableFocusCannotStartTextEpisode() {
        val target = node(editable = false); ready(listOf(target)); focus(target)
        publish(listOf(target.copy(text = "changed"))); assertTrue(actions().isEmpty())
        assertEquals(0L, count(CorrelationCounter.EDITABLE_FOCUS_EPISODES))
    }
    @Test fun sensitiveCanonicalFieldNeverStartsFingerprintEpisode() {
        val target = node(text = "secret password").copy(password = true)
        ready(listOf(target)); focus(node()); publish(listOf(target.copy(text = "different password")))
        assertTrue(actions().isEmpty()); assertEquals(0L, count(CorrelationCounter.EDITABLE_FINGERPRINT_CHANGES))
        assertEquals(0L, count(CorrelationCounter.EDITABLE_FOCUS_EPISODES))
    }
    @Test fun passwordInputTypeIsSensitiveEvenWhenPasswordFlagIsFalse() {
        val target = node(text = "secret").copy(inputType = 0x81)
        ready(listOf(target)); focus(node()); publish(listOf(target.copy(text = "changed")))
        assertTrue(actions().isEmpty()); assertEquals(0L, count(CorrelationCounter.EDITABLE_FINGERPRINT_CHANGES))
    }
    @Test fun laterSensitiveSnapshotEndsEditingEpisode() {
        ready(); focus(); publish(listOf(node(text = "secret").copy(password = true)))
        publish(listOf(node(text = "ordinary"))); assertTrue(actions().isEmpty())
    }
    @Test fun unknownNullContentCannotBeComparedAsEmptyText() {
        ready(listOf(node(text = null))); focus(); publish(listOf(node(text = "typed")))
        assertTrue(actions().isEmpty()); assertEquals(0L, count(CorrelationCounter.EDITABLE_FINGERPRINT_CHANGES))
    }
    @Test fun expiredEditingEpisodeCannotInferText() {
        ready(); focus(); now = 2_001; publish(listOf(node(text = "late"))); assertTrue(actions().isEmpty())
    }
    @Test fun textBurstsRetainExistingHardMaximum() {
        ready(); focus()
        repeat(8) { now += 300; publish(listOf(node(text = "value$it"))) }
        assertEquals(2, actions().size)
    }
    @Test fun quietGapSeparatesTextBursts() {
        ready(); focus(); now = 100; publish(listOf(node(text = "first")))
        now = 801; publish(listOf(node(text = "second"))); assertEquals(2, actions().size)
    }
    @Test fun changedSnapshotLocalIdDoesNotBreakIdentity() {
        ready(); focus(); publish(listOf(node(text = "typed").copy(nodeId = "completelyNew")))
        assertEquals(1, actions().size)
    }
    @Test fun ambiguousLaterEditableTargetCannotInferText() {
        ready(); focus(); val a = node(text = "typed"); publish(listOf(a, a.copy(nodeId = "other")))
        assertTrue(actions().isEmpty())
    }
    @Test fun newTeachingStartDropsOldFingerprintsAndEditingEpisode() {
        ready(); focus(); recorder.start(); publish(listOf(node(text = "new"))); assertTrue(actions().isEmpty())
        focus(); publish(listOf(node(text = "newer"))); assertEquals(1, actions().size)
    }
    @Test fun traceDiagnosticsAndSerializationContainNoLiteralContent() {
        ready(); focus(); publish(listOf(node(text = "network speed test")))
        val view = recorder.view()
        val output = view.trace.toString() + view.eventDiagnostics + EchoFlowJson.format.encodeToString(view.trace!!)
        for (literal in listOf("network speed test", "private description", "private sibling", "private label"))
            assertFalse(output.contains(literal))
        assertTrue(actions().all { it.target!!.text == null && it.target.contentDescription == null && it.target.siblingTexts.isEmpty() })
    }
    @Test fun benignForeignNoiseDoesNotDestroyBeforeOrTextBurst() {
        ready(); focus(); now = 100; publish(listOf(node(text = "n")))
        recorder.onEvent(event(SnapshotTrigger.VIEW_CLICKED, packageName = "org.keyboard.app"))
        assertEquals(RecordingState.RECORDING, recorder.view().state)
        now = 200; publish(listOf(node(text = "network"))); assertEquals(1, actions().size)
    }
    @Test fun confirmedEchoFlowDepartureCancelsCorrelationButPreservesActions() {
        ready(); recorder.onEvent(event(SnapshotTrigger.VIEW_CLICKED)); focus(); click(notification = 20_000)
        recorder.onCapture(sessions.packageMismatch(active(), own, SnapshotTrigger.WINDOW_STATE_CHANGED, ++wall))
        tick(); assertEquals(1, actions().size); assertEquals(RecordingState.WAITING_FOR_TARGET_SNAPSHOT, recorder.view().state)
        publish(); focus(); click(); tick(); assertEquals(2, actions().size)
    }
    @Test fun partialSnapshotInvalidatesClickAndEditingEvidence() {
        ready(); focus(); click(); publish(listOf(node(text = "partial")), partial = true)
        tick(); publish(listOf(node(text = "complete"))); assertTrue(actions().isEmpty())
    }
    @Test fun historicalSuccessCannotReviveAfterDeparture() {
        ready(); focus()
        recorder.onCapture(sessions.packageMismatch(active(), "org.other.app", SnapshotTrigger.WINDOW_STATE_CHANGED, ++wall))
        click(); tick(); assertTrue(actions().isEmpty())
        assertNotNull(sessions.repository.read().latestSuccessfulSnapshot)
        assertNull(sessions.repository.read().currentSnapshot)
    }
    @Test fun stoppedCountersAndCorrelationViewsAreImmutable() {
        ready(); focus(); click(); recorder.stop(); val diagnostics = recorder.view().eventDiagnostics
        assertThrows(UnsupportedOperationException::class.java) { (diagnostics.correlation as MutableMap).clear() }
        tick(); assertEquals(diagnostics, recorder.view().eventDiagnostics)
    }
    @Test fun invalidCorrelationLimitsRejected() {
        assertThrows(IllegalArgumentException::class.java) { CorrelationLimits(clickWindowMs = 501) }
        assertThrows(IllegalArgumentException::class.java) { CorrelationLimits(editingQuietMs = 0) }
    }
    @Test fun lateDirectSignalForAlreadyRecordedContentDoesNotDuplicate() {
        ready(); focus(); now = 100; publish(listOf(node(text = "typed"))); tick(700)
        recorder.onEvent(event(SnapshotTrigger.VIEW_TEXT_CHANGED)); publish(listOf(node(text = "typed")))
        assertEquals(1, actions().size); assertEquals(1L, count(CorrelationCounter.DIRECT_TEXT_COVERED_BY_FALLBACK))
    }
    @Test fun newContentAfterCoveredDirectSignalCanStillRecord() {
        ready(); focus(); now = 100; publish(listOf(node(text = "first"))); tick(700)
        recorder.onEvent(event(SnapshotTrigger.VIEW_TEXT_CHANGED)); publish(listOf(node(text = "second")))
        assertEquals(2, actions().size)
    }
    @Test fun excessivelyLateTimerCannotAcceptAnOldCandidate() {
        ready(); focus(); click(); tick(900)
        assertTrue(actions().isEmpty()); assertEquals(1L, count(CorrelationCounter.CLICK_CORRELATION_TIMEOUT))
    }
    @Test fun skippedSensitiveFocusInspectionIsNotMissingSource() {
        ready(); recorder.onEvent(event(SnapshotTrigger.VIEW_FOCUSED, null, sensitive = true)
            .copy(sourceInspection = SourceInspection(skipped = true)))
        assertEquals(1L, count(CorrelationCounter.FOCUS_SOURCE_SKIPPED))
        assertEquals(0L, count(CorrelationCounter.FOCUS_SOURCE_MISSING))
    }
    @Test fun failedSelectionInspectionIsNotMissingSource() {
        ready(); recorder.onEvent(event(SnapshotTrigger.VIEW_SELECTED, null)
            .copy(sourceInspection = SourceInspection(readFailed = true)))
        assertEquals(1L, count(CorrelationCounter.SELECTION_SOURCE_READ_FAILED))
        assertEquals(0L, count(CorrelationCounter.SELECTION_SOURCE_MISSING))
    }

    @Test fun correlationHittingActionLimitCannotReopenStoppedRecorderDuringSameEvent() {
        val limited = RecordingSessionController(sessions, own, RecordingLimits(maxActions = 1), { now }, { wall })
        sessions.start(pkg, wall); limited.start(); publish()
        limited.onCapture(sessions.repository.read().latestResult!!)
        limited.onEvent(event(SnapshotTrigger.VIEW_CLICKED))
        limited.onEvent(event(SnapshotTrigger.VIEW_FOCUSED))
        limited.onEvent(event(SnapshotTrigger.VIEW_CLICKED, null))
        now = 401
        limited.onEvent(event(SnapshotTrigger.VIEW_CLICKED, notification = 20_000))
        assertEquals(RecordingState.STOPPED, limited.view().state)
        assertEquals(1, limited.view().trace!!.actions.size)
        assertEquals(RecordingDiagnostic.ACTION_LIMIT_REACHED, limited.view().lastDiagnostic)
    }

}
