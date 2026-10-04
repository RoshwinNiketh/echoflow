package com.echoflow.v2

import com.echoflow.v2.model.*
import com.echoflow.v2.perception.*
import com.echoflow.v2.runtime.*
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

/** Metadata policy and coordinate tests only; no claim of Android screenshot/OCR success. */
class TargetWindowSelectorTest {
    private val target = "org.example.target"
    private val own = "org.example.controller"
    private val foreign = "org.example.other"
    private val display = VisualRect(0, 0, 1200, 2400)
    private fun app(id: Int = 10, pkg: String? = target, active: Boolean = true,
        focused: Boolean = true, bounds: VisualRect = display, layer: Int = 1) =
        TargetWindowMetadata(id, TargetWindowSelector.APPLICATION, pkg, active, focused, bounds, layer)
    private fun other(id: Int, type: Int, bounds: VisualRect, active: Boolean = false) =
        TargetWindowMetadata(id, type, null, active, false, bounds, layer = 10)
    private fun select(windows: List<TargetWindowMetadata>, sdk: Int = 36, requested: String = target,
        expected: CapturePermission? = null) = TargetWindowSelector.select(requested, own, sdk, windows, display, expected)
    private fun allowed(result: CaptureGateResult) = (result as CaptureGateResult.Allowed).permission
    private fun rejection(result: CaptureGateResult) = (result as CaptureGateResult.Rejected).diagnostics.rejectionReason

