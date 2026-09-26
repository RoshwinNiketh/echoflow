package com.echoflow.accessibility

import com.echoflow.recording.TeachingSourcePolicy
import org.junit.Assert.*
import org.junit.Test

class TargetWindowPolicyTest {
    private val target = WindowMetadata(1, WindowKind.APPLICATION, true, true, WindowPackage.TARGET)
    private val ime = WindowMetadata(2, WindowKind.INPUT_METHOD, true, false)
    private val overlay = WindowMetadata(3, WindowKind.ACCESSIBILITY_OVERLAY, true, false)
    private val foreign = WindowMetadata(4, WindowKind.APPLICATION, true, true, WindowPackage.OTHER)

    @Test fun activeTargetRootPreferred() {
        assertEquals(TargetWindowDecision(TargetContext.CURRENT, 1), TargetWindowPolicy.select(1, listOf(target)))
    }
    @Test fun backgroundForeignWindowsDoNotDisplaceTarget() {
        assertEquals(TargetContext.CURRENT, TargetWindowPolicy.select(1,
            listOf(target, foreign.copy(active = false, focused = false))).context)
    }
    @Test fun targetBehindImeCanBeRecoveredWhenItRetainsApplicationFocus() {
        assertEquals(TargetWindowDecision(TargetContext.CURRENT, 1, true),
            TargetWindowPolicy.select(null, listOf(target.copy(active = false), ime)))
    }
    @Test fun accessibilityOverlayWithFocusedTargetIsRecoverable() {
        assertEquals(TargetWindowDecision(TargetContext.CURRENT, 1, true),
            TargetWindowPolicy.select(null, listOf(target.copy(active = false), overlay)))
    }
    @Test fun actualForeignApplicationIncludingEchoFlowConfirmsDeparture() {
        assertEquals(TargetContext.DEPARTED, TargetWindowPolicy.select(null,
            listOf(target.copy(active = false, focused = false), foreign)).context)
    }
    @Test fun foreignForegroundCannotBeHiddenByAnIme() {
        assertEquals(TargetContext.DEPARTED, TargetWindowPolicy.select(null,
            listOf(target.copy(active = false, focused = false), foreign.copy(active = false), ime)).context)
    }
    @Test fun noRootNoMetadataFailsClosed() {
        assertEquals(TargetContext.UNCERTAIN, TargetWindowPolicy.select(null, emptyList()).context)
    }
    @Test fun incompleteOrOverLimitWindowEnumerationFailsClosed() {
        assertEquals(TargetContext.UNCERTAIN, TargetWindowPolicy.select(1, listOf(target), false).context)
    }
    @Test fun rootPackageAloneCannotOverrideForeignApplicationMetadata() {
        assertEquals(TargetContext.DEPARTED, TargetWindowPolicy.select(1, listOf(foreign)).context)
    }
    @Test fun unknownApplicationIdentityFailsClosed() {
        assertEquals(TargetContext.UNCERTAIN, TargetWindowPolicy.select(null,
            listOf(target.copy(owner = WindowPackage.UNKNOWN), ime)).context)
    }
    @Test fun unfocusedBackgroundTargetIsNotRecoveredUnderIme() {
        assertEquals(TargetContext.UNCERTAIN, TargetWindowPolicy.select(null,
            listOf(target.copy(active = false, focused = false), ime)).context)
    }
    @Test fun ambiguousMultipleApplicationWindowsFailClosed() {
        assertEquals(TargetContext.UNCERTAIN, TargetWindowPolicy.select(1,
            listOf(target, target.copy(id = 5))).context)
    }
    @Test fun unclassifiedSystemOverlayFailsClosed() {
        assertEquals(TargetContext.UNCERTAIN, TargetWindowPolicy.select(null,
            listOf(target.copy(active = false), ime.copy(kind = WindowKind.OTHER))).context)
    }
    @Test fun targetReturnRecoversWithoutAnyPackageAllowlist() {
        assertEquals(TargetContext.DEPARTED, TargetWindowPolicy.select(null, listOf(foreign)).context)
        assertEquals(TargetContext.CURRENT, TargetWindowPolicy.select(1, listOf(target)).context)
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
    @Test fun invalidAndRepeatedWindowIdsFailClosed() {
        assertEquals(TargetContext.UNCERTAIN, TargetWindowPolicy.select(-1, listOf(target.copy(id = -1))).context)
        assertEquals(TargetContext.UNCERTAIN, TargetWindowPolicy.select(1, listOf(target, target)).context)
    }

}
