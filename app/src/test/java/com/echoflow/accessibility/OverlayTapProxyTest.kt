package com.echoflow.accessibility

import com.echoflow.recording.*
import com.echoflow.util.EchoFlowJson
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

internal class ProxyClock : CaptureScheduler {
    data class Task(val at: Long, val action: () -> Unit, var cancelled: Boolean = false)
    var time = 0L
    val tasks = mutableListOf<Task>()
    override fun schedule(delayMs: Long, task: () -> Unit): ScheduledCapture {
        val entry = Task(time + delayMs, task); tasks.add(entry); return ScheduledCapture { entry.cancelled = true }
    }
    fun advance(to: Long) {
        while (true) {
            val next = tasks.filter { !it.cancelled && it.at <= to }.minByOrNull { it.at } ?: break
            tasks.remove(next); time = next.at; next.action()
        }
        time = to
    }
}
internal fun proxyNode(id: String = "target", path: List<Int> = listOf(0), clickable: Boolean = true, editable: Boolean = false) =
    UiNodeDescriptor("node-$id", "org.target", "Widget", id, "PRIVATE_INPUT", "PRIVATE_DESCRIPTION", NodeBounds(0, 0, 100, 100),
        clickable, true, false, editable, false, true, path, siblingTexts = listOf("PRIVATE_SIBLING"))
internal fun proxySnapshot(id: String = "before", session: String = "session", nodes: List<UiNodeDescriptor> = listOf(proxyNode()),
    incomplete: Boolean = false, focus: Map<String, Boolean> = emptyMap(), foreground: String = "org.target") = AccessibilitySnapshot(id, session, 100, "org.target", foreground,
    null, SnapshotTrigger.MANUAL_REQUEST, nodes, nodes, ScreenSignature("org.target", null, listOf("anchor"), listOf("PRIVATE_LABEL")),
    SnapshotMetrics(1, nodes.size, nodes.size, nodes.size, 1, true, incomplete, emptyList(), SnapshotTrigger.MANUAL_REQUEST, 100, 1, 1, 1, 1, 0), focus)

class OverlayTapProxyTest {
    private val clock = ProxyClock()
    private val log = mutableListOf<String>()
    private var active: AccessibilitySessionState.Active? = AccessibilitySessionState.Active("session", "org.target", 0)
    private var context = TargetContext.CURRENT
    private var snapshot: AccessibilitySnapshot? = proxySnapshot()
    private val sessions = AccessibilitySessionController()
    private val recorder = RecordingSessionController(sessions, "org.own")
    private var supported = true
    private var attached = false
    private var safe = true
    private var addFails = false
    private var removeFails = false
    private var prepareFails = false
    private var dispatchFails = false
    private var accepted = true
    private var loseOnRemove = false
    private var synchronousCompletion: Boolean? = null
    private var callback: ((Boolean) -> Unit)? = null
    private lateinit var proxy: OverlayTapProxy
    private val port = object : OverlayProxyPort {
        override fun supported() = supported
        override fun observation() = active
        override fun reserveRecorder() = recorder.reserveDiagnosticProxy()
        override fun releaseRecorder() { log.add("release"); recorder.releaseDiagnosticProxy() }
        override fun evidence(session: AccessibilitySessionState.Active): ProxyTargetEvidence { log.add("snapshot"); return ProxyTargetEvidence(context, snapshot) }
        override fun addOverlay() { log.add("add"); attached = true; if (addFails) error("add") }
        override fun overlayAbsent() = !attached
        override fun removeOverlay(): Boolean {
            log.add("remove")
            // Resolution must already have produced its fixed outcome before removal on a valid tap.
            if (proxy.view().status == ProxyStatus.DISPATCHING) assertTrue(proxy.view().counters.filterKeys {
                it in listOf(ProxyCounter.POINT_UNIQUE, ProxyCounter.POINT_UNRESOLVED, ProxyCounter.POINT_AMBIGUOUS, ProxyCounter.POINT_SENSITIVE_REJECTED)
            }.values.sum() == 1L)
            if (removeFails) return false
            attached = false; if (loseOnRemove) snapshot = null
            return true
        }
        override fun emergencyCleanup() { log.add("emergency"); attached = false }
        override fun safePoint(x: Float, y: Float) = safe
        override fun prepareTap(x: Float, y: Float): ProxyGesture {
            log.add("prepare"); assertFalse(attached)
            if (prepareFails) error("prepare")
            return ProxyGesture { done ->
                log.add("dispatch"); assertFalse(attached); assertNull(rawPending())
                if (dispatchFails) error("dispatch")
                callback = done; synchronousCompletion?.let(done); accepted
            }
        }
        override fun requestCapture(session: AccessibilitySessionState.Active) { log.add("capture") }
    }
    init { proxy = OverlayTapProxy(port, clock, { clock.time }, 8f, {}) }
    private fun rawPending(): Any? = OverlayTapProxy::class.java.getDeclaredField("pending").apply { isAccessible = true }.get(proxy)
    private fun count(key: ProxyCounter) = proxy.view().counters.getValue(key)
    private fun down(pointer: Int = 7) = proxy.touch(ProxyTouch.DOWN, 25.75f, 30.25f, 1_000 + clock.time, pointer, 1)
    private fun up(pointer: Int = 7, settleDispatch: Boolean = true) { clock.advance(clock.time + 60); proxy.touch(ProxyTouch.UP, 25.75f, 30.25f, 1_000 + clock.time, pointer, 1); if (settleDispatch) clock.advance(clock.time + 80) }
    private fun armReady() { proxy.arm(); clock.advance(clock.time + 400) }
    private fun tap() { armReady(); down(); up() }
    private fun noDispatch() { assertFalse(log.contains("dispatch")); assertFalse(attached); assertNull(rawPending()); assertFalse(proxy.view().armed) }