    @Test fun postActionAdoptsSamePackageDialogAndSheetButExactPreActionRejects() {
        for (bounds in listOf(display, VisualRect(100, 300, 1100, 2000), VisualRect(0, 1200, 1200, 2400))) {
            val old = app(active = false, focused = false)
            val next = app(11, bounds = bounds, layer = 2)
            val windows = listOf(old, next)
            val result = TargetWindowSelector.select(target, own, 36, windows, display, rejectCovering = true)
            assertEquals(11, allowed(result).windowId)
            val previous = CapturePermission(10, display, display, CaptureMode.WINDOW_API_34_PLUS)
            assertEquals(CaptureRejection.TARGET_WINDOW_CHANGED, rejection(select(windows, expected = previous)))
        }
    }
    @Test fun postActionForeignCoveringNotificationAndOverlayRejectOnAllCaptureApis() {
        for (sdk in listOf(30, 33, 34, 36)) for (type in listOf(2, 3, 4)) {
            val windows = listOf(app(), other(20, type, VisualRect(100, 100, 1100, 400)))
            val result = TargetWindowSelector.select(target, own, sdk, windows, display, rejectCovering = true)
            assertEquals(CaptureRejection.DISPLAY_OCCLUSION_CHANGED, rejection(result))
        }
        val windows = listOf(app(active = false, focused = false), app(11, foreign, layer = 2))
        assertTrue(TargetWindowSelector.select(target, own, 36, windows, display, rejectCovering = true) is CaptureGateResult.Rejected)
    }
    @Test fun successfulSamplesCanOnlyBeSupersededByExplicitSamePackageRebinding() {
        val machine = LaunchReadinessMachine(target, 100)
        val old = CapturePermission(10, display, display, CaptureMode.WINDOW_API_34_PLUS)
        machine.bind(target, old, 0)
        val sample = machine.requestCapture(10)!!
        assertFalse(machine.supersededByRebind(sample, old))
        machine.bind(target, old.copy(windowId = 11), 20)
        assertTrue(machine.supersededByRebind(sample, old))
        assertFalse(machine.supersededByRebind(sample.copy(runToken = 99), old))
        machine.fail(PerceptionFailure.SCREENSHOT_SECURE_WINDOW, 30)
        assertFalse(machine.supersededByRebind(sample, old))
    }
    @Test fun postActionPromotesVerifiedHigherModalDespiteUnderlyingActiveFocus() {
        for (bounds in listOf(VisualRect(100, 300, 1100, 2000), VisualRect(0, 1200, 1200, 2400), display)) {
            val windows = listOf(app(), app(11, active = false, focused = false, bounds = bounds, layer = 2))
            val post = TargetWindowSelector.select(target, own, 36, windows, display, rejectCovering = true)
            assertEquals(11, allowed(post).windowId)
            assertEquals(1, post.diagnostics.windowStack.sameTargetCoveringCount)
            assertTrue(post.diagnostics.windowStack.topWindowSameTargetApp)
            assertEquals(10, allowed(select(windows)).windowId) // Ordinary unbound manual selection is unchanged.
            val oldBinding = CapturePermission(10, display, display, CaptureMode.WINDOW_API_34_PLUS)
            assertEquals(CaptureRejection.TARGET_WINDOW_CHANGED, rejection(select(windows, expected = oldBinding)))
            val modalBinding = allowed(post)
            assertEquals(modalBinding, allowed(select(windows, expected = modalBinding)))
        }
    }
    @Test fun postActionNeverPromotesUnknownSystemOrForeignModal() {
        for (cover in listOf(app(11, pkg = null, active = false, focused = false, layer = 2),
            app(11, foreign, active = false, focused = false, layer = 2), other(11, 3, display))) {
            val result = TargetWindowSelector.select(target, own, 36, listOf(app(), cover), display, rejectCovering = true)
            assertTrue(result is CaptureGateResult.Rejected)
            assertTrue(result.diagnostics.windowStack.foreignCoveringCount + result.diagnostics.windowStack.unknownCoveringCount > 0)
        }
        val systemClaimingTarget = TargetWindowMetadata(11, 3, target, false, false, display, 2)
        assertEquals(CaptureRejection.DISPLAY_OCCLUSION_CHANGED, rejection(TargetWindowSelector.select(target, own,
            36, listOf(app(), systemClaimingTarget), display, rejectCovering = true)))
    }
    @Test fun ambiguousSameTargetModalAndUnsupportedDisplayRemainRejected() {
        val ambiguous = listOf(app(), app(11, active = false, focused = false, layer = 2),
            app(12, active = false, focused = false, layer = 2))
        assertEquals(CaptureRejection.MULTIPLE_UNRESOLVED_TARGET_WINDOWS, rejection(TargetWindowSelector.select(
            target, own, 36, ambiguous, display, rejectCovering = true)))
        assertTrue(TargetWindowSelector.select(target, own, 36, listOf(app().copy(displayId = 1)), display,
            rejectCovering = true) is CaptureGateResult.Rejected)
    }
    @Test fun modalRebindResetsOldStabilityEvidenceAndRejectsOldFrame() {
        val watcher = LaunchReadinessMachine(target, 88)
        val old = CapturePermission(10, display, display, CaptureMode.WINDOW_API_34_PLUS)
        watcher.bind(target, old, 0)
        val sample = watcher.requestCapture(350)!!
        watcher.bind(target, old.copy(windowId = 11, bounds = VisualRect(0, 1200, 1200, 2400)), 400)
        assertFalse(watcher.currentRequest(sample)); assertFalse(watcher.currentFrame(sample))
        assertEquals(BindingChange.UNCHANGED, watcher.bind(target, watcher.permission!!, 450))
        assertEquals(2L, watcher.generation)
        assertFalse(watcher.stability().stabilityReached)
    }
    @Test fun acceptsTargetWithStatusAndNavigationWindows() {
        for (sdk in listOf(30, 33, 34, 36)) {
            val result = select(listOf(app(), other(20, 3, VisualRect(0, 0, 1200, 80)),
                other(21, 3, VisualRect(0, 2320, 1200, 2400))), sdk)
            assertEquals(10, allowed(result).windowId)
            assertEquals(3, result.diagnostics.totalWindowCount)
            assertEquals(1, result.diagnostics.applicationWindowCount)
            assertEquals(1, result.diagnostics.matchingTargetWindowCount)
        }
    }
    @Test fun acceptsWindowSmallerThanDisplayWithoutChangingItsBounds() {
        val bounds = VisualRect(50, 100, 1150, 2200)
        for (sdk in listOf(30, 36)) assertEquals(bounds, allowed(select(listOf(app(bounds = bounds)), sdk)).bounds)
    }
    @Test fun activeDoesNotAlsoHaveToBeFocused() {
        assertEquals(10, allowed(select(listOf(app(focused = false)))).windowId)
    }
    @Test fun focusedTargetAcceptedWhenImeIsActive() {
        val result = select(listOf(app(active = false), other(20, 2, VisualRect(0, 1600, 1200, 2400), active = true)))
        assertEquals(10, allowed(result).windowId)
        assertEquals("FOCUSED_TARGET_WINDOW", result.diagnostics.selectionReason)
    }
    @Test fun visibleTopTargetFallbackUnderSystemOrAccessibilityOverlay() {
        for (type in listOf(2, 3, 4)) {
            val result = select(listOf(app(active = false, focused = false),
                other(20, type, display, active = true)))
            assertEquals(10, allowed(result).windowId)
            assertEquals("TOP_LAYER_TARGET_WINDOW", result.diagnostics.selectionReason)
        }
    }
    @Test fun unrelatedForegroundAppRejectedEvenIfBackgroundTargetExists() {
        val result = select(listOf(app(active = false, focused = false), app(11, foreign, layer = 2)))
        assertEquals(CaptureRejection.TARGET_NOT_FOREGROUND, rejection(result))
    }
    @Test fun activeForeignWindowOverridesStaleTargetFocus() {
        assertEquals(CaptureRejection.TARGET_NOT_FOREGROUND,
            rejection(select(listOf(app(active = false), app(11, foreign, focused = false, layer = 2)))))
    }
    @Test fun missingTargetAndEmptyWindowListHaveSpecificDiagnostics() {
        assertEquals(CaptureRejection.NO_TARGET_PACKAGE_WINDOW, rejection(select(listOf(app(pkg = foreign)))))
        assertEquals(CaptureRejection.NO_WINDOWS, rejection(select(emptyList())))
    }
    @Test fun missingTargetStillReportsKnownForeignForeground() {
        assertEquals(ForegroundOwnership.FOREIGN, select(listOf(app(pkg = foreign))).diagnostics.foregroundOwnership)
    }
    @Test fun controllerForegroundIsDistinguishedDuringInitialLaunch() {
        assertEquals(ForegroundOwnership.ECHOFLOW, select(listOf(app(pkg = own))).diagnostics.foregroundOwnership)
    }
    @Test fun unknownForegroundIsNeverReportedAsTargetOwnership() {
        assertEquals(ForegroundOwnership.UNKNOWN, select(listOf(app(pkg = null))).diagnostics.foregroundOwnership)
    }
    @Test fun higherForeignLayerReportsForeignOwnershipEvenWithActiveTarget() {
        assertEquals(ForegroundOwnership.FOREIGN, select(listOf(app(),
            app(11, foreign, false, false, layer = 2))).diagnostics.foregroundOwnership)
    }
    @Test fun oneActiveTargetAmongOtherApplicationsChosenDeterministically() {
        val windows = listOf(app(11, target, false, false, layer = 0),
            app(12, foreign, false, false, layer = 0), app())
        assertEquals(10, allowed(select(windows)).windowId)
        assertEquals(allowed(select(windows)), allowed(select(windows.reversed())))
    }
    @Test fun focusedTargetDialogPreferredOverMainTargetWindow() {
        assertEquals(11, allowed(select(listOf(app(), app(11, target, layer = 2,
            bounds = VisualRect(200, 600, 1000, 1800))))).windowId)
    }
    @Test fun ambiguousEquallyCredibleTargetsRejectedRatherThanIdTieBroken() {
        val windows = listOf(app(10, active = false, focused = false), app(11, active = false, focused = false))
        assertEquals(CaptureRejection.MULTIPLE_UNRESOLVED_TARGET_WINDOWS, rejection(select(windows)))
        assertEquals(rejection(select(windows)), rejection(select(windows.reversed())))
    }
    @Test fun uniqueLargestWindowAtSameLayerProvidesDeterministicFallback() {
        val windows = listOf(app(10, active = false, focused = false), app(11, active = false, focused = false,
            bounds = VisualRect(0, 0, 100, 100)))
        assertEquals(10, allowed(select(windows)).windowId)
        assertEquals(allowed(select(windows)), allowed(select(windows.reversed())))
    }
    @Test fun controllerApplicationAndOverlayNeverSelectedAsTarget() {
        assertEquals(PerceptionFailure.INVALID_TARGET,
            (select(listOf(app(pkg = own)), requested = own) as CaptureGateResult.Rejected).reason)
        assertEquals(CaptureRejection.NO_TARGET_PACKAGE_WINDOW,
            rejection(select(listOf(app(pkg = own), app().copy(type = 4)))))
        assertEquals(CaptureRejection.NO_TARGET_PACKAGE_WINDOW, rejection(select(listOf(app().copy(type = 4)))))
    }
    @Test fun systemWindowIsNeverAnApplicationCandidateEvenWithMatchingPackage() {
        assertEquals(CaptureRejection.NO_TARGET_PACKAGE_WINDOW, rejection(select(listOf(app().copy(type = 3)))))
    }
    @Test fun unreadableForegroundOwnershipFailsClosed() {
        assertEquals(CaptureRejection.TARGET_NOT_FOREGROUND, rejection(select(listOf(
            app(active = false, focused = false), app(11, pkg = null, layer = 2)))))
    }
    @Test fun higherForeignApplicationLayerMakesTargetOwnershipUncertain() {
        assertEquals(CaptureRejection.TARGET_NOT_FOREGROUND, rejection(select(listOf(
            app(), app(11, foreign, false, false, layer = 2)))))
    }
    @Test fun otherDisplayAndPipCannotWinSelection() {
        assertEquals(CaptureRejection.NO_TARGET_PACKAGE_WINDOW, rejection(select(listOf(app().copy(displayId = 2)))))
        assertEquals(CaptureRejection.INVALID_WINDOW_GEOMETRY, rejection(select(listOf(app().copy(pictureInPicture = true)))))
    }
    @Test fun invalidOrOffscreenBoundsRejected() {
        assertEquals(CaptureRejection.INVALID_WINDOW_GEOMETRY,
            rejection(select(listOf(app(bounds = VisualRect(0, 0, 0, 0))))))
        assertEquals(CaptureRejection.INVALID_WINDOW_GEOMETRY,
            rejection(select(listOf(app(bounds = VisualRect(1300, 0, 1400, 100))))))
    }
    @Test fun disappearingWindowCannotBeReplacedByAnotherSamePackageWindow() {
        val permission = allowed(select(listOf(app())))
        assertEquals(CaptureRejection.TARGET_WINDOW_DISAPPEARED, rejection(select(listOf(app(11)), expected = permission)))
        assertEquals(CaptureRejection.TARGET_WINDOW_DISAPPEARED, rejection(select(emptyList(), expected = permission)))
    }
    @Test fun selectedWindowChangeAndGeometryChangeHaveSpecificDiagnostics() {
        val permission = allowed(select(listOf(app())))
        assertEquals(CaptureRejection.TARGET_WINDOW_CHANGED, rejection(select(listOf(
            app(active = false, focused = false), app(11, layer = 2)), expected = permission)))
        assertEquals(CaptureRejection.TARGET_GEOMETRY_CHANGED, rejection(select(listOf(
            app(bounds = VisualRect(0, 100, 1200, 2400))), expected = permission)))
    }
    @Test fun windowModeIgnoresHarmlessOverlayChangesDuringRevalidation() {
        val permission = allowed(select(listOf(app())))
        val checked = select(listOf(app(), other(20, 4, display, active = true)), expected = permission)
        assertEquals(permission, allowed(checked)); assertTrue(permission.maskedBounds.isEmpty())
    }
    @Test fun displayFallbackMasksVisibleForeignWindowsAndDetectsScopeChanges() {
        val permission = allowed(select(listOf(app()), sdk = 33))
        val windows = listOf(app(), other(20, 2, VisualRect(0, 1600, 1200, 2400)))
        val result = select(windows, sdk = 33)
        assertEquals(CaptureMode.DISPLAY_API_30_33, allowed(result).mode)
        assertEquals(listOf(VisualRect(0, 1600, 1200, 2400)), allowed(result).maskedBounds)
        assertEquals(CaptureRejection.DISPLAY_OCCLUSION_CHANGED, rejection(select(windows, sdk = 33, expected = permission)))
    }
    @Test fun fallbackDoesNotMaskBackgroundWindowsBehindTarget() {
        val windows = listOf(app(), app(11, foreign, false, false, layer = 0))
        assertTrue(allowed(select(windows, sdk = 33)).maskedBounds.isEmpty())
    }
    @Test fun readinessWaitIsBoundedAndDoesNotRetryScreenshotOrPrivacyFailures() {
        assertEquals(200L, TargetReadinessWait.nextDelayMs(PerceptionFailure.TARGET_NOT_READY, 1000))
        assertEquals(50L, TargetReadinessWait.nextDelayMs(PerceptionFailure.TARGET_NOT_READY, 2950))
        assertNull(TargetReadinessWait.nextDelayMs(PerceptionFailure.TARGET_NOT_READY, 3000))
        assertNull(TargetReadinessWait.nextDelayMs(PerceptionFailure.TARGET_NOT_READY, 3001))
        for (reason in listOf(PerceptionFailure.SAFETY_REJECTED, PerceptionFailure.SCREENSHOT_INTERVAL_TOO_SHORT,
            PerceptionFailure.SCREENSHOT_SECURE_WINDOW, PerceptionFailure.V1_SESSION_ACTIVE))
            assertNull(TargetReadinessWait.nextDelayMs(reason, 1000))
    }
    @Test fun captureModeFollowsSdkGuard() {
        assertNull(CaptureMode.forSdk(26)); assertNull(CaptureMode.forSdk(29))
        assertEquals(CaptureMode.DISPLAY_API_30_33, CaptureMode.forSdk(30))
        assertEquals(CaptureMode.DISPLAY_API_30_33, CaptureMode.forSdk(33))
        assertEquals(CaptureMode.WINDOW_API_34_PLUS, CaptureMode.forSdk(34))
        assertEquals(CaptureMode.WINDOW_API_34_PLUS, CaptureMode.forSdk(36))
    }
    @Test fun windowLocalOcrMapsBackToOriginalScreenWithOffsetAndNormalization() {
        val permission = allowed(select(listOf(app(bounds = VisualRect(100, 200, 1100, 2200)))))
        val geometry = CaptureImageGeometry.forImage(1000, 2000, permission)!!
        assertEquals(900, geometry.processedWidth); assertEquals(1800, geometry.processedHeight)
        val graph = VisualGraphBuilder.build(sequenceOf(OcrLine("Label", VisualRect(90, 180, 450, 360))), geometry)
        assertEquals(VisualRect(200, 400, 600, 600), graph.elements.single().bounds)
        val normalized = graph.elements.single().normalizedBounds
        assertEquals(200f / 1200, normalized.left, 0.00001f)
        assertEquals(400f / 2400, normalized.top, 0.00001f)
    }
    @Test fun imageGeometryMismatchFailsInsteadOfInventingCoordinateTransform() {
        val windowPermission = allowed(select(listOf(app(bounds = VisualRect(100, 200, 1100, 2200)))))
        assertNotNull(CaptureImageGeometry.forImage(1200, 2400, windowPermission))
        assertNull(CaptureImageGeometry.forImage(1199, 2400, windowPermission))
        val displayPermission = allowed(select(listOf(app()), sdk = 33))
        assertNull(CaptureImageGeometry.forImage(600, 1200, displayPermission))
        assertNotNull(CaptureImageGeometry.forImage(1200, 2400, displayPermission))
    }
    @Test fun diagnosticsAppearForFailuresAndSuccessAndStayOutOfGraphJson() {
        val selected = select(listOf(app()))
        var callback: ((VisualPerceptionResult) -> Unit)? = null
        val runtime = VisualPerceptionRuntime().apply { port = object : VisualPerceptionPort {
            override fun captureOnce(targetPackage: String, cb: (VisualPerceptionResult) -> Unit) { callback = cb }
            override fun cancel() = Unit
        } }
        runtime.captureOnce(target)
        val rejected = select(emptyList())
        callback!!(VisualPerceptionResult.Failure(PerceptionFailure.TARGET_NOT_READY, "No target", diagnostics = rejected.diagnostics))
        assertTrue(runtime.describe().contains("rejectionReason=NO_WINDOWS"))
        assertTrue(runtime.describe().contains("requestedPackage=$target"))
        runtime.captureOnce(target)
        val graph = VisualUiGraph(capturedAtEpochMs = 1, targetPackage = target, screenWidth = 1200,
            screenHeight = 2400, processedWidth = 900, processedHeight = 1800, scaleX = .75,
            scaleY = .75, elements = emptyList(), timings = PerceptionTimings())
        callback!!(VisualPerceptionResult.Success(graph, selected.diagnostics))
        assertTrue(runtime.describe().contains("Capture mode: WINDOW_API_34_PLUS"))
        assertTrue(runtime.describe().contains("chosenWindowId=10"))
        assertFalse(graph.compactJson().contains("chosenWindowId"))
        assertEquals(graph, Json.decodeFromString<VisualUiGraph>(graph.compactJson()))
    }
}
