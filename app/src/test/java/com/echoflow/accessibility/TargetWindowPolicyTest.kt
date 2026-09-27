package com.echoflow.accessibility

import com.echoflow.recording.TeachingSourcePolicy
import org.junit.Assert.*
import org.junit.Test

class TargetWindowPolicyTest {
    private val target = WindowMetadata(1, WindowKind.APPLICATION, true, true)
    private val ime = WindowMetadata(2, WindowKind.INPUT_METHOD, true, false)
    private val other = WindowMetadata(3, WindowKind.APPLICATION, true, true)
    private val activeTarget = ActiveRootMetadata(1, WindowPackage.TARGET)
    private val activeIme = ActiveRootMetadata(2, WindowPackage.OTHER)
    private val activeOther = ActiveRootMetadata(3, WindowPackage.OTHER)

    @Test fun activeTargetRootPreferred() {
        assertEquals(TargetWindowDecision(TargetContext.CURRENT, 1, activeOwner = WindowPackage.TARGET), TargetWindowPolicy.select(activeTarget, listOf(target)))
    }
    @Test fun backgroundOtherApplicationCannotOverrideActiveTarget() {
        assertEquals(TargetContext.CURRENT, TargetWindowPolicy.select(activeTarget,
            listOf(target, other.copy(active = false, focused = false))).context)
    }
    @Test fun unrelatedApplicationFlagsCannotOverrideAuthoritativeTargetRoot() {
        assertEquals(TargetContext.CURRENT, TargetWindowPolicy.select(activeTarget, listOf(other)).context)
    }
    @Test fun activeTargetDoesNotRequireWindowEnumeration() {
        assertEquals(TargetContext.CURRENT, TargetWindowPolicy.select(activeTarget, emptyList()).context)
    }
    @Test fun unrelatedInvalidOrDuplicateMetadataCannotOverrideActiveTarget() {
        assertEquals(TargetContext.CURRENT, TargetWindowPolicy.select(activeTarget, listOf(other, other, target.copy(id = -1))).context)
    }
    @Test fun activeForeignApplicationConfirmsDeparture() {
        assertEquals(TargetContext.DEPARTED, TargetWindowPolicy.select(activeOther, listOf(target, other)).context)
    }
    @Test fun echoFlowForegroundUsesSameForeignApplicationRule() {
        val echoFlow = ActiveRootMetadata(3, WindowPackage.OTHER)
        assertEquals(TargetContext.DEPARTED, TargetWindowPolicy.select(echoFlow, listOf(other)).context)
    }
    @Test fun imeRecoversOnlyVerifiedCachedWindowEvenIfFocusFlagsHaveMoved() {
        val windows = listOf(target.copy(active = false, focused = false), ime, other)
        assertEquals(1, TargetWindowPolicy.recoveryWindowId(activeIme, windows, 1))
        assertEquals(TargetWindowDecision(TargetContext.CURRENT, 1, true, activeOwner = WindowPackage.OTHER, activeWindowKind = WindowKind.INPUT_METHOD), TargetWindowPolicy.select(activeIme, windows, 1, activeTarget))
    }
    @Test fun accessibilityOverlayCanRecoverCachedTarget() {
        assertEquals(TargetContext.CURRENT, TargetWindowPolicy.select(activeIme,
            listOf(target, ime.copy(kind = WindowKind.ACCESSIBILITY_OVERLAY)), 1, activeTarget).context)
    }
    @Test fun cachedRootPackageMismatchIsUncertainNotDeparture() {
        assertEquals(TargetContext.UNCERTAIN, TargetWindowPolicy.select(activeIme,
            listOf(target, ime), 1, ActiveRootMetadata(1, WindowPackage.OTHER)).context)
    }
    @Test fun missingCachedRootIsUncertain() {
        assertEquals(TargetContext.UNCERTAIN, TargetWindowPolicy.select(activeIme, listOf(target, ime), 1).context)
    }
    @Test fun missingCacheCannotSearchOtherApplicationRoots() {
        assertNull(TargetWindowPolicy.recoveryWindowId(activeIme, listOf(target, ime, other), null))
        assertEquals(TargetContext.UNCERTAIN, TargetWindowPolicy.select(activeIme, listOf(target, ime, other)).context)
    }
    @Test fun cachedIdAbsentFromWindowsCannotRecover() {
        assertNull(TargetWindowPolicy.recoveryWindowId(activeIme, listOf(ime, other), 1))
    }
    @Test fun recoveredRootMustHaveExactlyTheCachedId() {
        assertEquals(TargetContext.UNCERTAIN, TargetWindowPolicy.select(activeIme,
            listOf(target, ime), 1, ActiveRootMetadata(99, WindowPackage.TARGET)).context)
    }
    @Test fun foreignApplicationCannotRecoverABackgroundTarget() {
        assertNull(TargetWindowPolicy.recoveryWindowId(activeOther, listOf(target, other), 1))
        assertEquals(TargetContext.DEPARTED, TargetWindowPolicy.select(activeOther, listOf(target, other), 1, activeTarget).context)
    }
    @Test fun unknownInconsistentOrMissingForegroundMetadataIsUncertain() {
        assertEquals(TargetContext.UNCERTAIN, TargetWindowPolicy.select(null, listOf(target, other)).context)
        assertEquals(TargetContext.UNCERTAIN, TargetWindowPolicy.select(activeOther, listOf(other, other)).context)
        assertEquals(TargetContext.UNCERTAIN, TargetWindowPolicy.select(activeOther, listOf(other.copy(active = false, focused = false))).context)
        assertEquals(TargetContext.UNCERTAIN, TargetWindowPolicy.select(ActiveRootMetadata(3, WindowPackage.UNKNOWN), listOf(other)).context)
    }
    @Test fun unclassifiedSystemWindowFailsClosed() {
        assertNull(TargetWindowPolicy.recoveryWindowId(activeIme, listOf(target, ime.copy(kind = WindowKind.OTHER)), 1))
    }
    @Test fun recoveryPlanNeverIncludesUnrelatedRoots() {
        val windows = listOf(target, ime, other, other.copy(id = 4), other.copy(id = 5))
        val requestedRoots = listOfNotNull(TargetWindowPolicy.recoveryWindowId(activeIme, windows, 1))
        assertEquals(listOf(1), requestedRoots)
        assertNull(TargetWindowPolicy.recoveryWindowId(activeTarget, windows, 1))
    }
    @Test fun duplicateCachedIdsFailClosed() {
        assertNull(TargetWindowPolicy.recoveryWindowId(activeIme, listOf(target, target, ime), 1))
    }
    @Test fun cacheIsBoundToObservationAndPackageAndRejectsForeignOwnership() {
        val cache = VerifiedTargetWindowCache(); cache.bind("session1", "org.target")
        cache.remember(1, "org.other"); assertNull(cache.windowId)
        cache.remember(1, "org.target"); assertEquals(1, cache.windowId)
        cache.bind("session1", "org.target"); assertEquals(1, cache.windowId)
        cache.bind("session2", "org.target"); assertNull(cache.windowId)
        cache.remember(2, "org.target"); cache.bind("session2", "org.new"); assertNull(cache.windowId)
    }
    @Test fun stopClearsCacheAndInvalidIdsCannotBeRemembered() {
        val cache = VerifiedTargetWindowCache(); cache.bind("session", "org.target")
        cache.remember(-1, "org.target"); assertNull(cache.windowId)
        cache.remember(1, "org.target"); cache.bind(null, null); assertNull(cache.windowId)
        cache.remember(1, "org.target"); assertNull(cache.windowId)
    }
    @Test fun foreignSourcesNeverPassInspectionGateForAnyTrigger() {
        for (trigger in SnapshotTrigger.entries) {
            assertFalse(TeachingSourcePolicy.shouldInspect("org.target", "org.foreign", trigger, false))
            assertFalse(TeachingSourcePolicy.shouldInspect("org.target", null, trigger, false))
        }
    }
    @Test fun onlyTargetSemanticSignalsPassSourceGate() {
        for (trigger in listOf(SnapshotTrigger.VIEW_CLICKED, SnapshotTrigger.VIEW_TEXT_CHANGED,
            SnapshotTrigger.VIEW_SCROLLED, SnapshotTrigger.VIEW_FOCUSED, SnapshotTrigger.VIEW_SELECTED)) {
            assertTrue(TeachingSourcePolicy.shouldInspect("org.target", "org.target", trigger, false))
            assertFalse(TeachingSourcePolicy.shouldInspect("org.target", "org.target", trigger, true))
        }
        assertFalse(TeachingSourcePolicy.shouldInspect("org.target", "org.target", SnapshotTrigger.WINDOW_CONTENT_CHANGED, false))
    }
}
