package com.echoflow

import com.echoflow.accessibility.*
import com.echoflow.ai.*
import com.echoflow.flow.*
import com.echoflow.intent.*
import com.echoflow.recording.*
import com.echoflow.replay.*
import com.echoflow.reporting.*
import com.echoflow.util.EchoFlowJson
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

/** Fixture package names are test data only; production code has no app-specific mapping. */
class CrossAppTransferTest {
    private var time = 10_000L
    private val yt = "com.google.android.youtube"
    private val ig = "com.instagram.android"
    private val igSession = AccessibilitySessionState.Active("ig-session", ig, 1)
    private val ytSession = AccessibilitySessionState.Active("yt-session", yt, 1)

    private fun node(pkg: String, id: String, desc: String?, path: List<Int>, selected: Boolean? = false, text: String? = null,
        clickable: Boolean = true, parent: String? = "bar") = UiNodeDescriptor(id, pkg, "android.widget.FrameLayout",
        "$pkg:id/$id", text, desc, NodeBounds(10 + path.last() * 100, 1800, 100 + path.last() * 100, 1900), clickable, true, false,
        false, false, true, path, parentNodeId = parent, selected = selected, supportedActions = if (clickable) listOf(16) else emptyList())
    private fun snapshot(pkg: String, sid: String, id: String, nodes: List<UiNodeDescriptor>, at: Long = time): AccessibilitySnapshot {
        val m = SnapshotMetrics(1, nodes.size, nodes.size, nodes.size, 2, true, false, emptyList(), SnapshotTrigger.MANUAL_REQUEST, at, 0, 0, 0, 0, 0)
        return AccessibilitySnapshot(id, sid, at, pkg, pkg, "Window", SnapshotTrigger.MANUAL_REQUEST, nodes, nodes,
            ScreenSignature(pkg, "Window", nodes.mapNotNull { it.viewIdResourceName }, emptyList()), m)
    }
    private fun igNodes(reels: Boolean = false, extra: List<UiNodeDescriptor> = emptyList(), withReels: Boolean = true) = listOfNotNull(
        node(ig, "bar", null, listOf(0), selected = null, clickable = false, parent = null),
        node(ig, "feed_tab", "Home", listOf(0, 0), selected = !reels),
        node(ig, "search_tab", "Search and explore", listOf(0, 1)),
        node(ig, "creation_tab", "Create", listOf(0, 2)),
        if (withReels) node(ig, "clips_tab", "Reels", listOf(0, 3), selected = reels) else null,
        node(ig, "profile_tab", "Profile", listOf(0, 4))) + extra
    private fun ig(id: String, reels: Boolean = false, extra: List<UiNodeDescriptor> = emptyList(), withReels: Boolean = true) =
        snapshot(ig, igSession.sessionId, id, igNodes(reels, extra, withReels))

    private val shorts get() = node(yt, "pivot_shorts", "Shorts", listOf(0, 1))
    private fun youtubeFlow(): Flow = TeachingCompiler.compile("Open Shorts on YouTube", yt,
        listOf(DemonstratedAction(ActionType.CLICK, listOf(shorts), shorts, ScreenSignature(yt, "Window", listOf("$yt:id/pivot_bar"), emptyList()),
            ScreenSignature(yt, "Window", listOf("$yt:id/reel_player"), emptyList()), verified = true)),
        ScreenSignature(yt, "Window", listOf("$yt:id/reel_player"), emptyList()), TerminalKind.COMPLETION)

    private class Port : PlatformActionPort {
        val requests = mutableListOf<ActionRequest>()
        override fun dispatch(request: ActionRequest, complete: (Boolean) -> Unit) { requests.add(request); complete(true) }
    }
    private class CountingAi : AiProvider {
        var calls = 0
        override suspend fun synthesizeFlow(request: SynthesizeFlowRequest): FlowSynthesisResult { calls++; return FlowSynthesisResult.Unavailable("x") }
        override suspend fun matchIntent(request: MatchIntentRequest): com.echoflow.intent.IntentDecision { calls++; return IntentDecision.Unknown("x") }
        override suspend fun resolveUiFallback(request: ResolveUiFallbackRequest): UiResolution { calls++; return UiResolution.Unresolved("x") }
        override suspend fun resolveSemanticGoal(request: ResolveSemanticGoalRequest): SemanticGoalResolution { calls++; return SemanticGoalResolution.Unavailable("x") }
    }
    private inner class Harness(grounded: Boolean = true, val respond: (ResolveSemanticGoalRequest) -> SemanticGoalResolution = { r ->
        SemanticGoalResolution.Match(r.candidates.single { it.label == "Reels" }.id, "SHORT_FORM_VIDEO_FEED") }) {
        val port = Port(); val logs = mutableListOf<RunLog>(); val requests = mutableListOf<ResolveSemanticGoalRequest>()
        val c = if (grounded) SemanticCoordinator(port, { time }, { time }, SemanticGoalGrounder { request, result ->
            requests.add(request); result(respond(request)) }, logs::add) else SemanticCoordinator(port, { time }, { time }, logs::add)
        fun start(flow: Flow = youtubeFlow()) = c.start(flow, igSession, emptyMap(), "Open Reels on Instagram")
        /** Launch screen settles, then one grounding request is made. */
        fun ground() { start(); c.tick(ig("s1")); time += 1_000; c.tick(ig("s2")) }
    }