    @Test fun noObservationCannotArm() { active = null; armReady(); assertEquals(ProxyStatus.NO_OBSERVATION, proxy.view().status); noDispatch() }
    @Test fun unsupportedCannotArm() { supported = false; armReady(); assertEquals(ProxyStatus.UNSUPPORTED, proxy.view().status); noDispatch() }
    @Test fun teachingActiveCannotArmOrChangeTrace() {
        sessions.start("org.target"); recorder.start(); val before = recorder.view().trace
        armReady(); assertEquals(ProxyStatus.TEACHING_ACTIVE, proxy.view().status); assertEquals(before, recorder.view().trace); noDispatch()
    }
    @Test fun teachingCannotStartWhileProxyReserved() {
        sessions.start("org.target"); armReady(); assertFalse(recorder.start()); proxy.stop(); assertTrue(recorder.start())
    }
    @Test fun repeatedArmDoesNotDuplicateOverlayOrExtendDeadline() {
        armReady(); clock.advance(20_000); armReady(); clock.advance(30_000)
        assertEquals(1, log.count { it == "add" }); assertEquals(ProxyStatus.TIMEOUT, proxy.view().status); noDispatch()
    }
    @Test fun waitForTargetDoesNotBlockEchoFlowOrSwitchingApps() {
        snapshot = null; armReady(); assertFalse(attached); assertEquals(ProxyStatus.WAITING_FOR_TARGET, proxy.view().status)
        snapshot = proxySnapshot(); proxy.refresh(); assertFalse(attached); clock.advance(clock.time + 400); assertTrue(attached)
    }
    @Test fun waitingForTargetAlsoExpiresAfter30Seconds() {
        snapshot = null; armReady(); clock.advance(30_000); assertFalse(proxy.view().busy); noDispatch()
    }
    @Test fun timeoutRemovesOverlayWithoutActivity() { armReady(); clock.advance(30_000); assertEquals(1L, count(ProxyCounter.TIMEOUT)); noDispatch() }
    @Test fun observationStopRemovesOverlay() { armReady(); active = null; proxy.refresh(); noDispatch() }
    @Test fun observationReplacementRemovesOverlay() { armReady(); active = active!!.copy(sessionId = "new"); proxy.refresh(); noDispatch() }
    @Test fun serviceStopRemovesOverlayAndCancelsTimers() {
        armReady(); down(); proxy.stop(); val view = proxy.view(); clock.advance(40_000); assertEquals(view, proxy.view()); noDispatch()
    }
    @Test fun removalIsIdempotent() { armReady(); proxy.stop(); proxy.stop(); assertEquals(1, log.count { it == "remove" }); noDispatch() }
    @Test fun partialAddFailureRemovesOverlayAndReleasesRecorder() {
        addFails = true; armReady(); assertEquals(1L, count(ProxyCounter.OVERLAY_ADD_FAILED)); assertTrue(log.contains("release")); noDispatch()
    }
    @Test fun downUpDispatchesOneTapAndImmediatelyDisarms() {
        tap(); assertEquals(1, log.count { it == "dispatch" }); assertFalse(proxy.view().armed); assertFalse(attached)
        assertEquals(1L, count(ProxyCounter.GESTURE_DISPATCH_ACCEPTED))
    }
    @Test fun moveBeyondSlopAbortsWithoutGesture() {
        armReady(); down(); proxy.touch(ProxyTouch.MOVE, 70f, 30f, 1_450, 7, 1)
        assertEquals(1L, count(ProxyCounter.MOVEMENT_ABORT)); noDispatch()
    }
    @Test fun upBeyondSlopAbortsWithoutMoveNotification() {
        armReady(); down(); proxy.touch(ProxyTouch.UP, 70f, 30f, 1_450, 7, 1); noDispatch()
    }
    @Test fun smallMovementWithinSlopIsTap() {
        armReady(); down(); proxy.touch(ProxyTouch.MOVE, 27f, 31f, 1_410, 7, 1); up(); assertEquals(1L, count(ProxyCounter.GESTURE_DISPATCH_ATTEMPTED))
    }
    @Test fun longPressAbortsWithoutWaitingForUp() { armReady(); down(); clock.advance(1_101); noDispatch() }
    @Test fun platformEventDurationAlsoRejectsLongPress() {
        armReady(); down(); proxy.touch(ProxyTouch.UP, 25.75f, 30.25f, 2_101, 7, 1); noDispatch()
    }
    @Test fun cancelAborts() { armReady(); down(); proxy.touch(ProxyTouch.CANCEL, 0f, 0f, 1_450, 7, 1); assertEquals(1L, count(ProxyCounter.TOUCH_CANCEL)); noDispatch() }
    @Test fun secondPointerAborts() { armReady(); down(); proxy.touch(ProxyTouch.MULTI, 25f, 30f, 1_450, 8, 2); assertEquals(1L, count(ProxyCounter.MULTITOUCH_ABORT)); noDispatch() }
    @Test fun changedPointerAborts() { armReady(); down(); up(8); noDispatch() }
    @Test fun upWithoutDownAborts() { armReady(); up(); noDispatch() }
    @Test fun repeatedDownAborts() { armReady(); down(); down(); noDispatch() }
    @Test fun reversedEventTimeAborts() { armReady(); down(); proxy.touch(ProxyTouch.UP, 25.75f, 30.25f, 999, 7, 1); noDispatch() }
    @Test fun unsafeSystemEdgeOrImeRegionAborts() { armReady(); safe = false; down(); assertEquals(ProxyStatus.UNSAFE_REGION, proxy.view().status); noDispatch() }
    @Test fun nanPointAborts() { armReady(); proxy.touch(ProxyTouch.DOWN, Float.NaN, 30f, 1_000, 7, 1); noDispatch() }
    @Test fun contextMissingAtDownAborts() { armReady(); snapshot = null; down(); noDispatch() }
    @Test fun partialAtDownCannotUseOldSuccessfulSnapshot() { armReady(); snapshot = proxySnapshot(incomplete = true); down(); noDispatch() }
    @Test fun wrongSessionAtDownAborts() { armReady(); snapshot = proxySnapshot(session = "old"); down(); noDispatch() }
    @Test fun foreignNodeCannotSupplyBeforeEvidence() {
        armReady(); snapshot = proxySnapshot(nodes = listOf(proxyNode().copy(packageName = "foreign"))); down(); noDispatch()
    }
    @Test fun contextLostBeforeUpAborts() { armReady(); down(); snapshot = null; up(); noDispatch() }
    @Test fun contextLostDuringRemovalPreventsDispatch() { loseOnRemove = true; tap(); noDispatch() }
    @Test fun resolverRunsBeforeRemovalAndRemovalPrecedesPreparationAndDispatch() {
        tap(); assertTrue(log.indexOf("remove") < log.indexOf("prepare")); assertTrue(log.indexOf("prepare") < log.indexOf("dispatch"))
        assertEquals(1L, count(ProxyCounter.OVERLAY_REMOVED_BEFORE_DISPATCH)); assertEquals(1L, count(ProxyCounter.POINT_UNIQUE))
    }
    @Test fun failedRemovalPreventsDispatchEvenAfterEmergencyCleanup() {
        removeFails = true; tap(); noDispatch(); assertEquals(ProxyStatus.REMOVE_FAILED, proxy.view().status)
        assertEquals(1L, count(ProxyCounter.CLEANUP_FAILURE)); assertTrue(log.contains("emergency"))
    }
    @Test fun failedRemovalCannotRearmOverUnconfirmedWindow() {
        removeFails = true; tap(); armReady(); assertEquals(1, log.count { it == "add" }); noDispatch()
    }
    @Test fun failedGestureConstructionClearsRawPoint() { prepareFails = true; tap(); noDispatch() }
    @Test fun dispatchExceptionDisarmsAndDoesNotRetry() {
        dispatchFails = true; tap(); assertEquals(1, log.count { it == "dispatch" }); assertNull(rawPending()); assertFalse(attached)
        clock.advance(30_000); assertEquals(1, log.count { it == "dispatch" })
    }
    @Test fun dispatchFalseIsRecordedAndNeverRetried() {
        accepted = false; tap(); callback!!(true); clock.advance(30_000)
        assertEquals(1L, count(ProxyCounter.GESTURE_DISPATCH_REJECTED)); assertEquals(0L, count(ProxyCounter.AFTER_CAPTURE_REQUESTED))
        assertEquals(1, log.count { it == "dispatch" })
    }
    @Test fun cancellationNeverRequestsAfter() {
        tap(); callback!!(false); clock.advance(500); assertEquals(1L, count(ProxyCounter.GESTURE_CANCELLED)); assertFalse(log.contains("capture"))
    }
    @Test fun completedRequestsSettledCaptureOnlyOnce() {
        tap(); assertFalse(log.contains("capture")); callback!!(true); clock.advance(739); assertFalse(log.contains("capture"))
        clock.advance(740); callback!!(true); assertEquals(1, log.count { it == "capture" })
    }
    @Test fun afterNeedsNewCompleteCaptureAfterRequest() {
        tap(); snapshot = proxySnapshot("during-gesture"); callback!!(true); clock.advance(740); proxy.refresh()
        assertNull(proxy.view().afterId)
        snapshot = proxySnapshot("after"); proxy.refresh(); assertEquals("after", proxy.view().afterId)
        assertEquals(1L, count(ProxyCounter.AFTER_CAPTURE_AVAILABLE)); assertFalse(proxy.view().busy)
    }
    @Test fun partialAfterNeverCountsAsSuccessfulEvidence() {
        tap(); callback!!(true); clock.advance(740); snapshot = proxySnapshot("partial", incomplete = true); proxy.refresh()
        assertEquals(0L, count(ProxyCounter.AFTER_CAPTURE_AVAILABLE))
    }
    @Test fun wrongSessionAfterCannotPublish() {
        tap(); callback!!(true); clock.advance(740); snapshot = proxySnapshot("after", session = "old"); proxy.refresh()
        assertEquals(0L, count(ProxyCounter.AFTER_CAPTURE_AVAILABLE)); assertFalse(proxy.view().busy)
    }
    @Test fun completedWithoutFreshAfterTimesOutAndClearsPendingEvidence() {
        tap(); callback!!(true); clock.advance(2_460)
        assertEquals(1L, count(ProxyCounter.GESTURE_COMPLETED)); assertEquals(0L, count(ProxyCounter.AFTER_CAPTURE_AVAILABLE))
        assertFalse(proxy.view().busy); assertNull(proxy.view().candidate); assertNull(rawPending())
    }
    @Test fun deadlineCrossedWithoutTimerExecutionStillAbortsOnTouch() {
        armReady(); clock.time = 30_001; down(); noDispatch(); assertEquals(1L, count(ProxyCounter.TIMEOUT))
    }
    @Test fun missingGestureCallbackTimesOutWithoutRetry() {
        tap(); clock.advance(2_460); assertFalse(proxy.view().busy); assertEquals(1, log.count { it == "dispatch" }); assertNull(rawPending())
    }
    @Test fun doubleUpNeverDispatchesSecondGesture() { tap(); up(); assertEquals(1, log.count { it == "dispatch" }) }
    @Test fun synchronousCompletedCallbackIsHandledAfterAcceptance() {
        synchronousCompletion = true; tap(); clock.advance(740)
        assertEquals(1L, count(ProxyCounter.GESTURE_COMPLETED)); assertEquals(1L, count(ProxyCounter.AFTER_CAPTURE_REQUESTED))
    }
    @Test fun rejectedDispatchCannotAcceptSynchronousCompletion() {
        synchronousCompletion = true; accepted = false; tap(); clock.advance(500)
        assertEquals(0L, count(ProxyCounter.GESTURE_COMPLETED)); assertFalse(log.contains("capture"))
    }
    @Test fun oldCallbackCannotPublishIntoManualRearm() {
        tap(); val old = callback!!; proxy.stop(); armReady(); val before = proxy.view(); old(true)
        assertEquals(before, proxy.view()); assertTrue(proxy.view().armed)
    }
    @Test fun unresolvedAndAmbiguousCanForwardOnePhysicalTap() {
        snapshot = proxySnapshot(nodes = emptyList()); tap(); assertEquals(1L, count(ProxyCounter.POINT_UNRESOLVED)); assertEquals(1, log.count { it == "dispatch" })
        proxy.stop(); snapshot = proxySnapshot(nodes = listOf(proxyNode("a", listOf(0)), proxyNode("b", listOf(1))))
        tap(); assertEquals(1L, count(ProxyCounter.POINT_AMBIGUOUS)); assertEquals(2, log.count { it == "dispatch" })
    }
    @Test fun sensitiveCandidateNeverRetainedButPhysicalTapMayForward() {
        snapshot = proxySnapshot(nodes = listOf(proxyNode().copy(password = true))); tap()
        assertNull(proxy.view().candidate); assertEquals(1L, count(ProxyCounter.POINT_SENSITIVE_REJECTED)); assertEquals(1, log.count { it == "dispatch" })
    }
    @Test fun diagnosticsAndRenderingContainNoRawPointBoundsOrLabels() {
        tap(); val text = proxy.view().toString() + proxy.view().display()
        listOf("25.75", "30.25", "NodeBounds", "PRIVATE_INPUT", "PRIVATE_DESCRIPTION", "PRIVATE_SIBLING", "PRIVATE_LABEL").forEach { assertFalse(text.contains(it)) }
        assertFalse(proxy.view().display().contains("org.target")); assertNull(rawPending())
    }
    @Test fun stoppedTraceAndItsSerializationStayUnchangedDuringForwardedSemanticEvents() {
        val observation = sessions.start("org.target"); recorder.start(); recorder.stop()
        val before = EchoFlowJson.format.encodeToString(recorder.view().trace!!)
        tap()
        for (type in listOf(SnapshotTrigger.VIEW_CLICKED, SnapshotTrigger.VIEW_TEXT_CHANGED, SnapshotTrigger.VIEW_SCROLLED))
            recorder.onEvent(RecordingEvent(observation.sessionId, "org.target", type, 100, 1_000, null))
        callback!!(true); clock.advance(740); snapshot = proxySnapshot("after"); proxy.refresh()
        val after = EchoFlowJson.format.encodeToString(recorder.view().trace!!)
        assertEquals(before, after); assertFalse(after.contains("25.75")); assertFalse(after.contains("30.25"))
    }
    @Test fun coordinatorFieldsDoNotRetainPlatformObjectsOrHistories() {
        assertFalse(OverlayTapProxy::class.java.declaredFields.any { it.type.name.startsWith("android.") || List::class.java.isAssignableFrom(it.type) })
    }
    @Test fun styleIsTransparentAccessibilityOverlayWithoutTextFocusOrResize() {
        assertEquals(android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, ProxyOverlayStyle.type)
        assertTrue(ProxyOverlayStyle.flags and android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0)
        assertEquals(0, ProxyOverlayStyle.flags and android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        assertEquals(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING, ProxyOverlayStyle.softInputMode)
        assertEquals(0, ProxyOverlayStyle.background)
        assertEquals(android.graphics.PixelFormat.TRANSLUCENT, ProxyOverlayStyle.format)
    }
    @Test fun firstCompleteSnapshotStartsStabilityWithoutOverlay() {
        proxy.arm()
        assertEquals(ProxyStatus.WAITING_FOR_TARGET_STABILITY, proxy.view().status)
        assertFalse(attached); assertEquals(1L, count(ProxyCounter.TARGET_STABILITY_STARTED))
        assertEquals(0L, count(ProxyCounter.OVERLAY_INSTALL_COUNT))
    }
    @Test fun stabilityNeedsFull400Milliseconds() {
        proxy.arm(); clock.advance(399); assertFalse(attached)
        clock.advance(400); assertTrue(attached); assertEquals(ProxyStatus.ARMED, proxy.view().status)
        assertEquals(1L, count(ProxyCounter.TARGET_STABILITY_CONFIRMED))
    }
    @Test fun captureNotificationsDoNotRestartStabilityInterval() {
        proxy.arm(); clock.advance(200); proxy.refresh(); clock.advance(400)
        assertTrue(attached); assertEquals(1L, count(ProxyCounter.TARGET_STABILITY_STARTED))
    }
    @Test fun uncertaintyCancelsStabilityAndRecoveryNeedsFreshInterval() {
        proxy.arm(); clock.advance(200); context = TargetContext.UNCERTAIN; proxy.refresh()
        assertEquals(ProxyStatus.WAITING_FOR_TARGET, proxy.view().status); assertFalse(attached)
        assertEquals(1L, count(ProxyCounter.TARGET_STABILITY_CANCELLED))
        clock.advance(300); context = TargetContext.CURRENT; proxy.refresh()
        clock.advance(699); assertFalse(attached); clock.advance(700); assertTrue(attached)
    }
    @Test fun missingSnapshotCancelsStabilityWithoutConfirmedDeparture() {
        proxy.arm(); snapshot = null; proxy.refresh(); clock.advance(400)
        assertEquals(ProxyStatus.WAITING_FOR_TARGET, proxy.view().status)
        assertTrue(proxy.view().busy); assertFalse(attached)
    }
    @Test fun stabilityExpiryRechecksContextEvenWithoutNotification() {
        proxy.arm(); context = TargetContext.UNCERTAIN; clock.advance(400)
        assertEquals(ProxyStatus.WAITING_FOR_TARGET, proxy.view().status); assertFalse(attached)
    }
    @Test fun stabilityExpiryRejectsPartialOrWrongSessionOrForeignSnapshot() {
        for (invalid in listOf(proxySnapshot(incomplete = true), proxySnapshot(session = "old"),
            proxySnapshot(foreground = "foreign"),
            proxySnapshot(nodes = listOf(proxyNode().copy(packageName = "foreign"))))) {
            snapshot = proxySnapshot(); proxy.arm(); snapshot = invalid; clock.advance(clock.time + 400)
            assertFalse(attached); assertEquals(ProxyStatus.WAITING_FOR_TARGET, proxy.view().status)
            proxy.stop()
        }
    }
    @Test fun cancelledStabilityCallbackCannotInstallDuringNewInterval() {
        proxy.arm(); val old = clock.tasks.last().action
        proxy.contextChanged(TargetContext.UNCERTAIN); clock.advance(200); proxy.refresh()
        old(); assertFalse(attached); clock.advance(600); assertTrue(attached)
    }
    @Test fun stabilityWaitCannotExtendAbsoluteLifetime() {
        snapshot = null; proxy.arm(); clock.advance(29_800)
        snapshot = proxySnapshot(); proxy.refresh(); clock.advance(30_000)
        assertEquals(ProxyStatus.TIMEOUT, proxy.view().status); clock.advance(30_200)
        assertEquals(0L, count(ProxyCounter.OVERLAY_INSTALL_COUNT)); noDispatch()
    }
    @Test fun transientBeforeDownRemovesOverlayAndKeepsAttemptReserved() {
        sessions.start("org.target"); armReady(); context = TargetContext.UNCERTAIN; proxy.refresh()
        assertEquals(ProxyStatus.WAITING_FOR_TARGET, proxy.view().status)
        assertTrue(proxy.view().busy); assertFalse(recorder.start()); assertFalse(log.contains("release"))
        assertFalse(attached); assertNull(rawPending()); assertNull(proxy.view().candidate); assertNull(proxy.view().beforeId)
        assertEquals(1L, count(ProxyCounter.OVERLAY_REARM_WAIT))
        assertEquals(1L, count(ProxyCounter.OVERLAY_REMOVED_FOR_TRANSIENT_CONTEXT))
    }
    @Test fun transientNotificationCannotBeHiddenByLaterCurrentProbe() {
        armReady(); proxy.contextChanged(TargetContext.UNCERTAIN)
        assertFalse(attached); assertEquals(ProxyStatus.WAITING_FOR_TARGET, proxy.view().status)
        proxy.refresh(); assertEquals(ProxyStatus.WAITING_FOR_TARGET_STABILITY, proxy.view().status)
        assertFalse(attached); clock.advance(800); assertTrue(attached)
        assertEquals(2L, count(ProxyCounter.OVERLAY_INSTALL_COUNT))
        assertEquals(1L, count(ProxyCounter.OVERLAY_ARM_ATTEMPTS))
    }
    @Test fun transientRecoveryNeverRenewsDeadlineOrReservation() {
        armReady(); clock.advance(29_000); proxy.contextChanged(TargetContext.UNCERTAIN)
        proxy.refresh(); clock.advance(29_400); assertTrue(attached)
        clock.advance(30_000); assertEquals(ProxyStatus.TIMEOUT, proxy.view().status)
        assertEquals(1, log.count { it == "release" }); noDispatch()
    }
    @Test fun fourthInstallTerminatesUnstableWithoutAttachedOverlay() {
        proxy.arm()
        repeat(3) {
            clock.advance(clock.time + 400); assertTrue(attached)
            proxy.contextChanged(TargetContext.UNCERTAIN); assertFalse(attached); proxy.refresh()
        }
        clock.advance(clock.time + 400)
        assertEquals(ProxyStatus.TARGET_UNSTABLE, proxy.view().status)
        assertEquals(3L, count(ProxyCounter.OVERLAY_INSTALL_COUNT))
        assertEquals(1L, count(ProxyCounter.TARGET_UNSTABLE))
        assertEquals(3, log.count { it == "add" }); assertFalse(proxy.view().busy); noDispatch()
    }
    @Test fun confirmedDepartureBeforeDownTerminatesRatherThanRecovering() {
        armReady(); context = TargetContext.DEPARTED; proxy.refresh()
        assertEquals(ProxyStatus.CONTEXT_LOST, proxy.view().status); assertFalse(proxy.view().busy)
        context = TargetContext.CURRENT; proxy.refresh(); clock.advance(1_000)
        assertEquals(1L, count(ProxyCounter.OVERLAY_INSTALL_COUNT)); noDispatch()
    }
    @Test fun confirmedDepartureNotificationIsTerminalEvenIfNextProbeIsCurrent() {
        armReady(); proxy.contextChanged(TargetContext.DEPARTED)
        assertFalse(proxy.view().busy); proxy.refresh(); noDispatch()
    }
    @Test fun confirmedDepartureDuringStabilityCancelsInstallation() {
        proxy.arm(); context = TargetContext.DEPARTED; clock.advance(400)
        assertEquals(ProxyStatus.CONTEXT_LOST, proxy.view().status); assertFalse(proxy.view().busy); noDispatch()
    }
    @Test fun sessionReplacementDuringStabilityCannotInstall() {
        proxy.arm(); active = active!!.copy(sessionId = "replacement"); clock.advance(400)
        assertFalse(proxy.view().busy); noDispatch()
    }
    @Test fun observationStopDuringRecoveryReleasesReservation() {
        armReady(); proxy.contextChanged(TargetContext.UNCERTAIN); active = null; proxy.refresh()
        assertFalse(proxy.view().busy); assertEquals(1, log.count { it == "release" }); noDispatch()
    }
    @Test fun contextLossAfterDownIsTerminalAndRejectsSecondPhysicalAttempt() {
        armReady(); down(); proxy.contextChanged(TargetContext.UNCERTAIN)
        assertEquals(ProxyStatus.CONTEXT_LOST_DURING_TAP, proxy.view().status)
        assertEquals(1L, count(ProxyCounter.CONTEXT_LOST_DURING_TAP)); assertFalse(proxy.view().busy)
        proxy.refresh(); clock.advance(1_000); down(); up()
        assertEquals(1L, count(ProxyCounter.TOUCH_DOWN)); assertEquals(1L, count(ProxyCounter.OVERLAY_INSTALL_COUNT)); noDispatch()
    }
    @Test fun unavailableAtFirstDownCannotTriggerRecovery() {
        armReady(); snapshot = null; down()
        assertEquals(ProxyStatus.CONTEXT_LOST_DURING_TAP, proxy.view().status)
        snapshot = proxySnapshot(); proxy.refresh(); assertFalse(proxy.view().busy); noDispatch()
    }
    @Test fun transientRemovalFailureIsTerminalWithoutReinstallation() {
        armReady(); removeFails = true; proxy.contextChanged(TargetContext.UNCERTAIN)
        assertEquals(ProxyStatus.REMOVE_FAILED, proxy.view().status); assertFalse(proxy.view().busy)
        proxy.refresh(); clock.advance(1_000); assertEquals(1L, count(ProxyCounter.OVERLAY_INSTALL_COUNT)); noDispatch()
    }
    @Test fun publishedWaitingStatesAlwaysFollowConfirmedRemoval() {
        val published = mutableListOf<ProxyStatus>()
        proxy = OverlayTapProxy(port, clock, { clock.time }, 8f, { view ->
            if (view.status in listOf(ProxyStatus.WAITING_FOR_TARGET, ProxyStatus.WAITING_FOR_TARGET_STABILITY)) assertFalse(attached)
            if (view.status == ProxyStatus.ARMED) assertTrue(attached)
            published.add(view.status)
        })
        armReady(); proxy.contextChanged(TargetContext.UNCERTAIN); proxy.refresh(); clock.advance(800)
        assertTrue(published.contains(ProxyStatus.WAITING_FOR_TARGET)); assertTrue(attached)
    }

    @Test fun initialForeignForegroundAllowsSwitchBeforeFirstTargetAcquisition() {
        context = TargetContext.DEPARTED; proxy.arm(); proxy.contextChanged(TargetContext.DEPARTED)
        assertEquals(ProxyStatus.WAITING_FOR_TARGET, proxy.view().status)
        assertTrue(proxy.view().busy); assertFalse(attached)
        clock.advance(1_000); context = TargetContext.CURRENT; proxy.refresh()
        assertEquals(ProxyStatus.WAITING_FOR_TARGET_STABILITY, proxy.view().status)
        clock.advance(1_399); assertFalse(attached); clock.advance(1_400); assertTrue(attached)
    }
    @Test fun initialSwitchWaitStillExpiresAtOriginalDeadline() {
        context = TargetContext.DEPARTED; proxy.arm(); clock.advance(29_800)
        context = TargetContext.CURRENT; proxy.refresh(); clock.advance(30_000)
        assertEquals(ProxyStatus.TIMEOUT, proxy.view().status); noDispatch()
    }
    @Test fun departureAfterFirstValidSnapshotIsTerminalEvenBeforeFirstInstall() {
        proxy.arm(); proxy.contextChanged(TargetContext.DEPARTED); clock.advance(400)
        assertEquals(ProxyStatus.CONTEXT_LOST, proxy.view().status)
        assertEquals(0L, count(ProxyCounter.OVERLAY_INSTALL_COUNT)); noDispatch()
    }
    @Test fun transientRecoveryDoesNotResetTargetAcquisition() {
        armReady(); proxy.contextChanged(TargetContext.UNCERTAIN)
        proxy.contextChanged(TargetContext.DEPARTED)
        assertEquals(ProxyStatus.CONTEXT_LOST, proxy.view().status); assertFalse(proxy.view().busy); noDispatch()
    }

    private fun beginDispatchSettle() { armReady(); down(); up(settleDispatch = false) }
    private fun finishWithAfter(after: AccessibilitySnapshot) {
        callback!!(true); clock.advance(clock.time + 200); snapshot = after; proxy.refresh()
    }
    @Test fun removedOverlayWaits80MillisecondsBeforeExactlyOneDispatch() {
        beginDispatchSettle()
        assertEquals(ProxyStatus.WAITING_FOR_DISPATCH_SETTLE, proxy.view().status)
        assertFalse(attached); assertFalse(log.contains("prepare")); assertFalse(log.contains("dispatch")); assertNotNull(rawPending())
        clock.advance(539); assertFalse(log.contains("dispatch")); assertFalse(attached)
        clock.advance(540); assertEquals(1, log.count { it == "dispatch" }); assertNull(rawPending())
        clock.advance(600); assertEquals(1, log.count { it == "dispatch" })
        assertEquals(1L, count(ProxyCounter.DISPATCH_SETTLE_STARTED)); assertEquals(1L, count(ProxyCounter.DISPATCH_SETTLE_COMPLETED))
    }
    @Test fun configurableSettleDelayStaysWithinSupportedRange() {
        for (delay in listOf(50L, 120L)) {
            proxy = OverlayTapProxy(port, clock, { clock.time }, 8f, {}, dispatchSettleMs = delay)
            beginDispatchSettle(); val start = clock.time; val dispatches = log.count { it == "dispatch" }
            clock.advance(start + delay - 1); assertEquals(dispatches, log.count { it == "dispatch" })
            clock.advance(start + delay); assertEquals(dispatches + 1, log.count { it == "dispatch" }); proxy.stop()
        }
    }
    @Test fun uncertainAtSettleExpiryFailsClosed() {
        beginDispatchSettle(); context = TargetContext.UNCERTAIN; clock.advance(540)
        assertEquals(ProxyStatus.CONTEXT_LOST_BEFORE_DISPATCH, proxy.view().status); noDispatch()
        context = TargetContext.CURRENT; proxy.refresh(); clock.advance(1_000); noDispatch()
    }
    @Test fun departedAtSettleExpiryFailsClosed() {
        beginDispatchSettle(); context = TargetContext.DEPARTED; clock.advance(540)
        assertEquals(ProxyStatus.CONTEXT_LOST_BEFORE_DISPATCH, proxy.view().status); noDispatch()
    }
    @Test fun contextNotificationDuringSettleTerminatesImmediately() {
        beginDispatchSettle(); proxy.contextChanged(TargetContext.UNCERTAIN)
        assertEquals(ProxyStatus.CONTEXT_LOST_BEFORE_DISPATCH, proxy.view().status)
        assertEquals(1L, count(ProxyCounter.CONTEXT_LOST_BEFORE_DISPATCH)); clock.advance(540); noDispatch()
    }
    @Test fun sessionReplacementDuringSettleCannotDispatch() {
        beginDispatchSettle(); active = active!!.copy(sessionId = "replacement"); proxy.refresh(); clock.advance(540)
        assertEquals(ProxyStatus.CONTEXT_LOST_BEFORE_DISPATCH, proxy.view().status); noDispatch()
    }
    @Test fun observationStopDuringSettleCannotDispatch() {
        beginDispatchSettle(); active = null; proxy.stop(ProxyStatus.CONTEXT_LOST); clock.advance(540)
        assertEquals(ProxyStatus.CONTEXT_LOST_BEFORE_DISPATCH, proxy.view().status); noDispatch()
    }
    @Test fun invalidCurrentSnapshotAtExpiryCannotAuthorizeDispatch() {
        for (invalid in listOf(null, proxySnapshot(incomplete = true), proxySnapshot(session = "old"), proxySnapshot(foreground = "foreign"))) {
            snapshot = proxySnapshot(); beginDispatchSettle(); snapshot = invalid; clock.advance(clock.time + 80)
            assertEquals(ProxyStatus.CONTEXT_LOST_BEFORE_DISPATCH, proxy.view().status); noDispatch()
        }
    }
    @Test fun unexpectedOverlayAtSettleExpiryIsRemovedWithoutDispatch() {
        beginDispatchSettle(); attached = true; clock.advance(540)
        assertEquals(ProxyStatus.CONTEXT_LOST_BEFORE_DISPATCH, proxy.view().status); noDispatch()
    }
    @Test fun globalDeadlineDuringSettleWinsAndClearsPoint() {
        armReady(); clock.advance(29_900); down(); up(settleDispatch = false)
        clock.advance(30_000); assertEquals(ProxyStatus.CONTEXT_LOST_BEFORE_DISPATCH, proxy.view().status)
        clock.advance(30_040); noDispatch()
    }
    @Test fun delayedSettleCallbackCannotDispatchPastDeadline() {
        beginDispatchSettle(); val work = clock.tasks.last().action; clock.time = 30_001; work()
        assertEquals(ProxyStatus.CONTEXT_LOST_BEFORE_DISPATCH, proxy.view().status); noDispatch()
    }
    @Test fun stoppedSettleCallbackCannotAffectNewAttempt() {
        beginDispatchSettle(); val work = clock.tasks.last().action; proxy.stop(); proxy.arm()
        val view = proxy.view(); work(); assertEquals(view, proxy.view()); assertFalse(log.contains("dispatch")); assertNull(rawPending())
    }
    @Test fun retainedPointDuringSettleNeverAppearsInDiagnosticDtoOrUi() {
        beginDispatchSettle(); assertNotNull(rawPending())
        val text = proxy.view().toString() + proxy.view().display()
        for (forbidden in listOf("25.75", "30.25", "PRIVATE_INPUT", "NodeBounds")) assertFalse(text.contains(forbidden))
        proxy.stop(); assertNull(rawPending()); clock.advance(540); noDispatch()
    }
    @Test fun completedWithoutObservedChangeIsNotBehavioralSuccess() {
        tap(); finishWithAfter(proxySnapshot("after"))
        assertEquals(1L, count(ProxyCounter.GESTURE_COMPLETED)); assertEquals(1L, count(ProxyCounter.GESTURE_COMPLETED_NO_OBSERVED_CHANGE))
        assertEquals(0L, count(ProxyCounter.GESTURE_COMPLETED_WITH_OBSERVED_CHANGE)); assertFalse(proxy.view().comparison!!.observedEffect)
    }
    @Test fun completedWithTreeChangeCountsObservedEffect() {
        tap(); finishWithAfter(proxySnapshot("after", nodes = listOf(proxyNode("changed"))))
        assertEquals(1L, count(ProxyCounter.GESTURE_COMPLETED_WITH_OBSERVED_CHANGE)); assertTrue(proxy.view().comparison!!.treeChanged)
    }
    @Test fun completedWithNewFocusCountsObservedEffectWithoutTreeChange() {
        tap(); finishWithAfter(proxySnapshot("after", focus = mapOf(proxyNode().nodeId to true)))
        assertEquals(1L, count(ProxyCounter.GESTURE_COMPLETED_WITH_OBSERVED_CHANGE)); assertFalse(proxy.view().comparison!!.treeChanged)
        assertTrue(proxy.view().comparison!!.uniqueFocusedAfter)
    }
    @Test fun unchangedExistingFocusDoesNotCountAsNewEffect() {
        snapshot = proxySnapshot(focus = mapOf(proxyNode().nodeId to true)); tap()
        finishWithAfter(proxySnapshot("after", focus = mapOf(proxyNode().nodeId to true)))
        assertEquals(1L, count(ProxyCounter.GESTURE_COMPLETED_NO_OBSERVED_CHANGE)); assertFalse(proxy.view().comparison!!.uniqueFocusedAfter)
    }
    @Test fun cancelledGestureCannotCountObservedEffect() {
        tap(); callback!!(false); snapshot = proxySnapshot("after", nodes = emptyList()); proxy.refresh()
        assertEquals(0L, count(ProxyCounter.GESTURE_COMPLETED_WITH_OBSERVED_CHANGE))
        assertEquals(0L, count(ProxyCounter.GESTURE_COMPLETED_NO_OBSERVED_CHANGE)); assertFalse(log.contains("capture"))
    }

}
