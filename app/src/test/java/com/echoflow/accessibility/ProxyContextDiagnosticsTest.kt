package com.echoflow.accessibility

import org.junit.Assert.*
import org.junit.Test

class ProxyContextDiagnosticsTest {
    private class Harness {
        val clock = ProxyClock()
        val active = AccessibilitySessionState.Active("session", "org.target", 0)
        var snapshot: AccessibilitySnapshot? = proxySnapshot()
        var attached = false
        var dispatchCount = 0
        var callback: ((Boolean) -> Unit)? = null
        val port = object : OverlayProxyPort {
            override fun supported() = true
            override fun observation() = active
            override fun reserveRecorder() = true
            override fun releaseRecorder() {}
            override fun evidence(session: AccessibilitySessionState.Active) = ProxyTargetEvidence(TargetContext.CURRENT, snapshot)
            override fun addOverlay() { attached = true }
            override fun overlayAbsent() = !attached
            override fun removeOverlay(): Boolean { attached = false; return true }
            override fun emergencyCleanup() { attached = false }
            override fun safePoint(x: Float, y: Float) = true
            override fun prepareTap(x: Float, y: Float) = ProxyGesture { done -> dispatchCount++; callback = done; true }
            override fun requestCapture(session: AccessibilitySessionState.Active) {}
        }
        val proxy = OverlayTapProxy(port, clock, { clock.time }, 8f, {})
        fun ready() { proxy.arm(); clock.advance(400) }
        fun settle() {
            ready(); proxy.touch(ProxyTouch.DOWN, 25f, 30f, 400, 1, 1)
            clock.advance(460); proxy.touch(ProxyTouch.UP, 25f, 30f, 460, 1, 1)
            assertFalse(attached)
        }
        fun diagnostic(context: TargetContext, reason: TargetContextReason, trigger: SnapshotTrigger = SnapshotTrigger.WINDOW_STATE_CHANGED,
            owner: WindowPackage = WindowPackage.OTHER, kind: WindowKind? = WindowKind.APPLICATION) =
            TargetContextDiagnostic(context, reason, owner, kind, trigger)
    }
    @Test fun contextLossIsAttributedToEveryRequestedProxyPhase() {
        for (phase in ProxyContextPhase.entries) {
            val h = Harness()
            when (phase) {
                ProxyContextPhase.WAITING_FOR_TARGET -> { h.snapshot = null; h.proxy.arm() }
                ProxyContextPhase.WAITING_FOR_TARGET_STABILITY -> h.proxy.arm()
                ProxyContextPhase.ARMED -> h.ready()
                ProxyContextPhase.WAITING_FOR_DISPATCH_SETTLE -> h.settle()
                ProxyContextPhase.DISPATCHING -> { h.settle(); h.clock.advance(540) }
                ProxyContextPhase.WAITING_AFTER -> { h.settle(); h.clock.advance(540); h.callback!!(true) }
            }
            h.proxy.recordContext(h.diagnostic(TargetContext.UNCERTAIN, TargetContextReason.UNCERTAIN_ACTIVE_WINDOW_NOT_LISTED))
            assertEquals(phase, h.proxy.view().lastContext!!.phase)
            assertEquals(1L, h.proxy.view().contextLossByPhase.getValue(phase))
            assertEquals(1L, h.proxy.view().contextLossByPhase.values.sum())
            assertEquals(TargetContext.UNCERTAIN, h.proxy.view().lastContext!!.context)
            h.proxy.stop()
        }
    }
    @Test fun lossNotificationIsRecordedBeforeExistingTerminalTransition() {
        val h = Harness(); h.ready()
        val detail = h.diagnostic(TargetContext.DEPARTED, TargetContextReason.DEPARTED_ACTIVE_FOREIGN_APPLICATION)
        h.proxy.contextChanged(TargetContext.DEPARTED, detail)
        assertEquals(ProxyStatus.CONTEXT_LOST, h.proxy.view().status)
        assertEquals(ProxyContextPhase.ARMED, h.proxy.view().lastContext!!.phase)
        assertEquals(detail.reason, h.proxy.view().lastContext!!.reason)
        assertEquals(1L, h.proxy.view().counters.getValue(ProxyCounter.CONTEXT_DEPARTED_APPLICATION))
        assertFalse(h.attached); assertEquals(0, h.dispatchCount)
    }
    @Test fun uncertainOverlayNotificationStillUsesExistingRecoveryAndKeepsReason() {
        val h = Harness(); h.ready()
        h.proxy.contextChanged(TargetContext.UNCERTAIN,
            h.diagnostic(TargetContext.UNCERTAIN, TargetContextReason.UNCERTAIN_OVERLAY_OR_IME_WITHOUT_CACHED_TARGET,
                SnapshotTrigger.WINDOW_CONTENT_CHANGED, WindowPackage.OTHER, WindowKind.ACCESSIBILITY_OVERLAY))
        assertEquals(ProxyStatus.WAITING_FOR_TARGET, h.proxy.view().status)
        assertFalse(h.attached); assertEquals(ProxyContextPhase.ARMED, h.proxy.view().lastContext!!.phase)
        assertEquals(1L, h.proxy.view().counters.getValue(ProxyCounter.CONTEXT_UNCERTAIN_OVERLAY_RECOVERY_FAILED))
        assertEquals(SnapshotTrigger.WINDOW_CONTENT_CHANGED, h.proxy.view().lastContext!!.trigger)
        assertEquals(WindowKind.ACCESSIBILITY_OVERLAY, h.proxy.view().lastContext!!.activeWindowKind)
    }
    @Test fun currentReasonsAndNoRootReceiveFixedCounters() {
        val h = Harness(); h.ready()
        for (reason in listOf(TargetContextReason.CURRENT_ACTIVE_TARGET_ROOT, TargetContextReason.CURRENT_RECOVERED_CACHED_TARGET))
            h.proxy.recordContext(h.diagnostic(TargetContext.CURRENT, reason))
        h.proxy.recordContext(h.diagnostic(TargetContext.UNCERTAIN, TargetContextReason.UNCERTAIN_NO_ACTIVE_ROOT))
        assertEquals(1L, h.proxy.view().counters.getValue(ProxyCounter.CONTEXT_CURRENT_ACTIVE_TARGET))
        assertEquals(1L, h.proxy.view().counters.getValue(ProxyCounter.CONTEXT_CURRENT_RECOVERED))
        assertEquals(1L, h.proxy.view().counters.getValue(ProxyCounter.CONTEXT_UNCERTAIN_NO_ROOT))
    }
    @Test fun allRequestedTriggerCategoriesStayFixedEnums() {
        val h = Harness(); h.ready()
        for (trigger in listOf(SnapshotTrigger.WINDOW_STATE_CHANGED, SnapshotTrigger.WINDOW_CONTENT_CHANGED,
            SnapshotTrigger.VIEW_CLICKED, SnapshotTrigger.VIEW_TEXT_CHANGED, SnapshotTrigger.VIEW_SCROLLED,
            SnapshotTrigger.VIEW_FOCUSED, SnapshotTrigger.VIEW_SELECTED, SnapshotTrigger.MANUAL_REQUEST, SnapshotTrigger.UNKNOWN)) {
            h.proxy.recordContext(h.diagnostic(TargetContext.CURRENT, TargetContextReason.CURRENT_ACTIVE_TARGET_ROOT, trigger))
            assertEquals(trigger, h.proxy.view().lastContext!!.trigger)
        }
    }
    @Test fun lastContextIsSafeAndCannotExposeIdsPackagesOrContent() {
        val h = Harness(); h.ready()
        h.proxy.recordContext(h.diagnostic(TargetContext.DEPARTED, TargetContextReason.DEPARTED_ACTIVE_FOREIGN_APPLICATION))
        val rendered = h.proxy.view().display() + h.proxy.view().lastContext.toString()
        for (secret in listOf("org.foreign", "org.target", "windowId", "PRIVATE_INPUT", "PRIVATE_DESCRIPTION", "NodeBounds", "RuntimeException"))
            assertFalse(secret, rendered.contains(secret))
        assertTrue(rendered.contains("phase=ARMED")); assertTrue(rendered.contains("activeOwner=OTHER"))
        assertTrue(rendered.contains("activeWindowKind=APPLICATION")); assertTrue(rendered.contains("trigger=WINDOW_STATE_CHANGED"))
        assertEquals(setOf("phase", "context", "reason", "activeOwner", "activeWindowKind", "trigger"),
            ProxyContextObservation::class.java.declaredFields.map { it.name }.toSet())
    }
    @Test fun missingWindowKindRendersOnlyNotFoundCategory() {
        val h = Harness(); h.ready()
        h.proxy.recordContext(h.diagnostic(TargetContext.UNCERTAIN, TargetContextReason.UNCERTAIN_ACTIVE_WINDOW_NOT_LISTED,
            kind = null))
        assertTrue(h.proxy.view().display().contains("activeWindowKind=NOT_FOUND"))
    }
    @Test fun startResetsPreviousFixedContextDiagnostics() {
        val h = Harness(); h.ready()
        h.proxy.recordContext(h.diagnostic(TargetContext.DEPARTED, TargetContextReason.DEPARTED_ACTIVE_FOREIGN_APPLICATION))
        h.proxy.stop(); h.snapshot = null; h.proxy.arm()
        assertNull(h.proxy.view().lastContext)
        assertEquals(0L, h.proxy.view().counters.getValue(ProxyCounter.CONTEXT_DEPARTED_APPLICATION))
        assertEquals(0L, h.proxy.view().contextLossByPhase.values.sum())
    }
    @Test fun idleProxyIgnoresContextAndKeepsNoHistory() {
        val h = Harness()
        h.proxy.recordContext(h.diagnostic(TargetContext.DEPARTED, TargetContextReason.DEPARTED_ACTIVE_FOREIGN_APPLICATION))
        assertNull(h.proxy.view().lastContext)
        assertFalse(h.proxy.view().counters.values.any { it > 0 })
        assertFalse(OverlayTapProxy::class.java.declaredFields.any { List::class.java.isAssignableFrom(it.type) })
    }
}
