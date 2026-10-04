package com.echoflow.v2

import com.echoflow.v2.agent.*
import com.echoflow.v2.execution.*
import com.echoflow.v2.model.*
import com.echoflow.v2.planner.*
import org.junit.Assert.*
import org.junit.Test

class V2AgentControllerTest {
    private class Fake : V2AgentPort {
        var current: AgentScreen? = AgentScreen(42, 2, "org.example.target", 7)
        var postSafety = AgentWindowSafety(true, true)
        var connected = true; var conflicting = false; var safe = true; var time = 0L
        var plans = 0; var executions = 0; var captures = 0; var cancels = 0
        var planned: ((ScreenPlannerResult) -> Unit)? = null
        var executed: ((ClickReport) -> Unit)? = null
        var perceived: ((AgentPerception) -> Unit)? = null
        var phase: ((Boolean) -> Unit)? = null
        var timer: (() -> Unit)? = null
        val requests = mutableListOf<PlannerScreenRequest>()
        val states = mutableListOf<AgentState>()
        val controller = V2AgentController(this) { states += it.state }
        override fun screen() = current
        override fun available() = connected
        override fun conflict() = conflicting
        override fun targetSafe() = safe
        override fun postActionSafety() = postSafety
        override fun now() = time
        override fun plan(goal: String, callback: (ScreenPlannerResult) -> Unit) {
            plans++; planned = callback
            val s = current!!
            requests += PlannerScreenRequest.create(goal, PlannerProjectionResult.Ready(PlannerUiView(s.runId, s.generation,
                listOf(PlannerUiGroup(1, listOf(PlannerUiElement(12, "Ordinary control"))))), 0))!!
        }
        override fun execute(result: ScreenPlannerResult, callback: (ClickReport) -> Unit) { executions++; executed = callback }
        override fun perceive(target: String, phase: (Boolean) -> Unit, callback: (AgentPerception) -> Unit) {
            captures++; this.phase = phase; perceived = callback
        }
        override fun timeout(ms: Long, callback: () -> Unit): () -> Unit {
            timer = callback; return { if (timer === callback) timer = null }
        }
        override fun cancelWork() { cancels++ }
        fun start() = controller.start("Ordinary goal")
        fun answer(proposal: PlannerProposal = PlannerProposal.Click(12)) = planned!!(ScreenPlannerResult(
            PlannerResult.Validated(proposal), requests.last()))
        fun gesture(outcome: ClickGesture = ClickGesture.COMPLETED, failure: ClickFailure? = null) {
            val r = requests.last(); executed!!(ClickReport(failure, outcome, 12, r.runId, r.generation))
        }
        fun fresh(run: Long = current!!.runId + 1) {
            phase!!(true); current = current!!.copy(runId = run)
            perceived!!(AgentPerception(current))
        }
    }
    @Test fun protectedPrivacyStopTerminatesAndIgnoresLatePlannerAnswer() {
        val f = Fake(); assertTrue(f.start())
        f.controller.privacyStop(PerceptionFailure.PROTECTED_APP)
        f.answer()
        assertEquals(AgentState.FAILED, f.controller.status.state)
        assertEquals(AgentReason.PROTECTED_APP, f.controller.status.reason)
        assertEquals(0, f.executions); assertEquals(0, f.captures); assertEquals(1, f.cancels)
    }
    @Test fun sensitivePrivacyStopTerminatesWithoutNewLoopOrRetry() {
        val f = Fake(); assertTrue(f.start()); f.controller.privacyStop(PerceptionFailure.SENSITIVE_STATE)
        assertEquals(AgentReason.SENSITIVE_STATE, f.controller.status.reason)
        assertEquals(1, f.plans); assertEquals(0, f.executions); assertEquals(0, f.captures)
    }
    @Test fun clickFreshPerceptionDone() {
        val f = Fake(); assertTrue(f.start()); f.answer(); f.gesture()
        assertEquals(1, f.plans); assertEquals(1, f.captures); assertEquals(AgentState.WAITING_FOR_STABILITY, f.controller.status.state)
        f.fresh(); assertEquals(2, f.plans); f.answer(PlannerProposal.Done)
        assertEquals(AgentState.COMPLETED, f.controller.status.state); assertEquals(1, f.executions); assertEquals(1, f.captures)
        assertTrue(f.controller.records().isEmpty())
    }
    @Test fun twoClicksEachUseFreshRunThenDone() {
        val f = Fake(); f.start()
        repeat(2) { f.answer(); f.gesture(); f.fresh() }
        f.answer(PlannerProposal.Done)
        assertEquals(2, f.executions); assertEquals(2, f.captures); assertEquals(3, f.plans)
        assertEquals(listOf(42L, 43L, 44L), f.requests.map { it.runId }); assertEquals(AgentReason.DONE, f.controller.status.reason)
    }
    @Test fun threeClicksStopWithoutFourthRequestOrGesture() {
        val f = Fake(); f.start()
        repeat(3) { f.answer(); f.gesture(); if (it < 2) f.fresh() }
        assertEquals(3, f.executions); assertEquals(3, f.plans); assertEquals(2, f.captures)
        assertEquals(AgentReason.STEP_LIMIT_REACHED, f.controller.status.reason)
    }
    @Test fun dispatchedIsNotCompletionAndCannotTriggerPerceptionOrPlanning() {
        val f = Fake(); f.start(); f.answer(); f.gesture(ClickGesture.ARMED); f.gesture(ClickGesture.DISPATCHED)
        assertEquals(AgentState.EXECUTING, f.controller.status.state); assertEquals(0, f.captures); assertEquals(1, f.plans)
        f.gesture(); assertEquals(1, f.captures); assertEquals(1, f.plans)
    }
    @Test fun doneMakesNoGestureOrCaptureAndIgnoresDuplicateResponse() {
        val f = Fake(); f.start(); val late = f.planned!!; val request = f.requests.last()
        f.answer(PlannerProposal.Done); late(ScreenPlannerResult(PlannerResult.Validated(PlannerProposal.Click(12)), request))
        assertEquals(0, f.executions); assertEquals(0, f.captures); assertEquals(1, f.plans)
    }
    @Test fun askUserAndScrollStopWithoutExecution() {
        for ((action, reason) in listOf(PlannerProposal.AskUser("Which control?") to AgentReason.ASK_USER,
            PlannerProposal.Scroll(ScrollDirection.DOWN) to AgentReason.NEEDS_SCROLL)) {
            val f = Fake(); f.start(); f.answer(action)
            assertEquals(reason, f.controller.status.reason); assertEquals(0, f.executions); assertEquals(0, f.captures)
        }
    }
    @Test fun backendQuotaAndMalformedFailuresNeverRetry() {
        for (reason in listOf(PlannerFailure.BACKEND_UNAVAILABLE, PlannerFailure.QUOTA_EXCEEDED, PlannerFailure.MALFORMED_RESPONSE)) {
            val f = Fake(); f.start(); f.planned!!(ScreenPlannerResult(PlannerResult.Failed(reason), f.requests.last()))
            assertEquals(reason, f.controller.status.plannerFailure); assertEquals(1, f.plans); assertEquals(0, f.executions)
        }
    }
    @Test fun malformedSecondPlannerResponseStopsAfterOneGesture() {
        val f = Fake(); f.start(); f.answer(); f.gesture(); f.fresh()
        f.planned!!(ScreenPlannerResult(PlannerResult.Failed(PlannerFailure.MALFORMED_RESPONSE), f.requests.last()))
        assertEquals(2, f.plans); assertEquals(1, f.executions); assertEquals(AgentState.FAILED, f.controller.status.state)
    }
    @Test fun gestureFailuresAndRefusalsStopWithoutRecapture() {
        for (failure in listOf(ClickFailure.SAFETY_BLOCKED, ClickFailure.STALE_RUN_ID, ClickFailure.DISPATCH_FAILED, ClickFailure.DEADLINE_EXPIRED)) {
            val f = Fake(); f.start(); f.answer(); f.gesture(ClickGesture.FAILED, failure)
            assertEquals(failure, f.controller.status.executionFailure); assertEquals(0, f.captures); assertFalse(f.controller.active)
        }
        val f = Fake(); f.start(); f.answer(); f.gesture(ClickGesture.CANCELLED); assertEquals(0, f.captures)
    }
    @Test fun stabilityAndPerceptionTimeoutsStop() {
        for (ocr in listOf(false, true)) {
            val f = Fake(); f.start(); f.answer(); f.gesture(); if (ocr) f.phase!!(true)
            f.timer!!(); assertEquals(if (ocr) AgentReason.PERCEPTION_TIMEOUT else AgentReason.STABILITY_TIMEOUT, f.controller.status.reason)
            assertEquals(1, f.plans)
        }
    }
    @Test fun failedLaterPerceptionAndPrivacyBlockStopWithoutAnotherPlan() {
        for (failure in listOf(PerceptionFailure.OCR_FAILED, PerceptionFailure.SAFETY_REJECTED, PerceptionFailure.TIMEOUT)) {
            val f = Fake(); f.start(); f.answer(); f.gesture(); f.perceived!!(AgentPerception(failure = failure))
            assertEquals(failure, f.controller.status.perceptionFailure); assertEquals(1, f.plans); assertEquals(1, f.executions)
        }
    }
    @Test fun latestOnStabilityTimeoutIsRejectedEvenWithAScreen() {
        val f = Fake(); f.start(); f.answer(); f.gesture()
        f.perceived!!(AgentPerception(f.current!!.copy(runId = 43), stabilityTimeout = true))
        assertEquals(AgentReason.STABILITY_TIMEOUT, f.controller.status.reason); assertEquals(1, f.plans)
    }
    @Test fun sameOrOlderRunAfterClickCannotBeReplanned() {
        for (run in listOf(41L, 42L)) {
            val f = Fake(); f.start(); f.answer(); f.gesture(); f.fresh(run)
            assertEquals(AgentReason.STALE_RUN, f.controller.status.reason); assertEquals(1, f.plans)
        }
    }
    @Test fun oldPlannerRunAndChangedGenerationCannotExecute() {
        val f = Fake(); f.start(); f.current = f.current!!.copy(runId = 43); f.answer()
        assertEquals(AgentReason.STALE_RUN, f.controller.status.reason); assertEquals(0, f.executions)
        val g = Fake(); g.start()
        val request = PlannerScreenRequest.create("Ordinary goal", PlannerProjectionResult.Ready(PlannerUiView(42, 3,
            listOf(PlannerUiGroup(1, listOf(PlannerUiElement(12, "Ordinary control"))))), 0))!!
        g.planned!!(ScreenPlannerResult(PlannerResult.Validated(PlannerProposal.Click(12)), request))
        assertEquals(AgentReason.STALE_GENERATION, g.controller.status.reason); assertEquals(0, g.executions)
    }
    @Test fun staleSessionAndStaleOperationCallbacksAreIgnored() {
        val f = Fake(); f.start(); val stale = f.planned!!; val old = f.requests.last()
        f.controller.stop(); f.start(); stale(ScreenPlannerResult(PlannerResult.Validated(PlannerProposal.Click(12)), old))
        assertEquals(0, f.executions); f.answer(); val duplicate = f.executed!!; f.gesture(); f.fresh()
        duplicate(ClickReport(gesture = ClickGesture.COMPLETED, elementId = 12, runId = 42, generation = 2))
        assertEquals(1, f.executions); assertEquals(1, f.captures)
    }
    @Test fun stopPreventsLatePlanGestureAndPerceptionWork() {
        val f = Fake(); f.start(); f.answer(); val late = f.executed!!; f.controller.stop()
        late(ClickReport(gesture = ClickGesture.COMPLETED, elementId = 12, runId = 42, generation = 2))
        assertEquals(0, f.captures); assertEquals(AgentState.CANCELLED, f.controller.status.state)
    }
    @Test fun oneSessionOnlyAndConflictsBlock() {
        val f = Fake(); assertTrue(f.start()); assertFalse(f.start()); assertEquals(1, f.plans)
        f.conflicting = true; f.controller.checkEnvironment(); assertEquals(AgentReason.SESSION_CONFLICT, f.controller.status.reason)
        val g = Fake(); g.conflicting = true; assertFalse(g.start()); assertEquals(0, g.plans)
    }
    @Test fun unsafeForeignWindowAfterDispatchStops() {
        val f = Fake(); f.start(); f.answer(); f.gesture(); f.postSafety = AgentWindowSafety(false, false)
        f.controller.checkEnvironment(); assertEquals(AgentReason.POST_ACTION_FOREIGN_WINDOW, f.controller.status.reason); assertEquals(1, f.captures)
    }
    @Test fun inventedIdNeverReachesExecutor() {
        val f = Fake(); f.start(); f.answer(PlannerProposal.Click(99))
        assertEquals(PlannerFailure.INVALID_ELEMENT_ID, f.controller.status.plannerFailure); assertEquals(0, f.executions)
    }
    @Test fun recordsAreBoundedMetadataAndClearedOnStop() {
        val f = Fake(); f.start(); f.answer(); f.gesture()
        assertEquals(1, f.controller.records().size)
        val text = f.controller.records().toString()
        for (privateValue in listOf("Ordinary goal", "Ordinary control", "bbox", "projection", "payload")) assertFalse(text.contains(privateValue))
        f.controller.stop(); assertTrue(f.controller.records().isEmpty())
    }
    @Test fun agentLogExcludesGoalQuestionAndUiContent() {
        val s = AgentStatus(sessionId = 1, state = AgentState.STOPPED, lastAction = "ASK_USER", question = "Private question")
        val log = V2AgentDiagnostics.text(s)
        assertFalse(log.contains("Private question")); assertTrue(log.contains("action=ASK_USER"))
    }
    @Test fun doneProtocolAcceptsOnlyActionAndRejectsCoordinatesAndExtras() {
        assertEquals(PlannerResult.Validated(PlannerProposal.Done), PlannerParser.parse("""{"action":"DONE"}""", setOf(12)))
        for (extra in listOf("\"x\":1", "\"elementId\":12", "\"reason\":\"Finished\""))
            assertEquals(PlannerResult.Failed(PlannerFailure.INVALID_FIELDS), PlannerParser.parse("""{"action":"DONE",$extra}""", setOf(12)))
        assertEquals(PlannerResult.Failed(PlannerFailure.MALFORMED_RESPONSE), PlannerParser.parse("""{"action":"DONE","action":"CLICK"}""", setOf(12)))
    }
    @Test fun incompatibleFreshWindowAndGenerationStopBeforePlanning() {
        for (next in listOf(AgentScreen(43, 0, "org.example.target", 7),
            AgentScreen(43, 2, "org.example.foreign", 7))) {
            val f = Fake(); f.start(); f.answer(); f.gesture(); f.current = next; f.perceived!!(AgentPerception(next))
            assertFalse(f.controller.active); assertEquals(1, f.plans); assertEquals(1, f.executions)
        }
    }
    @Test fun samePackageDialogAndBottomSheetAdoptFreshWindowGeneration() {
        for (window in listOf(7, 8, 9)) {
            val f = Fake(); f.start(); f.answer(); f.gesture(); f.safe = false
            f.controller.checkEnvironment(); assertTrue(f.controller.active); assertEquals(1, f.plans)
            f.current = AgentScreen(43, 4, "org.example.target", window); f.safe = true
            f.perceived!!(AgentPerception(f.current)); assertEquals(2, f.plans)
            assertTrue(f.controller.status.transition!!.transitionAccepted)
            assertEquals(window == 7, f.controller.status.transition!!.windowIdentityMatch)
            f.answer(PlannerProposal.Done); assertEquals(AgentReason.DONE, f.controller.status.reason)
        }
    }
    @Test fun coveringNotificationAndPrivacySensitiveTransitionCannotBePlanned() {
        for (safety in listOf(AgentWindowSafety(true, false), AgentWindowSafety(true, true, false))) {
            val f = Fake(); f.start(); f.answer(); f.gesture(); f.postSafety = safety; f.controller.checkEnvironment()
            assertEquals(AgentReason.POST_ACTION_UNSAFE_WINDOW, f.controller.status.reason)
            assertEquals(1, f.plans); assertFalse(f.controller.status.transition!!.transitionAccepted)
        }
    }
    @Test fun freshPreActionWindowMustStillMatchBeforeSecondClick() {
        val f = Fake(); f.start(); f.answer(); f.gesture(); f.fresh(); f.safe = false; f.answer()
        assertEquals(AgentReason.STALE_WINDOW, f.controller.status.reason); assertEquals(1, f.executions)
    }
    @Test fun dispatchedWindowEventWaitsForCompletionWithoutCapturingOldRun() {
        val f = Fake(); f.start(); f.answer(); f.gesture(ClickGesture.DISPATCHED); f.safe = false
        f.controller.checkEnvironment(); assertTrue(f.controller.active); assertEquals(0, f.captures)
        f.gesture(); assertEquals(1, f.captures); assertEquals(1, f.plans)
    }
    @Test fun sameTargetModalNeverBypassesSecureOrCredentialPrivacyGate() {
        for (rejection in listOf(CaptureRejection.SECURE_WINDOW, CaptureRejection.PASSWORD_FIELD_PRESENT,
            CaptureRejection.OTP_FIELD_PRESENT, CaptureRejection.AUTHENTICATION_BOUNDARY, CaptureRejection.PAYMENT_BOUNDARY,
            CaptureRejection.PRIVACY_STATE_UNAVAILABLE)) {
            val f = Fake(); f.start(); f.answer(); f.gesture()
            val d = CaptureDiagnostics("org.example.target", 36, chosenWindowId = 9,
                foregroundOwnership = ForegroundOwnership.TARGET, rejectionReason = rejection,
                captureSafety = CaptureSafetyDiagnostics(decision = CaptureSafetyDecision.BLOCK, reason = rejection,
                    secureWindowDetected = rejection == CaptureRejection.SECURE_WINDOW))
            val safety = AgentWindowSafety.fromCapture(d, 7, false)
            f.perceived!!(AgentPerception(f.current!!.copy(runId = 43, windowId = 9), safety = safety))
            assertEquals(AgentReason.POST_ACTION_UNSAFE_WINDOW, f.controller.status.reason)
            assertEquals(1, f.plans); assertFalse(safety.newWindowSafetyPassed)
        }
    }
    @Test fun sanitizedModalDiagnosticDistinguishesWindowSelectionFromPrivacy() {
        val stack = WindowStackDiagnostics(true, 1, 1, 0, 0)
        val d = CaptureDiagnostics("org.example.target", 36, chosenWindowId = 9, foregroundOwnership = ForegroundOwnership.TARGET,
            windowStack = stack, captureSafety = CaptureSafetyDiagnostics(decision = CaptureSafetyDecision.ALLOW_LOCAL_PERCEPTION))
        val safety = AgentWindowSafety.fromCapture(d, 7, true)
        assertTrue(safety.accepted); assertTrue(safety.newWindowSafetyPassed); assertTrue(safety.canonicalWindowRebound)
        assertEquals(WindowTransitionReason.SAME_TARGET_MODAL_ACCEPTED, safety.windowReason)
        val log = V2AgentDiagnostics.text(AgentStatus(transition = AgentTransition(42, 43, windowSafety = safety)))
        assertTrue(log.contains("sameTargetCoveringCount=1")); assertTrue(log.contains("captureRejection=NONE"))
        assertFalse(log.contains("org.example.target")); assertFalse(log.contains("chosenWindowId"))
        val unknown = AgentWindowSafety.fromCapture(d.copy(windowStack = WindowStackDiagnostics(true, 1, 0, 0, 1),
            rejectionReason = CaptureRejection.DISPLAY_OCCLUSION_CHANGED), 7, false)
        assertFalse(unknown.accepted); assertEquals(WindowTransitionReason.UNKNOWN_COVERING_WINDOW, unknown.windowReason)
    }
    @Test fun plannerAndExecutionDeadlinesStopWithoutRetry() {
        val planning = Fake(); planning.start(); planning.timer!!()
        assertEquals(AgentReason.PLANNER_TIMEOUT, planning.controller.status.reason); assertEquals(1, planning.plans)
        val executing = Fake(); executing.start(); executing.answer(); executing.timer!!()
        assertEquals(AgentReason.EXECUTION_TIMEOUT, executing.controller.status.reason); assertEquals(1, executing.executions)
    }
    @Test fun serviceLossAndCancellationDuringPerceptionBlockLateWork() {
        for (lost in listOf(false, true)) {
            val f = Fake(); f.start(); f.answer(); f.gesture(); val late = f.perceived!!
            if (lost) f.controller.serviceLost() else f.controller.stop()
            f.current = f.current!!.copy(runId = 43); late(AgentPerception(f.current))
            assertEquals(1, f.plans); assertEquals(1, f.executions); assertTrue(f.controller.records().isEmpty())
        }
    }
    @Test fun unsafeQuestionCannotEnterLocalSessionStatus() {
        val f = Fake(); f.start(); f.answer(PlannerProposal.AskUser("My password is private"))
        assertNull(f.controller.status.question); assertEquals(PlannerFailure.INVALID_FIELDS, f.controller.status.plannerFailure)
    }
}