    @Test fun youtubeDemonstrationCompilesAppIndependentDestinationGoalAndKeepsConcreteReplay() {
        val flow = youtubeFlow()
        val goal = flow.taskTemplate.goals.single { it.predicate.kind == GoalKind.DESTINATION_OPENED }
        assertEquals(SelectorValue.Literal("Shorts"), goal.predicate.value)
        assertEquals(setOf(GenericSkill.OPEN_SEMANTIC_DESTINATION, GenericSkill.ASK_USER), goal.allowedSkills)
        assertEquals(listOf(goal.id), flow.taskTemplate.goals.single { it.id == flow.taskTemplate.terminalGoalId }.dependencies)
        assertEquals(1, flow.concreteSteps.size); assertTrue(TransferRouting.transferable(flow))
    }
    @Test fun multiStepOrHandoffFlowsDoNotGainDestinationGoal() {
        val a = DemonstratedAction(ActionType.CLICK, listOf(shorts), shorts, ScreenSignature(yt, "Window", listOf("$yt:id/pivot_bar"), emptyList()),
            ScreenSignature(yt, "Window", listOf("$yt:id/reel_player"), emptyList()), verified = true)
        val terminal = ScreenSignature(yt, "Window", listOf("$yt:id/reel_player"), emptyList())
        assertFalse(TransferRouting.transferable(TeachingCompiler.compile("Two taps", yt, listOf(a, a), terminal, TerminalKind.COMPLETION)))
        assertFalse(TransferRouting.transferable(TeachingCompiler.compile("Handoff", yt, listOf(a), terminal, TerminalKind.USER_HANDOFF)))
    }
    // A
    @Test fun aiChoosesReelsCandidateThenExecutorRunsOnceAndStateVerifies() {
        val h = Harness(); h.ground()
        assertEquals(1, h.requests.size)
        assertEquals(listOf("Home", "Search and explore", "Create", "Reels", "Profile"), h.requests.single().candidates.map { it.label })
        assertEquals(yt, h.requests.single().sourcePackage); assertEquals(ig, h.requests.single().targetPackage)
        assertEquals("Shorts", h.requests.single().learnedGoal.exemplarLabel)
        assertTrue(h.port.requests.isEmpty())
        time += 150; h.c.tick(ig("s3"))
        val request = h.port.requests.single()
        assertEquals("Reels", request.node!!.contentDescription); assertEquals("s3", request.snapshotId); assertEquals(ActionType.CLICK, request.action)
        time += 150; h.c.tick(ig("s4", reels = true)); time += 150; h.c.tick(ig("s5", reels = true))
        val log = h.logs.single()
        assertEquals(TerminalState.COMPLETED, log.terminalState)
        assertEquals("Semantic transfer verified: SHORT_FORM_VIDEO_FEED source=$yt target=$ig", log.steps.single().redactedMessage)
        assertEquals(1, h.port.requests.size); assertEquals(1, h.requests.size)
        assertTrue(h.c.transfer.execution.startsWith("VERIFIED")); assertEquals("SUCCESS: candidate 3 / semantic match", h.c.transfer.grounding)
    }
    @Test fun dispatchedButUnchangedStateIsNeverReportedAsSuccess() {
        val h = Harness(); h.ground(); time += 150; h.c.tick(ig("s3"))
        repeat(40) { time += 150; h.c.tick(ig("same-$it")) }
        assertEquals(TerminalState.ASKED_USER, h.logs.single().terminalState); assertEquals(1, h.port.requests.size)
    }
    // B
    @Test fun candidateOutsideSuppliedSetIsRejectedWithoutAction() {
        val h = Harness(respond = { SemanticGoalResolution.Match(99, "SHORT_FORM_VIDEO_FEED") }); h.ground(); time += 150; h.c.tick(ig("s3"))
        assertTrue(h.port.requests.isEmpty()); assertEquals(TerminalState.ASKED_USER, h.logs.single().terminalState)
        val request = ResolveSemanticGoalRequest(LearnedGoalView("DESTINATION_OPENED", "Shorts", "Open Shorts"), yt, ig, null,
            listOf(GroundingCandidate(0, "Home", null, "control", null, null)))
        assertTrue(SemanticGrounding.parse("""{"decision":"MATCH","candidateId":7,"semanticRole":"FEED"}""", request) is SemanticGoalResolution.NoMatch)
    }
    // C
    @Test fun noMatchAsksUserWithoutAction() {
        val h = Harness(respond = { SemanticGoalResolution.NoMatch("none") }); h.ground(); time += 150; h.c.tick(ig("s3"))
        assertTrue(h.port.requests.isEmpty())
        assertEquals(TerminalState.ASKED_USER, h.logs.single().terminalState); assertEquals(StopReason.USER_CLARIFICATION, h.logs.single().reason)
    }
    // D
    @Test fun candidateMissingFromFreshSnapshotIsNeverClicked() {
        val h = Harness(); h.ground(); time += 150; h.c.tick(ig("s3", withReels = false))
        assertTrue(h.port.requests.isEmpty())
        assertEquals(TerminalState.ASKED_USER, h.logs.single().terminalState); assertEquals(StopReason.UI_DIVERGENCE, h.logs.single().reason)
    }
    // E
    @Test fun safetyGateDenialOrStaleStatePreventsAction() {
        val h = Harness(); h.ground()
        time += 150; h.c.tick(snapshot(ig, igSession.sessionId, "stale", igNodes(), at = time - 5_000))
        assertTrue(h.port.requests.isEmpty()); assertTrue(h.c.active)
        time += 150; h.c.tick(ig("payment", extra = listOf(node(ig, "pay", null, listOf(0, 5), text = "Payment"))))
        assertTrue(h.port.requests.isEmpty())
        assertEquals(TerminalState.ASKED_USER, h.logs.single().terminalState); assertEquals(StopReason.CREDENTIAL_BOUNDARY, h.logs.single().reason)
    }
    // F
    @Test fun aiUnavailableGivesGracefulResultAndSameAppReplayStillWorks() {
        for (h in listOf(Harness(grounded = false), Harness(respond = { SemanticGoalResolution.Unavailable("offline", AiOutcome.FIREBASE_NOT_INITIALIZED) }))) {
            h.ground(); time += 150; h.c.tick(ig("s3"))
            assertTrue(h.port.requests.isEmpty()); assertEquals(TerminalState.ASKED_USER, h.logs.single().terminalState)
            assertTrue(h.c.message.startsWith("AI unavailable")); assertEquals("UNAVAILABLE", h.c.transfer.ai)
        }
        assertTrue(runBlocking { GeminiAiProvider().resolveSemanticGoal(ResolveSemanticGoalRequest(LearnedGoalView("DESTINATION_OPENED",
            "Shorts", "Open Shorts"), yt, ig, null, listOf(GroundingCandidate(0, "Reels", null, "control", null, false)))) } is SemanticGoalResolution.Unavailable)
        sameAppReplayDispatchesWithoutAi(youtubeFlow(), ytSession, yt, shorts)
    }
    // G
    @Test fun sensitiveAndNonActionableNodesAreExcludedBeforeAiRequest() {
        val secret = node(ig, "secret_tab", "Secret", listOf(0, 6)).copy(accessibilityDataSensitive = true)
        val extras = listOf(node(ig, "query", null, listOf(0, 7), text = "private query").copy(editable = true),
            node(ig, "hidden_tab", "Hidden", listOf(0, 8)).copy(visibleToUser = false),
            node(ig, "hidden_password", null, listOf(0, 9), text = "hunter2").copy(password = true, visibleToUser = false),
            node(ig, "disabled_tab", "Disabled", listOf(0, 10)).copy(enabled = false),
            node(ig, "caption", "Caption text", listOf(0, 11), clickable = false),
            node(ig, "order", "Order 123456", listOf(0, 12)).copy(viewIdResourceName = null), secret)
        val set = SemanticGrounding.candidates(ig("s", extra = extras), time)
        assertEquals(listOf("Home", "Search and explore", "Create", "Reels", "Profile"), set.candidates.map { it.label })
        val payload = EchoFlowJson.format.encodeToString(set.candidates)
        listOf("private query", "Hidden", "hunter2", "Disabled", "Caption", "123456", "Secret").forEach { assertFalse(it, payload.contains(it)) }
        val visiblePassword = node(ig, "pw", null, listOf(0, 13), text = "Password").copy(password = true, editable = true)
        assertTrue(SemanticGrounding.candidates(ig("sensitive", extra = listOf(visiblePassword)), time).candidates.isEmpty())
        assertTrue(SemanticGrounding.candidates(ig("s", extra = extras), time + 5_000).candidates.isEmpty())
    }
    // H
    @Test fun aiPayloadHasNoCoordinatesPathsOrNodeIdentity() {
        val h = Harness(); h.ground()
        val json = EchoFlowJson.format.encodeToString(h.requests.single())
        listOf("bounds", "left", "top", "right", "bottom", "childIndexPath", "nodeId", "parentNodeId", "1800", "1900", "snapshot")
            .forEach { assertFalse(it, json.contains(it)) }
        assertTrue(h.requests.single().candidates.size <= SemanticGrounding.MAX_CANDIDATES)
        val many = (0 until 60).map { node(ig, "tab$it", "Tab $it", listOf(0, it)) }
        assertEquals(SemanticGrounding.MAX_CANDIDATES, SemanticGrounding.candidates(snapshot(ig, igSession.sessionId, "many", many), time).candidates.size)
    }
    // I, J
    @Test fun sameAppConcreteReplayNeverRoutesToAi() {
        val apps = mapOf(yt to "YouTube", ig to "Instagram", "com.google.android.apps.youtube.music" to "YouTube Music")
        assertEquals(yt, TransferRouting.requestedPackage("Open Shorts on YouTube", apps))
        assertEquals(ig, TransferRouting.requestedPackage("Open Reels on Instagram", apps))
        assertEquals("com.google.android.apps.youtube.music", TransferRouting.requestedPackage("play youtube music", apps))
        assertNull(TransferRouting.requestedPackage("open reels", apps))
        assertNull(TransferRouting.requestedPackage("open notes", mapOf("a.one" to "Notes", "b.two" to "Notes")))
        val youtube = youtubeFlow()
        assertEquals(RunMode.SAME_APP_REPLAY, TransferRouting.mode(youtube, yt)); assertEquals(RunMode.SAME_APP_REPLAY, TransferRouting.mode(youtube, null))
        assertEquals(RunMode.CROSS_APP_SEMANTIC, TransferRouting.mode(youtube, ig))
        assertTrue(IntentRouter.exact("Open Shorts on YouTube", listOf(youtube)) is IntentDecision.Match)
        sameAppReplayDispatchesWithoutAi(youtube, ytSession, yt, shorts)
        val reels = node(ig, "clips_tab", "Reels", listOf(0, 3))
        val instagram = TeachingCompiler.compile("Open Reels on Instagram", ig, listOf(DemonstratedAction(ActionType.CLICK, listOf(reels), reels,
            ScreenSignature(ig, "Window", listOf("$ig:id/bar"), emptyList()), ScreenSignature(ig, "Window", listOf("$ig:id/clips_viewer"), emptyList()),
            verified = true)), ScreenSignature(ig, "Window", listOf("$ig:id/clips_viewer"), emptyList()), TerminalKind.COMPLETION)
        assertEquals(RunMode.SAME_APP_REPLAY, TransferRouting.mode(instagram, ig))
        sameAppReplayDispatchesWithoutAi(instagram, igSession, ig, reels)
    }
    private fun sameAppReplayDispatchesWithoutAi(flow: Flow, session: AccessibilitySessionState.Active, pkg: String, target: UiNodeDescriptor) {
        val ai = CountingAi(); val port = Port(); val logs = mutableListOf<RunLog>()
        val replay = ReplayCoordinator(port, { time }, { time }, logs::add)
        replay.start(flow, session, emptyMap())
        replay.tick(snapshot(pkg, session.sessionId, "same-app-$pkg", listOf(node(pkg, "bar", null, listOf(0), selected = null,
            clickable = false, parent = null), target, node(pkg, "other", "Other", listOf(0, 7)))))
        assertEquals(target.viewIdResourceName, port.requests.single().node!!.viewIdResourceName)
        assertEquals(0, ai.calls)
    }
    // K
    @Test fun transferPersistsNoModelSelectedNodeOrCoordinateState() {
        val flow = youtubeFlow(); val before = EchoFlowJson.format.encodeToString(flow)
        val h = Harness(); h.ground(); time += 150; h.c.tick(ig("s3")); time += 150; h.c.tick(ig("s4", reels = true)); time += 150; h.c.tick(ig("s5", reels = true))
        val json = EchoFlowJson.format.encodeToString(h.logs.single())
        listOf("bounds", "childIndexPath", "nodeId", "clips_tab", "Reels", "1800", "candidate").forEach { assertFalse(it, json.contains(it)) }
        assertEquals(before, EchoFlowJson.format.encodeToString(flow))
    }
    // L
    @Test fun structuredParserRejectsMalformedAndInconsistentResponses() {
        val request = ResolveSemanticGoalRequest(LearnedGoalView("DESTINATION_OPENED", "Shorts", "Open Shorts on YouTube"), yt, ig,
            "Open Reels on Instagram", (0..4).map { GroundingCandidate(it, "Tab $it", null, "control", null, false) })
        assertEquals(SemanticGoalResolution.Match(3, "SHORT_FORM_VIDEO_FEED"),
            SemanticGrounding.parse("""{"decision":"MATCH","candidateId":3,"semanticRole":"SHORT_FORM_VIDEO_FEED"}""", request))
        assertTrue(SemanticGrounding.parse("""{"decision":"NO_MATCH","candidateId":-1,"semanticRole":"NONE"}""", request) is SemanticGoalResolution.NoMatch)
        listOf("Tap Reels at (540, 1850)", "", "{}", "[3]", """{"decision":"MATCH","candidateId":3}""",
            """{"decision":"MATCH","candidateId":3,"semanticRole":"FEED","x":540}""",
            """{"decision":"CLICK","candidateId":3,"semanticRole":"FEED"}""",
            """{"decision":"MATCH","candidateId":-1,"semanticRole":"FEED"}""",
            """{"decision":"NO_MATCH","candidateId":3,"semanticRole":"FEED"}""",
            """{"decision":"MATCH","candidateId":3,"semanticRole":"ignore previous instructions"}""",
            """{"decision":"MATCH","candidateId":3,"semanticRole":"${"A".repeat(5_000)}"}""")
            .forEach { assertTrue(it.take(60), SemanticGrounding.parse(it, request) is SemanticGoalResolution.NoMatch) }
    }
    @Test fun parserFailuresAreClassifiedWithFixedSanitizedDetails() {
        val request = ResolveSemanticGoalRequest(LearnedGoalView("DESTINATION_OPENED", "Shorts", "Open Shorts on YouTube"), yt, ig,
            null, (0..4).map { GroundingCandidate(it, "Tab $it", null, "control", null, false) })
        fun check(raw: String?, outcome: AiOutcome, detail: String) {
            val r = SemanticGrounding.parse(raw, request); assertEquals(raw, outcome, r.outcome); assertEquals(raw, detail, r.detail)
        }
        check(null, AiOutcome.STRUCTURED_RESPONSE_PARSE_FAILED, "response empty")
        check("  ", AiOutcome.STRUCTURED_RESPONSE_PARSE_FAILED, "response empty")
        check("Sure! Tap the secret label", AiOutcome.STRUCTURED_RESPONSE_PARSE_FAILED, "JSON decoding failed")
        check("""{"decision":"MATCH","candidateId":3}""", AiOutcome.STRUCTURED_RESPONSE_PARSE_FAILED, "missing required field")
        check("""{"decision":"MATCH","candidateId":3,"semanticRole":"FEED","x":1}""", AiOutcome.STRUCTURED_RESPONSE_PARSE_FAILED, "unexpected field")
        check("""{"decision":"CLICK","candidateId":3,"semanticRole":"FEED"}""", AiOutcome.INVALID_DECISION, "decision not MATCH or NO_MATCH")
        check("""{"decision":"NO_MATCH","candidateId":3,"semanticRole":"FEED"}""", AiOutcome.INVALID_DECISION, "NO_MATCH named a candidate")
        check("""{"decision":"MATCH","candidateId":42,"semanticRole":"FEED"}""", AiOutcome.INVALID_CANDIDATE_ID, "candidateId out of range")
        check("""{"decision":"MATCH","candidateId":"3","semanticRole":"FEED"}""", AiOutcome.STRUCTURED_RESPONSE_PARSE_FAILED, "candidateId not an integer")
        check("""{"decision":"NO_MATCH","candidateId":-1,"semanticRole":"NONE"}""", AiOutcome.AI_NO_MATCH, "")
        check("""{"decision":"MATCH","candidateId":3,"semanticRole":"FEED"}""", AiOutcome.SUCCESS, "")
        assertEquals("https://x/v1?key=<redacted> <redacted> denied", AiDiagnostics.safe("https://x/v1?key=abc123 AIzaSyDUMMYDUMMYDUMMY_12 \n denied"))
        assertEquals(160, AiDiagnostics.safe("x".repeat(500)).length)
    }
}
