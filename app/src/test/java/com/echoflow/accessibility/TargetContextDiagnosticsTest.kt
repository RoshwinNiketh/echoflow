package com.echoflow.accessibility

import org.junit.Assert.*
import org.junit.Test

class TargetContextDiagnosticsTest {
    private val target = WindowMetadata(1, WindowKind.APPLICATION, false, false)
    private val ime = WindowMetadata(2, WindowKind.INPUT_METHOD, true, false)
    private val overlay = ime.copy(kind = WindowKind.ACCESSIBILITY_OVERLAY)
    private val app = WindowMetadata(3, WindowKind.APPLICATION, true, true)
    private val targetRoot = ActiveRootMetadata(1, WindowPackage.TARGET)
    private val imeRoot = ActiveRootMetadata(2, WindowPackage.OTHER)
    private fun reason(active: ActiveRootMetadata?, windows: List<WindowMetadata> = emptyList(), cached: Int? = null,
        recovered: ActiveRootMetadata? = null) = TargetWindowPolicy.select(active, windows, cached, recovered)

    @Test fun activeTargetIsCurrentWithSafeOwnership() {
        val d = reason(targetRoot)
        assertEquals(TargetContext.CURRENT, d.context); assertEquals(TargetContextReason.CURRENT_ACTIVE_TARGET_ROOT, d.reason)
        assertEquals(WindowPackage.TARGET, d.activeOwner); assertNull(d.activeWindowKind)
    }
    @Test fun verifiedCacheRecoveryIdentifiesCurrentAndOverlayOrImeKind() {
        for (window in listOf(ime, overlay)) {
            val d = reason(imeRoot, listOf(target, window), 1, targetRoot)
            assertEquals(TargetContext.CURRENT, d.context); assertEquals(TargetContextReason.CURRENT_RECOVERED_CACHED_TARGET, d.reason)
            assertTrue(d.recovered); assertEquals(WindowPackage.OTHER, d.activeOwner); assertEquals(window.kind, d.activeWindowKind)
        }
    }
    @Test fun absentRootAndInvalidIdAreDistinct() {
        assertEquals(TargetContextReason.UNCERTAIN_NO_ACTIVE_ROOT, reason(null).reason)
        assertEquals(TargetContextReason.UNCERTAIN_INVALID_ACTIVE_ROOT_ID, reason(targetRoot.copy(id = -1)).reason)
    }
    @Test fun unknownOwnerAndMissingActiveMetadataAreDistinct() {
        assertEquals(TargetContextReason.UNCERTAIN_UNKNOWN_ACTIVE_OWNER, reason(imeRoot.copy(owner = WindowPackage.UNKNOWN)).reason)
        val absent = reason(imeRoot, listOf(app))
        assertEquals(TargetContextReason.UNCERTAIN_ACTIVE_WINDOW_NOT_LISTED, absent.reason)
        assertNull(absent.activeWindowKind)
    }
    @Test fun activeForeignApplicationDepartureIsUnchanged() {
        val d = reason(ActiveRootMetadata(3, WindowPackage.OTHER), listOf(app))
        assertEquals(TargetContext.DEPARTED, d.context); assertEquals(TargetContextReason.DEPARTED_ACTIVE_FOREIGN_APPLICATION, d.reason)
        assertEquals(WindowKind.APPLICATION, d.activeWindowKind); assertEquals(WindowPackage.OTHER, d.activeOwner)
    }
    @Test fun imeAndAccessibilityOverlayWithoutCacheRemainUncertain() {
        for (window in listOf(ime, overlay)) {
            val d = reason(imeRoot, listOf(target, window))
            assertEquals(TargetContext.UNCERTAIN, d.context)
            assertEquals(TargetContextReason.UNCERTAIN_OVERLAY_OR_IME_WITHOUT_CACHED_TARGET, d.reason)
            assertEquals(window.kind, d.activeWindowKind)
        }
    }
    @Test fun missingOrDuplicateCachedWindowIsDifferentFromMissingCache() {
        assertEquals(TargetContextReason.UNCERTAIN_CACHED_TARGET_WINDOW_NOT_FOUND, reason(imeRoot, listOf(ime), 1).reason)
        assertEquals(TargetContextReason.UNCERTAIN_CACHED_TARGET_WINDOW_NOT_FOUND, reason(imeRoot, listOf(target, target, ime), 1).reason)
    }
    @Test fun recoverableWindowButRootUnavailableIsDistinct() {
        val d = reason(imeRoot, listOf(target, ime), 1)
        assertEquals(TargetContext.UNCERTAIN, d.context)
        assertEquals(TargetContextReason.UNCERTAIN_RECOVERED_ROOT_UNAVAILABLE, d.reason)
    }
    @Test fun recoveredRootWrongOwnerOrIdIsDistinct() {
        for (root in listOf(ActiveRootMetadata(1, WindowPackage.OTHER), ActiveRootMetadata(99, WindowPackage.TARGET)))
            assertEquals(TargetContextReason.UNCERTAIN_RECOVERED_ROOT_NOT_TARGET, reason(imeRoot, listOf(target, ime), 1, root).reason)
    }
    @Test fun inactiveForeignApplicationAndUnclassifiedWindowRemainUncertain() {
        val inactive = app.copy(active = false, focused = false)
        assertEquals(TargetContextReason.UNCERTAIN_NON_FOREGROUND_APPLICATION, reason(ActiveRootMetadata(3, WindowPackage.OTHER), listOf(inactive)).reason)
        assertEquals(TargetContextReason.UNCERTAIN_UNCLASSIFIED_ACTIVE_WINDOW,
            reason(imeRoot, listOf(ime.copy(kind = WindowKind.OTHER))).reason)
    }
    @Test fun tooManyWindowsAndPlatformFailureAreSanitized() {
        val tooMany = TargetWindowPolicy.tooManyWindows(WindowPackage.OTHER)
        val failed = TargetWindowPolicy.platformException()
        assertEquals(TargetContextReason.UNCERTAIN_TOO_MANY_WINDOWS, tooMany.reason)
        assertEquals(TargetContextReason.UNCERTAIN_PLATFORM_EXCEPTION, failed.reason)
        assertEquals(TargetContext.UNCERTAIN, tooMany.context); assertEquals(TargetContext.UNCERTAIN, failed.context)
        assertFalse(failed.toString().contains("Exception:")); assertNull(failed.activeWindowKind)
    }
    @Test fun sanitizedDecisionProjectionExcludesWindowIdAndPackageNames() {
        val diagnostic = TargetContextDiagnostic.from(reason(imeRoot, listOf(target, ime), 1, targetRoot), SnapshotTrigger.WINDOW_STATE_CHANGED)
        assertEquals(WindowKind.INPUT_METHOD, diagnostic.activeWindowKind)
        assertFalse(diagnostic.toString().contains("org.target"))
        assertFalse(diagnostic.toString().contains("windowId"))
        assertFalse(diagnostic.toString().contains("=1"))
        assertEquals(setOf("context", "reason", "activeOwner", "activeWindowKind", "trigger"),
            TargetContextDiagnostic::class.java.declaredFields.filterNot {
                java.lang.reflect.Modifier.isStatic(it.modifiers)
            }.map { it.name }.toSet())
    }
}
