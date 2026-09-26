package com.echoflow.recording

import com.echoflow.accessibility.*
import com.echoflow.flow.ActionType
import com.echoflow.util.EchoFlowJson
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class TeachingRecorderTest {
    private val pkg = "org.example.target"
    private val own = "org.example.echoflow"
    private val sessions = AccessibilitySessionController()
    private var now = 0L
    private var wall = 100L
    private var sequence = 0L
    private val recorder = RecordingSessionController(sessions, own, nowMs = { now }, epochMs = { wall })
    private fun active() = sessions.state() as AccessibilitySessionState.Active
    private fun node(id: String = "n1", resource: String = "$pkg:id/search", editable: Boolean = false,
                     password: Boolean = false, text: String? = null, bounds: NodeBounds = NodeBounds(0, 0, 40, 40)) = UiNodeDescriptor(
        id, pkg, "Widget", resource, text, text, bounds, true, true, false, editable,
        password, true, listOf(0), siblingTexts = listOfNotNull(text), inputType = if (password) 0x81 else 1,
        supportedActions = listOf(16))
    private fun source(node: UiNodeDescriptor) = RecordingSource(node.packageName, node.viewIdResourceName,
        node.className, node.bounds, node.clickable, node.editable, node.password)
    private fun publish(nodes: List<UiNodeDescriptor> = listOf(node()), partial: Boolean = false): CaptureResult {
        val snapshot = snapshot(nodes, partial)
        val result = CaptureResult(if (partial) CaptureStatus.TRUNCATED else CaptureStatus.SUCCESS, snapshot)
        assertTrue(sessions.publish(active(), result))
        recorder.onCapture(result)
        return result
    }
    private fun snapshot(nodes: List<UiNodeDescriptor>, partial: Boolean = false): AccessibilitySnapshot {
        val timestamp = ++wall
        return AccessibilitySnapshot("s${++sequence}", active().sessionId, timestamp, pkg, pkg, "Window",
            SnapshotTrigger.WINDOW_CONTENT_CHANGED, frozen(nodes), frozen(nodes),
            ScreenSignature(pkg, "Window", listOf("$pkg:id/screen$sequence"), listOf("private typed value")),
            SnapshotMetrics(1, nodes.size, nodes.size, nodes.size, 1, true, partial,
                if (partial) listOf(IncompleteReason.NODE_LIMIT) else emptyList(),
                SnapshotTrigger.WINDOW_CONTENT_CHANGED, timestamp, nodes.size, 0, 0, nodes.size, 0))
    }
    private fun event(trigger: SnapshotTrigger = SnapshotTrigger.VIEW_CLICKED, node: UiNodeDescriptor = node(),
                      notification: Long = ++sequence, packageName: String = pkg, sensitive: Boolean = false): RecordingEvent =
        RecordingEvent(active().sessionId, packageName, trigger, ++wall, notification, source(node), sensitive)
    private fun ready(nodes: List<UiNodeDescriptor> = listOf(node()), controller: RecordingSessionController = recorder) {
        sessions.start(pkg, wall)
        assertTrue(controller.start())
        val result = publish(nodes)
        if (controller !== recorder) controller.onCapture(result)
    }
    private fun actions() = recorder.view().trace!!.actions

    @Test fun cannotStartWithoutObservation() {
        assertFalse(recorder.start()); assertEquals(RecordingState.IDLE, recorder.view().state)
        assertEquals(RecordingDiagnostic.NO_OBSERVATION_SESSION, recorder.view().lastDiagnostic)
    }
    @Test fun bindsExactObservationAndWaitsForTarget() {
        sessions.start(pkg, wall); recorder.start()
        assertEquals(active().sessionId, recorder.view().observationSessionId)
        assertEquals(pkg, recorder.view().targetPackage)
        assertEquals(RecordingState.WAITING_FOR_TARGET_SNAPSHOT, recorder.view().state)
        publish(); assertEquals(RecordingState.RECORDING, recorder.view().state)
    }
    @Test fun ownPackageCannotBeTeachingTarget() {
        sessions.start(own, wall); assertFalse(recorder.start())
    }
    @Test fun teachingCanStartWhileEchoFlowIsForeground() {
        sessions.start(pkg, wall)
        sessions.packageMismatch(active(), own, SnapshotTrigger.WINDOW_STATE_CHANGED, wall)
        assertTrue(recorder.start())
        assertEquals(RecordingState.WAITING_FOR_TARGET_SNAPSHOT, recorder.view().state)
        publish(); recorder.onEvent(event()); assertEquals(1, actions().size)
    }
    @Test fun foreignEventsNeverRecord() {
        ready(); recorder.onEvent(event(packageName = "org.foreign.app"))
        assertTrue(actions().isEmpty())
    }
    @Test fun ownControlsAndMismatchNeverRecord() {
        ready(); recorder.onEvent(event(packageName = own))
        val mismatch = sessions.packageMismatch(active(), own, SnapshotTrigger.WINDOW_STATE_CHANGED, ++wall)
        recorder.onCapture(mismatch)
        assertTrue(actions().isEmpty()); assertEquals(RecordingState.WAITING_FOR_TARGET_SNAPSHOT, recorder.view().state)
    }
    @Test fun windowStateIsNotAnAction() {
        ready(); recorder.onEvent(event(SnapshotTrigger.WINDOW_STATE_CHANGED)); assertTrue(actions().isEmpty())
    }
    @Test fun windowContentIsNotAnAction() {
        ready(); recorder.onEvent(event(SnapshotTrigger.WINDOW_CONTENT_CHANGED)); assertTrue(actions().isEmpty())
    }
    @Test fun clickRecordsCanonicalTargetAndBeforeEvidence() {
        ready(); val before = sessions.repository.read().currentSnapshot!!
        recorder.onEvent(event())
        val action = actions().single()
        assertEquals(ActionType.CLICK, action.action)
        assertEquals(before.nodes.single().nodeId, action.target!!.nodeId)
        assertEquals(before.screenSignature.anchorViewIds, action.screenBefore.anchorViewIds)
        assertEquals(before.screenSignature.packageName, action.screenBefore.packageName)
        assertNull(action.screenAfter)
    }
    @Test fun identicalClickNotificationIsSuppressed() {
        ready(); recorder.onEvent(event(notification = 7)); now += 10
        recorder.onEvent(event(notification = 7)); assertEquals(1, actions().size)
        assertEquals(RecordingDiagnostic.DUPLICATE_OMITTED, recorder.view().lastDiagnostic)
    }
    @Test fun genuineRapidClicksWithDifferentTimestampsArePreserved() {
        ready(); recorder.onEvent(event(notification = 7)); now += 10
        recorder.onEvent(event(notification = 8)); assertEquals(2, actions().size)
    }
    @Test fun textBurstIsOneLogicalSetTextAcrossSnapshots() {
        val input = node(editable = true)
        ready(listOf(input))
        repeat(10) {
            recorder.onEvent(event(SnapshotTrigger.VIEW_TEXT_CHANGED, input)); publish(listOf(input.copy(nodeId = "new$it")))
            now += 50
        }
        recorder.stop()
        assertEquals(listOf(ActionType.SET_TEXT), actions().map { it.action })
        assertNotNull(actions().single().screenAfter)
    }
    @Test fun typedValuesNeverAppearInTraceOrDiagnostics() {
        val input = node(editable = true, text = "private typed value")
        ready(listOf(input)); recorder.onEvent(event(SnapshotTrigger.VIEW_TEXT_CHANGED, input)); publish(listOf(input)); recorder.stop()
        val trace = recorder.view().trace!!
        val encoded = EchoFlowJson.format.encodeToString(trace)
        assertFalse(encoded.contains("private typed value"))
        assertEquals("[REDACTED]", trace.actions.single().redactedInput)
        assertNull(trace.actions.single().target!!.text); assertNull(trace.actions.single().target!!.contentDescription)
        assertTrue(trace.actions.single().target!!.siblingTexts.isEmpty())
        assertTrue(trace.actions.single().screenBefore.anchorLabels.isEmpty())
        assertFalse(recorder.view().toString().contains("private typed value"))
    }
    @Test fun passwordInputOmittedEntirely() {
        val input = node(editable = true, password = true, text = "credential")
        ready(listOf(input)); recorder.onEvent(event(SnapshotTrigger.VIEW_TEXT_CHANGED, input)); recorder.stop()
        assertTrue(actions().isEmpty()); assertFalse(recorder.view().toString().contains("credential"))
        assertEquals(RecordingDiagnostic.SENSITIVE_INPUT_OMITTED, recorder.view().lastDiagnostic)
    }
    @Test fun canonicalPasswordClassificationCannotBeBypassedBySourceFlag() {
        val input = node(editable = true).copy(inputType = 0x81)
        ready(listOf(input)); recorder.onEvent(event(SnapshotTrigger.VIEW_TEXT_CHANGED, input))
        assertTrue(actions().isEmpty()); assertEquals(RecordingDiagnostic.SENSITIVE_INPUT_OMITTED, recorder.view().lastDiagnostic)
    }
    @Test fun eventPasswordFlagPreventsInputRecording() {
        val input = node(editable = true)
        ready(listOf(input)); recorder.onEvent(event(SnapshotTrigger.VIEW_TEXT_CHANGED, input, sensitive = true))
        assertTrue(actions().isEmpty())
    }
    @Test fun scrollBurstCoalescesWithoutInventingDirection() {
        ready(); repeat(10) { recorder.onEvent(event(SnapshotTrigger.VIEW_SCROLLED)); now += 30 }
        recorder.stop(); assertEquals(listOf(ActionType.SCROLL_UNKNOWN), actions().map { it.action })
    }
    @Test fun scrollQuietGapAndMaximumBurstPreventIndefiniteMerge() {
        ready(); recorder.onEvent(event(SnapshotTrigger.VIEW_SCROLLED)); now += 400
        recorder.onEvent(event(SnapshotTrigger.VIEW_SCROLLED))
        repeat(11) { now += 100; recorder.onEvent(event(SnapshotTrigger.VIEW_SCROLLED)) }
        recorder.stop(); assertEquals(3, actions().size)
    }
    @Test fun distinctActionsFlushTextAndScrollInOrder() {
        val input = node(editable = true)
        ready(listOf(input))
        recorder.onEvent(event(SnapshotTrigger.VIEW_TEXT_CHANGED, input))
        recorder.onEvent(event(SnapshotTrigger.VIEW_SCROLLED, input))
        recorder.onEvent(event(SnapshotTrigger.VIEW_CLICKED, input))
        recorder.stop()
        assertEquals(listOf(ActionType.SET_TEXT, ActionType.SCROLL_UNKNOWN, ActionType.CLICK), actions().map { it.action })
    }
    @Test fun textTargetChangeSeparatesBursts() {
        val a = node(editable = true); val b = node(id = "n2", resource = "$pkg:id/other", editable = true)
        ready(listOf(a, b))
        recorder.onEvent(event(SnapshotTrigger.VIEW_TEXT_CHANGED, a)); recorder.onEvent(event(SnapshotTrigger.VIEW_TEXT_CHANGED, b))
        recorder.stop(); assertEquals(2, actions().size)
    }
    @Test fun textQuietGapAndMaximumBurstSeparateLogicalEdits() {
        val input = node(editable = true); ready(listOf(input))
        recorder.onEvent(event(SnapshotTrigger.VIEW_TEXT_CHANGED, input)); now += 600
        recorder.onEvent(event(SnapshotTrigger.VIEW_TEXT_CHANGED, input))
        repeat(21) { now += 100; recorder.onEvent(event(SnapshotTrigger.VIEW_TEXT_CHANGED, input)) }
        recorder.stop(); assertEquals(3, actions().size)
    }
    @Test fun missingSourceDoesNotGuessTargetAndFlushesPendingSafely() {
        val input = node(editable = true); ready(listOf(input))
        recorder.onEvent(event(SnapshotTrigger.VIEW_TEXT_CHANGED, input))
        recorder.onEvent(event().copy(source = null)); recorder.stop()
        assertEquals(1, actions().size); assertNull(actions().single().screenAfter)
        assertEquals(RecordingDiagnostic.SOURCE_UNAVAILABLE, recorder.view().lastDiagnostic)
    }
    @Test fun eventFromOldObservationSessionIsIgnored() {
        ready(); val old = event()
        sessions.start(pkg, ++wall); recorder.start(); publish()
        recorder.onEvent(old); assertTrue(actions().isEmpty())
    }
    @Test fun capturePredatingLatestBurstEventCannotFillAfter() {
        val input = node(editable = true); ready(listOf(input))
        recorder.onEvent(event(SnapshotTrigger.VIEW_TEXT_CHANGED, input)); val earlier = publish(listOf(input))
        recorder.onEvent(event(SnapshotTrigger.VIEW_TEXT_CHANGED, input))
        recorder.onCapture(earlier); assertNull(actions().single().screenAfter)
    }
    @Test fun snapshotNewerThanEventCannotBeBeforeEvidence() {
        ready(); val oldEvent = event(); publish()
        recorder.onEvent(oldEvent); assertTrue(actions().isEmpty())
    }
    @Test fun nullRootResultFlushesPendingWithoutReusingLastGoodSnapshot() {
        val input = node(editable = true); ready(listOf(input)); recorder.onEvent(event(SnapshotTrigger.VIEW_TEXT_CHANGED, input))
        val unavailable = CaptureResult(CaptureStatus.ROOT_UNAVAILABLE)
        sessions.publish(active(), unavailable); recorder.onCapture(unavailable)
        recorder.onEvent(event()); assertEquals(1, actions().size)
        assertEquals(RecordingState.WAITING_FOR_TARGET_SNAPSHOT, recorder.view().state)
        assertNull(actions().single().screenAfter)
    }
    @Test fun missingBeforeSnapshotDoesNotFabricateAction() {
        sessions.start(pkg, wall); recorder.start(); recorder.onEvent(event())
        assertTrue(actions().isEmpty()); assertEquals(RecordingState.WAITING_FOR_TARGET_SNAPSHOT, recorder.view().state)
    }
    @Test fun historicalMismatchSnapshotCannotBecomeBefore() {
        ready(); val historical = sessions.repository.read().latestSuccessfulSnapshot
        recorder.onCapture(sessions.packageMismatch(active(), own, SnapshotTrigger.WINDOW_STATE_CHANGED, ++wall))
        recorder.onEvent(event())
        assertSame(historical, sessions.repository.read().latestSuccessfulSnapshot); assertTrue(actions().isEmpty())
    }
    @Test fun partialSnapshotIsNotTrustworthyBefore() {
        ready(); publish(partial = true); recorder.onEvent(event()); assertTrue(actions().isEmpty())
    }
    @Test fun postEventCaptureAssociatesRealStructuralAfter() {
        ready(); recorder.onEvent(event()); val after = publish().snapshot!!
        assertEquals(after.screenSignature.anchorViewIds, actions().single().screenAfter!!.anchorViewIds)
    }
    @Test fun staleSessionCaptureCannotPopulateAfter() {
        ready(); recorder.onEvent(event()); val old = sessions.repository.read().latestResult!!
        sessions.start(pkg, ++wall); recorder.start(); publish(); recorder.onEvent(event())
        recorder.onCapture(old); assertNull(actions().single().screenAfter)
    }
    @Test fun onlyLatestActionGetsCoalescedAfterWhenIntermediateStateMissing() {
        ready(); recorder.onEvent(event()); recorder.onEvent(event()); publish()
        assertNull(actions()[0].screenAfter); assertNotNull(actions()[1].screenAfter)
    }
    @Test fun sensitiveOmittedInteractionCannotFillPriorActionsAfter() {
        ready(); recorder.onEvent(event())
        recorder.onEvent(event(SnapshotTrigger.VIEW_TEXT_CHANGED, sensitive = true)); publish()
        assertEquals(1, actions().size); assertNull(actions().single().screenAfter)
    }
    @Test fun ambiguousTargetProducesDiagnosticNotArbitraryAction() {
        val a = node(); ready(listOf(a, a.copy(nodeId = "n2")))
        recorder.onEvent(event()); assertTrue(actions().isEmpty())
        assertEquals(RecordingDiagnostic.TARGET_AMBIGUOUS, recorder.view().lastDiagnostic)
    }
    @Test fun resolverPrefersExactResourceIdOverBoundsOfAnotherNode() {
        val wanted = node(bounds = NodeBounds(50, 50, 90, 90))
        val decoy = node(id = "n2", resource = "$pkg:id/decoy")
        assertEquals(TargetResolution.Resolved(wanted), RecordingTargetResolver.resolve(source(node()), listOf(decoy, wanted)))
    }
    @Test fun resolverDoesNotFallBackFromMissingResourceToWrongNode() {
        assertEquals(TargetResolution.Unresolved, RecordingTargetResolver.resolve(source(node()), listOf(node(resource = "other"))))
    }
    @Test fun resourceFreeResolverRequiresUniqueClassBoundsAndFlags() {
        val target = node().copy(viewIdResourceName = null)
        assertEquals(TargetResolution.Resolved(target), RecordingTargetResolver.resolve(source(target), listOf(target)))
        assertEquals(TargetResolution.Ambiguous, RecordingTargetResolver.resolve(source(target), listOf(target, target.copy(nodeId = "n2"))))
    }
    @Test fun stoppingFlushesPendingAndPreventsLaterMutation() {
        val input = node(editable = true); ready(listOf(input))
        recorder.onEvent(event(SnapshotTrigger.VIEW_TEXT_CHANGED, input)); recorder.stop()
        val completed = recorder.view().trace!!
        publish(); recorder.onEvent(event())
        assertEquals(completed, recorder.view().trace)
        assertEquals(RecordingState.STOPPED, recorder.view().state); assertNotNull(completed.endedAtEpochMs)
    }
    @Test fun observationStopFinalizesPendingButDoesNotFollowNewSession() {
        val input = node(editable = true); ready(listOf(input)); recorder.onEvent(event(SnapshotTrigger.VIEW_TEXT_CHANGED, input))
        sessions.stop(); assertEquals(RecordingState.STOPPED, recorder.view().state)
        assertEquals(1, actions().size); assertEquals(RecordingDiagnostic.OBSERVATION_CHANGED, recorder.view().lastDiagnostic)
        sessions.start(pkg, ++wall); recorder.onEvent(event()); assertEquals(1, actions().size)
    }
    @Test fun teachingRestartClearsPreviousActionsAndChangesTraceId() {
        ready(); recorder.onEvent(event()); val oldId = recorder.view().trace!!.id
        recorder.start(); assertTrue(actions().isEmpty()); assertNotEquals(oldId, recorder.view().trace!!.id)
    }
    @Test fun maximumActionLimitStopsSafelyIncludingPendingAction() {
        val limited = RecordingSessionController(sessions, own, RecordingLimits(maxActions = 2), { now }, { wall })
        val input = node(editable = true); ready(listOf(input), limited)
        limited.onEvent(event(SnapshotTrigger.VIEW_TEXT_CHANGED, input)); limited.onEvent(event())
        limited.onEvent(event())
        assertEquals(2, limited.view().trace!!.actions.size); assertEquals(RecordingState.STOPPED, limited.view().state)
        assertEquals(RecordingDiagnostic.ACTION_LIMIT_REACHED, limited.view().lastDiagnostic)
    }
    @Test fun returnedCollectionsAreImmutableAndOldViewsStayUnchanged() {
        ready(); recorder.onEvent(event()); val old = recorder.view().trace!!
        assertThrows(UnsupportedOperationException::class.java) { (old.actions as MutableList).clear() }
        assertThrows(UnsupportedOperationException::class.java) { (old.actions.single().target!!.childIndexPath as MutableList).clear() }
        assertThrows(UnsupportedOperationException::class.java) { (old.actions.single().screenBefore.anchorViewIds as MutableList).clear() }
        recorder.onEvent(event()); assertEquals(1, old.actions.size); assertEquals(2, actions().size)
    }
    @Test fun packageTransitionFlushesPendingAndWaitsForFreshTarget() {
        val input = node(editable = true); ready(listOf(input))
        recorder.onEvent(event(SnapshotTrigger.VIEW_TEXT_CHANGED, input))
        recorder.onCapture(sessions.packageMismatch(active(), own, SnapshotTrigger.WINDOW_STATE_CHANGED, ++wall))
        assertEquals(0, recorder.view().pendingActionCount); assertEquals(1, actions().size)
        recorder.onEvent(event()); assertEquals(1, actions().size)
        publish(); recorder.onEvent(event()); assertEquals(2, actions().size)
    }
}
