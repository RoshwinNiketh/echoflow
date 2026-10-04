package com.echoflow.v2

import com.echoflow.accessibility.*
import com.echoflow.v2.model.*
import com.echoflow.v2.perception.*
import com.echoflow.v2.planner.*
import com.echoflow.v2.privacy.*
import com.echoflow.v2.runtime.*
import com.echoflow.v2.spatial.SpatialGraphStage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** Generic fixtures. These tests establish local boundaries, not physical capture success. */
class V2PrivacyArchitectureTest {
    private val pkg = "org.example.target"
    private val foreign = "org.example.other"
    private val display = VisualRect(0, 0, 1000, 2000)
    private val bar = VisualRect(0, 0, 1000, 100)
    private class Store : ProtectedAppsStore {
        var saved = emptySet<String>(); var writable = true
        override fun read() = saved.toSet()
        override fun write(packages: Set<String>): Boolean {
            if (!writable) return false
            saved = packages.toSet(); return true
        }
    }
    private fun safe() = CaptureSafetyDiagnostics(decision = CaptureSafetyDecision.ALLOW_LOCAL_PERCEPTION,
        metadataComplete = true, inspectedNodeCount = 1)
    private fun success(run: Long, safety: CaptureSafetyDiagnostics = safe(), text: String = "Continue"): VisualPerceptionResult.Success {
        val graph = SpatialGraphFixtures.graph(listOf(SpatialGraphFixtures.element(9, VisualRect(10, 200, 200, 240), text)))
            .copy(targetPackage = pkg, capturedAtEpochMs = System.currentTimeMillis())
        val built = SpatialGraphStage().build(graph, run)
        return built.copy(diagnostics = CaptureDiagnostics(pkg, 35, chosenWindowId = 7, chosenWindowBounds = display,
            foregroundOwnership = ForegroundOwnership.TARGET, captureSafety = safety,
            contentSafetyFailure = CaptureContentPolicy.failure(safety, graph), localCaptureAllowed = true,
            startup = LaunchDiagnostics(startupState = StartupState.COMPLETED, targetWindowGeneration = 2,
                currentWindowId = 7, finalFrameWindowId = 7, finalFrameGeneration = 2)))
    }
    private inner class Port : VisualPerceptionPort {
        var calls = 0; var cancels = 0
        var receiver: ((VisualPerceptionResult) -> Unit)? = null; var run = 0L
        override fun captureOnce(targetPackage: String, callback: (VisualPerceptionResult) -> Unit) = error("Use run boundary")
        override fun captureOnce(targetPackage: String, runId: Long, callback: (VisualPerceptionResult) -> Unit) {
            calls++; run = runId; receiver = callback
        }
        override fun cancel() { cancels++ }
        fun finish(safety: CaptureSafetyDiagnostics = safe()) { receiver!!(success(run, safety)) }
    }
    private fun setup(): Triple<ProtectedAppsRepository, VisualPerceptionRuntime, Port> {
        val repo = ProtectedAppsRepository(Store())
        val runtime = VisualPerceptionRuntime(repo::isProtected, "org.example.host")
        repo.addListener(runtime::protectionChanged)
        val port = Port(); runtime.port = port
        return Triple(repo, runtime, port)
    }
    @Test fun emptyDefaultAllowsUnprotectedLocalCapture() {
        val (repo, runtime, port) = setup()
        assertTrue(repo.getProtectedPackages().isEmpty()); assertTrue(runtime.captureOnce(pkg))
        port.finish(); assertNotNull(runtime.lastSpatialGraph()); assertEquals(1, port.calls)
    }
    @Test fun protectedPackageNeverInvokesCapturePort() {
        val (repo, runtime, port) = setup(); repo.setProtected(pkg, true)
        assertFalse(runtime.captureOnce(pkg)); assertEquals(0, port.calls)
        assertEquals(PerceptionFailure.PROTECTED_APP, (runtime.lastResult() as VisualPerceptionResult.Failure).reason)
        assertNull(runtime.lastSpatialGraph())
    }
    @Test fun actualProtectedForegroundAlsoRefusesDifferentRequestedPackage() {
        val repo = ProtectedAppsRepository(Store()); repo.setProtected(foreign, true)
        assertEquals(PerceptionFailure.PROTECTED_APP, CapturePackagePolicy.rejection(pkg, foreign, repo::isProtected))
        assertNull(CapturePackagePolicy.rejection(pkg, pkg, repo::isProtected))
    }
    @Test fun packageOnlyTogglePersistsAcrossRepositoryRecreation() {
        val store = Store(); val repo = ProtectedAppsRepository(store)
        repo.setProtected(pkg, true); assertEquals(setOf(pkg), store.saved)
        val recreated = ProtectedAppsRepository(store); assertTrue(recreated.isProtected(pkg))
        recreated.setProtected(pkg, false); assertTrue(ProtectedAppsRepository(store).getProtectedPackages().isEmpty())
    }
    @Test fun failedPreferenceWriteDoesNotPretendProtectionWasSaved() {
        val store = Store(); store.writable = false; val repo = ProtectedAppsRepository(store)
        try { repo.setProtected(pkg, true); fail("Write failure ignored") } catch (_: IllegalStateException) { }
        assertFalse(repo.isProtected(pkg))
    }
    @Test fun protectingCurrentGraphClearsItAndRejectsLateCallbacks() {
        val (repo, runtime, port) = setup(); runtime.captureOnce(pkg); port.finish()
        repo.setProtected(pkg, true); assertNull(runtime.lastSpatialGraph())
        port.finish(); assertNull(runtime.lastSpatialGraph())
        assertEquals(PlannerProjectionFailure.PROTECTED_APP, (runtime.plannerProjection() as PlannerProjectionResult.Unavailable).reason)
    }
    @Test fun protectingInFlightCaptureCancelsAndIgnoresItsLateSuccess() {
        val (repo, runtime, port) = setup(); runtime.captureOnce(pkg); repo.setProtected(pkg, true)
        assertFalse(runtime.isProcessing()); assertTrue(port.cancels > 0); port.finish()
        assertEquals(PerceptionFailure.PROTECTED_APP, (runtime.lastResult() as VisualPerceptionResult.Failure).reason)
        assertNull(runtime.lastSpatialGraph())
    }
    @Test fun unprotectingRequiresNewCaptureBeforeProjection() {
        val (repo, runtime, port) = setup(); runtime.captureOnce(pkg); port.finish()
        repo.setProtected(pkg, true); repo.setProtected(pkg, false)
        assertNull(runtime.lastSpatialGraph()); assertTrue(runtime.plannerProjection() is PlannerProjectionResult.Unavailable)
        runtime.captureOnce(pkg); port.finish(); assertTrue(runtime.plannerProjection() is PlannerProjectionResult.Ready)
    }
    @Test fun verifiedForeignAppInvalidatesAndReturningCannotResurrectGraph() {
        val (_, runtime, port) = setup(); runtime.captureOnce(pkg); port.finish()
        runtime.foregroundChanged(foreign); runtime.foregroundChanged(pkg)
        assertNull(runtime.lastSpatialGraph())
        assertEquals(PerceptionFailure.FRESH_PERCEPTION_REQUIRED, (runtime.lastResult() as VisualPerceptionResult.Failure).reason)
    }
    @Test fun protectedForegroundStopsWorkAndReturningRequiresFreshPerception() {
        val (repo, runtime, port) = setup(); repo.setProtected(foreign, true)
        runtime.captureOnce(pkg); port.finish(); var stopped: PerceptionFailure? = null
        runtime.privacyInvalidated = { stopped = it }; runtime.foregroundChanged(foreign)
        assertEquals(PerceptionFailure.PROTECTED_APP, stopped); runtime.foregroundChanged(pkg)
        assertNull(runtime.lastSpatialGraph())
        assertEquals(PerceptionFailure.FRESH_PERCEPTION_REQUIRED, (runtime.lastResult() as VisualPerceptionResult.Failure).reason)
    }
    @Test fun hostReviewAndUnownedNotificationEventDoNotPermanentlyInvalidate() {
        val (_, runtime, port) = setup(); runtime.captureOnce(pkg); port.finish()
        runtime.foregroundChanged(null); runtime.foregroundChanged("org.example.host"); runtime.foregroundChanged(pkg)
        assertNotNull(runtime.lastSpatialGraph())
    }
    @Test fun recentsStartupDuringArmedManualCaptureDoesNotReviveOldGraphOrCancelArm() {
        val (_, runtime, port) = setup(); runtime.captureOnce(pkg); runtime.foregroundChanged("org.example.launcher")
        assertTrue(runtime.isProcessing()); assertNull(runtime.lastSpatialGraph())
        runtime.foregroundChanged(pkg); port.finish(); assertNotNull(runtime.lastSpatialGraph())
    }
    @Test fun optionalTruncatedMenuMetadataPreservesLocalGraphButBlocksProjection() {
        val (_, runtime, port) = setup(); runtime.captureOnce(pkg)
        port.finish(safe().copy(metadataComplete = false, metadataCaptureStatus = "TRUNCATED",
            metadataIncompleteReasons = listOf("TIME_LIMIT")))
        assertTrue(runtime.lastResult() is VisualPerceptionResult.Success); assertNotNull(runtime.lastSpatialGraph())
        assertEquals(PlannerProjectionFailure.PROJECTION_PRIVACY_BLOCKED,
            (runtime.plannerProjection() as PlannerProjectionResult.Unavailable).reason)
    }
    @Test fun locallyCapturedPasswordStateIsNotAPlannerRequest() = runBlocking {
        val value = success(42, safe().copy(passwordNodeCount = 1))
        assertEquals(PerceptionFailure.SENSITIVE_STATE, value.diagnostics!!.contentSafetyFailure)
        var calls = 0
        val provider = object : V2Planner {
            override suspend fun testV2Planner() = error("No fixture call")
            override suspend fun planCurrentScreen(request: PlannerScreenRequest): PlannerResult { calls++; return PlannerResult.Validated(PlannerProposal.Done) }
        }
        val result = CurrentScreenPlanner(provider) { PlannerUiProjection.create(value, 42, false) }.plan("Continue")
        assertEquals(PlannerResult.Failed(PlannerFailure.SENSITIVE_STATE), result.result); assertEquals(0, calls)
    }
    @Test fun highConfidenceOcrSensitiveEvidenceWinsEvenWithMissingMetadata() {
        val value = success(42, safe().copy(metadataComplete = false), "Enter verification code")
        assertEquals(PerceptionFailure.SENSITIVE_STATE, value.diagnostics!!.contentSafetyFailure)
    }
    @Test fun ordinaryEditorsBlockOnlyProjectionDueToMissingPixelProvenance() {
        val value = success(42, safe().copy(editableNodeCount = 1))
        assertEquals(PerceptionFailure.PROJECTION_PRIVACY_BLOCKED, value.diagnostics!!.contentSafetyFailure)
    }
    @Test fun protectedRefusalPreservesOriginalReasonAtPlannerBoundary() = runBlocking {
        val (repo, runtime, _) = setup(); repo.setProtected(pkg, true); runtime.captureOnce(pkg)
        val provider = object : V2Planner {
            override suspend fun testV2Planner() = error("No call")
            override suspend fun planCurrentScreen(request: PlannerScreenRequest) = error("Protected request escaped")
        }
        val result = CurrentScreenPlanner(provider, runtime::plannerProjection).plan("Continue")
        assertEquals(PlannerResult.Failed(PlannerFailure.PROTECTED_APP), result.result)
        assertEquals(PerceptionFailure.PROTECTED_APP, result.captureFailure)
    }
    @Test fun protectionWhilePlannerIsInFlightPreventsPublication() = runBlocking {
        var current: PlannerProjectionResult = PlannerProjectionResult.Ready(PlannerUiView(42, 2,
            listOf(PlannerUiGroup(1, listOf(PlannerUiElement(9, "Continue"))))), 0)
        val provider = object : V2Planner {
            override suspend fun testV2Planner() = error("No call")
            override suspend fun planCurrentScreen(request: PlannerScreenRequest): PlannerResult {
                current = PlannerProjectionResult.Unavailable(PlannerProjectionFailure.PROTECTED_APP, PerceptionFailure.PROTECTED_APP)
                return PlannerResult.Validated(PlannerProposal.Click(9))
            }
        }
        assertEquals(PlannerResult.Failed(PlannerFailure.PROTECTED_APP), CurrentScreenPlanner(provider) { current }.plan("Continue").result)
    }
    @Test fun everyTruncationReasonIncludingSiblingAndTextIsIncompleteForV2() {
        val n = UiNodeDescriptor("node", pkg, "View", null, "Continue", null, NodeBounds(0, 0, 100, 100),
            false, true, false, false, false, true, listOf(0))
        val metrics = SnapshotMetrics(0, 1, 1, 1, 1, true, false, emptyList(), SnapshotTrigger.MANUAL_REQUEST,
            1, 0, 0, 0, 0, 0)
        fun withMetrics(m: SnapshotMetrics) = AccessibilitySnapshot("snapshot", "session", 1, pkg, pkg, null, SnapshotTrigger.MANUAL_REQUEST,
            listOf(n), listOf(n), ScreenSignature(pkg, null, emptyList(), emptyList()), m)
        val snapshot = withMetrics(metrics)
        assertTrue(V2MetadataCompleteness.complete(snapshot))
        for (reason in IncompleteReason.entries) {
            val incomplete = withMetrics(metrics.copy(truncated = true, incompleteReasons = listOf(reason)))
            assertFalse(reason.name, V2MetadataCompleteness.complete(incomplete))
            assertFalse(reason.name, CaptureSafetyGate.evaluate(incomplete, "session", pkg, 1).metadataComplete)
        }
        assertFalse(V2MetadataCompleteness.complete(snapshot, "TRUNCATED"))
        assertFalse(V2MetadataCompleteness.complete(withMetrics(metrics.copy(truncated = true))))
    }
    @Test fun legacyContradictoryCompleteFlagCannotAuthorizeProjection() {
        val value = success(42).let { it.copy(diagnostics = it.diagnostics!!.copy(
            captureSafety = safe().copy(metadataCaptureStatus = "TRUNCATED", metadataIncompleteReasons = listOf("SIBLING_LIMIT")),
            contentSafetyFailure = null)) }
        assertEquals(PlannerProjectionFailure.PROJECTION_PRIVACY_BLOCKED,
            (PlannerUiProjection.create(value, 42, false) as PlannerProjectionResult.Unavailable).reason)
    }
    @Test fun exactFullWindowContainerDoesNotRefuseNarrowVerifiedBar() {
        assertFalse(MaskedClickablePolicy.hidden(display, bar, display))
        val state = ManualDisplayState(CapturePermission(7, display, display, CaptureMode.WINDOW_API_34_PLUS), 0, 1,
            listOf(ManualDisplayWindow(7, 1, 1, display), ManualDisplayWindow(8, 3, 2, bar, true)), 0, 0,
            clickables = listOf(CaptureClickableGeometry(display)))
        assertEquals(listOf(bar), ManualDisplayPolicy.masks(state))
        val d = CaptureDiagnostics(pkg, 35, chosenWindowBounds = display).withVerifiedMasks(ManualDisplayPolicy.maskContributors(state))
        val summary = CaptureMaskSummary.create(d, null, state.clickables)
        assertFalse(summary.refusalRequired); assertEquals(listOf(display), summary.regions.single().edgeOnlyClickableBounds)
    }
    @Test fun substantialHiddenControlStillRefusesEvenAlongsideFullContainer() {
        val hidden = VisualRect(10, 50, 100, 120)
        assertTrue(MaskedClickablePolicy.hidden(hidden, bar, display))
        val state = ManualDisplayState(CapturePermission(7, display, display, CaptureMode.WINDOW_API_34_PLUS), 0, 1,
            listOf(ManualDisplayWindow(7, 1, 1, display), ManualDisplayWindow(8, 3, 2, bar, true)), 0, 0,
            clickables = listOf(CaptureClickableGeometry(display), CaptureClickableGeometry(hidden)))
        try { ManualDisplayPolicy.masks(state); fail("Hidden control permitted") }
        catch (e: ManualCaptureRefusal) { assertEquals(PerceptionFailure.CAPTURE_MASKED_CLICKABLE, e.reason) }
    }
    @Test fun fullWindowIsNotExemptWhenMaskCoversMeaningfulRegion() {
        assertTrue(MaskedClickablePolicy.hidden(display, VisualRect(0, 0, 1000, 1200), display))
        assertTrue(MaskedClickablePolicy.hidden(display, display, display))
    }
    @Test fun centerInsideMaskRefusesEvenWhenMaskedAreaBelowHalf() {
        assertTrue(MaskedClickablePolicy.hidden(VisualRect(10, 50, 110, 150), VisualRect(40, 90, 80, 110), display))
    }
    @Test fun minorEdgeIntersectionIsDiagnosticWithoutGestureAuthority() {
        assertFalse(MaskedClickablePolicy.hidden(VisualRect(10, 90, 100, 190), bar, display))
        assertFalse(MaskedClickablePolicy.hidden(VisualRect(10, 100, 100, 190), bar, display))
    }
    @Test fun originalPlatformRefusalIsNotHiddenByNoCurrentGraph() {
        for (reason in listOf(PerceptionFailure.SCREENSHOT_SECURE_WINDOW, PerceptionFailure.CAPTURE_OCCLUDED,
            PerceptionFailure.BITMAP_GEOMETRY_MISMATCH)) {
            val projection = PlannerUiProjection.create(VisualPerceptionResult.Failure(reason, "Fixture"), 42, false)
                as PlannerProjectionResult.Unavailable
            assertEquals(reason, projection.captureFailure); assertTrue(projection.describe().contains(reason.name))
        }
    }
}
