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
    incomplete: Boolean = false, focus: Map<String, Boolean> = emptyMap()) = AccessibilitySnapshot(id, session, 100, "org.target", "org.target",
    null, SnapshotTrigger.MANUAL_REQUEST, nodes, nodes, ScreenSignature("org.target", null, listOf("anchor"), listOf("PRIVATE_LABEL")),
    SnapshotMetrics(1, nodes.size, nodes.size, nodes.size, 1, true, incomplete, emptyList(), SnapshotTrigger.MANUAL_REQUEST, 100, 1, 1, 1, 1, 0), focus)

class OverlayTapProxyTest {
    private val clock = ProxyClock()
    private val log = mutableListOf<String>()
    private var active: AccessibilitySessionState.Active? = AccessibilitySessionState.Active("session", "org.target", 0)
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
        override fun snapshot(session: AccessibilitySessionState.Active): AccessibilitySnapshot? { log.add("snapshot"); return snapshot }
        override fun addOverlay() { log.add("add"); attached = true; if (addFails) error("add") }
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
    private fun up(pointer: Int = 7) { clock.advance(clock.time + 60); proxy.touch(ProxyTouch.UP, 25.75f, 30.25f, 1_000 + clock.time, pointer, 1) }
    private fun tap() { proxy.arm(); down(); up() }
    private fun noDispatch() { assertFalse(log.contains("dispatch")); assertFalse(attached); assertNull(rawPending()); assertFalse(proxy.view().armed) }

    @Test fun noObservationCannotArm() { active = null; proxy.arm(); assertEquals(ProxyStatus.NO_OBSERVATION, proxy.view().status); noDispatch() }
    @Test fun unsupportedCannotArm() { supported = false; proxy.arm(); assertEquals(ProxyStatus.UNSUPPORTED, proxy.view().status); noDispatch() }
    @Test fun teachingActiveCannotArmOrChangeTrace() {
        sessions.start("org.target"); recorder.start(); val before = recorder.view().trace
        proxy.arm(); assertEquals(ProxyStatus.TEACHING_ACTIVE, proxy.view().status); assertEquals(before, recorder.view().trace); noDispatch()
    }
    @Test fun teachingCannotStartWhileProxyReserved() {
        sessions.start("org.target"); proxy.arm(); assertFalse(recorder.start()); proxy.stop(); assertTrue(recorder.start())
    }
    @Test fun repeatedArmDoesNotDuplicateOverlayOrExtendDeadline() {
        proxy.arm(); clock.advance(20_000); proxy.arm(); clock.advance(30_000)
        assertEquals(1, log.count { it == "add" }); assertEquals(ProxyStatus.TIMEOUT, proxy.view().status); noDispatch()
    }
    @Test fun waitForTargetDoesNotBlockEchoFlowOrSwitchingApps() {
        snapshot = null; proxy.arm(); assertFalse(attached); assertEquals(ProxyStatus.WAITING_FOR_TARGET, proxy.view().status)
        snapshot = proxySnapshot(); proxy.refresh(); assertTrue(attached)
    }
    @Test fun waitingForTargetAlsoExpiresAfter30Seconds() {
        snapshot = null; proxy.arm(); clock.advance(30_000); assertFalse(proxy.view().busy); noDispatch()
    }
    @Test fun timeoutRemovesOverlayWithoutActivity() { proxy.arm(); clock.advance(30_000); assertEquals(1L, count(ProxyCounter.TIMEOUT)); noDispatch() }
    @Test fun observationStopRemovesOverlay() { proxy.arm(); active = null; proxy.refresh(); noDispatch() }
    @Test fun observationReplacementRemovesOverlay() { proxy.arm(); active = active!!.copy(sessionId = "new"); proxy.refresh(); noDispatch() }
    @Test fun serviceStopRemovesOverlayAndCancelsTimers() {
        proxy.arm(); down(); proxy.stop(); val view = proxy.view(); clock.advance(40_000); assertEquals(view, proxy.view()); noDispatch()
    }
    @Test fun removalIsIdempotent() { proxy.arm(); proxy.stop(); proxy.stop(); assertEquals(1, log.count { it == "remove" }); noDispatch() }
    @Test fun partialAddFailureRemovesOverlayAndReleasesRecorder() {
        addFails = true; proxy.arm(); assertEquals(1L, count(ProxyCounter.OVERLAY_ADD_FAILED)); assertTrue(log.contains("release")); noDispatch()
    }
    @Test fun downUpDispatchesOneTapAndImmediatelyDisarms() {
        tap(); assertEquals(1, log.count { it == "dispatch" }); assertFalse(proxy.view().armed); assertFalse(attached)
        assertEquals(1L, count(ProxyCounter.GESTURE_DISPATCH_ACCEPTED))
    }
    @Test fun moveBeyondSlopAbortsWithoutGesture() {
        proxy.arm(); down(); proxy.touch(ProxyTouch.MOVE, 70f, 30f, 1_050, 7, 1)
        assertEquals(1L, count(ProxyCounter.MOVEMENT_ABORT)); noDispatch()
    }
    @Test fun upBeyondSlopAbortsWithoutMoveNotification() {
        proxy.arm(); down(); proxy.touch(ProxyTouch.UP, 70f, 30f, 1_050, 7, 1); noDispatch()
    }
    @Test fun smallMovementWithinSlopIsTap() {
        proxy.arm(); down(); proxy.touch(ProxyTouch.MOVE, 27f, 31f, 1_010, 7, 1); up(); assertEquals(1L, count(ProxyCounter.GESTURE_DISPATCH_ATTEMPTED))
    }
    @Test fun longPressAbortsWithoutWaitingForUp() { proxy.arm(); down(); clock.advance(701); noDispatch() }
    @Test fun platformEventDurationAlsoRejectsLongPress() {
        proxy.arm(); down(); proxy.touch(ProxyTouch.UP, 25.75f, 30.25f, 1_701, 7, 1); noDispatch()
    }
    @Test fun cancelAborts() { proxy.arm(); down(); proxy.touch(ProxyTouch.CANCEL, 0f, 0f, 1_050, 7, 1); assertEquals(1L, count(ProxyCounter.TOUCH_CANCEL)); noDispatch() }
    @Test fun secondPointerAborts() { proxy.arm(); down(); proxy.touch(ProxyTouch.MULTI, 25f, 30f, 1_050, 8, 2); assertEquals(1L, count(ProxyCounter.MULTITOUCH_ABORT)); noDispatch() }
    @Test fun changedPointerAborts() { proxy.arm(); down(); up(8); noDispatch() }
    @Test fun upWithoutDownAborts() { proxy.arm(); up(); noDispatch() }
    @Test fun repeatedDownAborts() { proxy.arm(); down(); down(); noDispatch() }
    @Test fun reversedEventTimeAborts() { proxy.arm(); down(); proxy.touch(ProxyTouch.UP, 25.75f, 30.25f, 999, 7, 1); noDispatch() }
    @Test fun unsafeSystemEdgeOrImeRegionAborts() { proxy.arm(); safe = false; down(); assertEquals(ProxyStatus.UNSAFE_REGION, proxy.view().status); noDispatch() }
    @Test fun nanPointAborts() { proxy.arm(); proxy.touch(ProxyTouch.DOWN, Float.NaN, 30f, 1_000, 7, 1); noDispatch() }
    @Test fun contextMissingAtDownAborts() { proxy.arm(); snapshot = null; down(); noDispatch() }
    @Test fun partialAtDownCannotUseOldSuccessfulSnapshot() { proxy.arm(); snapshot = proxySnapshot(incomplete = true); down(); noDispatch() }
    @Test fun wrongSessionAtDownAborts() { proxy.arm(); snapshot = proxySnapshot(session = "old"); down(); noDispatch() }
    @Test fun foreignNodeCannotSupplyBeforeEvidence() {
        proxy.arm(); snapshot = proxySnapshot(nodes = listOf(proxyNode().copy(packageName = "foreign"))); down(); noDispatch()
    }
    @Test fun contextLostBeforeUpAborts() { proxy.arm(); down(); snapshot = null; up(); noDispatch() }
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
        removeFails = true; tap(); proxy.arm(); assertEquals(1, log.count { it == "add" }); noDispatch()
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
        tap(); assertFalse(log.contains("capture")); callback!!(true); clock.advance(259); assertFalse(log.contains("capture"))
        clock.advance(260); callback!!(true); assertEquals(1, log.count { it == "capture" })
    }
    @Test fun afterNeedsNewCompleteCaptureAfterRequest() {
        tap(); snapshot = proxySnapshot("during-gesture"); callback!!(true); clock.advance(260); proxy.refresh()
        assertNull(proxy.view().afterId)
        snapshot = proxySnapshot("after"); proxy.refresh(); assertEquals("after", proxy.view().afterId)
        assertEquals(1L, count(ProxyCounter.AFTER_CAPTURE_AVAILABLE)); assertFalse(proxy.view().busy)
    }
    @Test fun partialAfterNeverCountsAsSuccessfulEvidence() {
        tap(); callback!!(true); clock.advance(260); snapshot = proxySnapshot("partial", incomplete = true); proxy.refresh()
        assertEquals(0L, count(ProxyCounter.AFTER_CAPTURE_AVAILABLE))
    }
    @Test fun wrongSessionAfterCannotPublish() {
        tap(); callback!!(true); clock.advance(260); snapshot = proxySnapshot("after", session = "old"); proxy.refresh()
        assertEquals(0L, count(ProxyCounter.AFTER_CAPTURE_AVAILABLE)); assertFalse(proxy.view().busy)
    }
    @Test fun completedWithoutFreshAfterTimesOutAndClearsPendingEvidence() {
        tap(); callback!!(true); clock.advance(2_060)
        assertEquals(1L, count(ProxyCounter.GESTURE_COMPLETED)); assertEquals(0L, count(ProxyCounter.AFTER_CAPTURE_AVAILABLE))
        assertFalse(proxy.view().busy); assertNull(proxy.view().candidate); assertNull(rawPending())
    }
    @Test fun deadlineCrossedWithoutTimerExecutionStillAbortsOnTouch() {
        proxy.arm(); clock.time = 30_001; down(); noDispatch(); assertEquals(1L, count(ProxyCounter.TIMEOUT))
    }
    @Test fun missingGestureCallbackTimesOutWithoutRetry() {
        tap(); clock.advance(2_060); assertFalse(proxy.view().busy); assertEquals(1, log.count { it == "dispatch" }); assertNull(rawPending())
    }
    @Test fun doubleUpNeverDispatchesSecondGesture() { tap(); up(); assertEquals(1, log.count { it == "dispatch" }) }
    @Test fun synchronousCompletedCallbackIsHandledAfterAcceptance() {
        synchronousCompletion = true; tap(); clock.advance(260)
        assertEquals(1L, count(ProxyCounter.GESTURE_COMPLETED)); assertEquals(1L, count(ProxyCounter.AFTER_CAPTURE_REQUESTED))
    }
    @Test fun rejectedDispatchCannotAcceptSynchronousCompletion() {
        synchronousCompletion = true; accepted = false; tap(); clock.advance(500)
        assertEquals(0L, count(ProxyCounter.GESTURE_COMPLETED)); assertFalse(log.contains("capture"))
    }
    @Test fun oldCallbackCannotPublishIntoManualRearm() {
        tap(); val old = callback!!; proxy.stop(); proxy.arm(); val before = proxy.view(); old(true)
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
        callback!!(true); clock.advance(260); snapshot = proxySnapshot("after"); proxy.refresh()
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
}
