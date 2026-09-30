package com.echoflow.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import com.echoflow.flow.ActionType
import com.echoflow.replay.*
import com.echoflow.safety.*

/** No persistent walker. Current descriptor's bounded path is only a synchronous reacquisition hint. */
internal class ServiceActionExecutor(private val service: AccessibilityService,
    private val sessions: AccessibilitySessionController, private val owner: TargetWindowOwner,
    private val capture: () -> AccessibilitySnapshot?, private val authorized: (String) -> Boolean) : PlatformActionPort {
    override fun dispatchChecked(request: ActionRequest, complete: (ActionDispatchResult) -> Unit) {
        dispatch(request) { accepted ->
            val current = sessions.repository.read().currentSnapshot
            val result = if (accepted) ActionDispatchResult.Accepted else if (current != null &&
                SafetyGate.evaluate(current, request.sessionId, request.packageName, System.currentTimeMillis(), request.terminal) == SafetyDecision.HANDOFF)
                ActionDispatchResult.CredentialBlocked(current) else ActionDispatchResult.Rejected
            complete(result)
        }
    }
    override fun dispatch(request: ActionRequest, complete: (Boolean) -> Unit) {
        if (!authorized(request.token)) { complete(false); return }
        val active = sessions.state() as? AccessibilitySessionState.Active
        if (active?.sessionId != request.sessionId || active.targetPackage != request.packageName) { complete(false); return }
        val original = sessions.repository.read().currentSnapshot
        if (!ActionAuthorization.current(request, active, original, authorized(request.token))) { complete(false); return }
        // Fresh full capture runs the canonical engine and discovers new sensitive state before any action.
        val fresh = capture()
        if (!authorized(request.token) || SafetyGate.evaluate(fresh, active.sessionId, active.targetPackage,
                System.currentTimeMillis(), request.terminal) != SafetyDecision.ALLOW) { complete(false); return }
        if (request.action == ActionType.BACK) { complete(service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)); return }
        if (request.action == ActionType.WAIT) { complete(true); return }
        val selected = request.node ?: run { complete(false); return }
        val selectedCurrent = fresh!!.nodes.singleOrNull { it.childIndexPath == selected.childIndexPath && same(it, selected) }
            ?: run { complete(false); return }
        val current = if (request.action == ActionType.CLICK)
            ClickTransportResolver.target(selectedCurrent,fresh) ?: selectedCurrent else selectedCurrent
        val handles = mutableListOf<AccessibilityNodeInfo>()
        try {
            if (current.childIndexPath != selectedCurrent.childIndexPath) {
                val selectedNode = ServiceNodeReacquisition.acquire(owner,active,selectedCurrent,handles) ?: run { complete(false); return }
                val selectedRead = AndroidSnapshotNode(selectedNode).read(SnapshotLimits()).values.copy(childIndexPath=selectedCurrent.childIndexPath)
                if (!same(selectedRead,selectedCurrent) || !selectedRead.enabled || !selectedRead.visibleToUser ||
                    SnapshotPrivacy.isSensitive(selectedRead.password,selectedRead.inputType)) { complete(false); return }
                handles.asReversed().forEach(TargetWindowOwner::release); handles.clear()
            }
            val node = ServiceNodeReacquisition.acquire(owner, active, current, handles) ?: run { complete(false); return }
            val read = AndroidSnapshotNode(node).read(SnapshotLimits()).values.copy(childIndexPath = current.childIndexPath)
            if (!same(read, current) || read.password || !read.visibleToUser || !read.enabled || !authorized(request.token) ||
                !sessions.isCurrent(active) || SafetyGate.evaluate(fresh, active.sessionId, active.targetPackage,
                    System.currentTimeMillis(), request.terminal) != SafetyDecision.ALLOW) { complete(false); return }
            val action = when (request.action) {
                ActionType.CLICK -> AccessibilityNodeInfo.ACTION_CLICK
                ActionType.LONG_CLICK -> AccessibilityNodeInfo.ACTION_LONG_CLICK
                ActionType.SET_TEXT -> AccessibilityNodeInfo.ACTION_SET_TEXT
                ActionType.IME_ACTION -> if (Build.VERSION.SDK_INT >= 30) AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id else -1
                ActionType.SCROLL_FORWARD -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                ActionType.SCROLL_BACKWARD -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                else -> -1
            }
            if (action in read.supportedActions.orEmpty()) {
                val args = if (request.action == ActionType.SET_TEXT) Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, request.input ?: run { complete(false); return })
                } else null
                if (!dispatchAllowed(request, active, current, selectedCurrent) || !node.refresh()) { complete(false); return }
                val finalRead = AndroidSnapshotNode(node).read(SnapshotLimits()).values.copy(childIndexPath=current.childIndexPath)
                if (!same(finalRead,current) || !finalRead.enabled || !finalRead.visibleToUser ||
                    SnapshotPrivacy.isSensitive(finalRead.password,finalRead.inputType) || action !in finalRead.supportedActions.orEmpty() ||
                    !authorized(request.token) || !sessions.isCurrent(active)) { complete(false); return }
                complete(node.performAction(action, args)); return
            }
            if (request.action !in setOf(ActionType.CLICK, ActionType.LONG_CLICK)) { complete(false); return }
            val b = current.bounds
            if (b.right <= b.left || b.bottom <= b.top) { complete(false); return }
            val path = Path().apply { moveTo((b.left + b.right) / 2f, (b.top + b.bottom) / 2f) }
            val gesture = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0,
                if (request.action == ActionType.LONG_CLICK) 650 else 80)).build()
            if (!dispatchAllowed(request, active, current, selectedCurrent)) { complete(false); return }
            val accepted = service.dispatchGesture(gesture, object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) { complete(authorized(request.token)) }
                override fun onCancelled(gestureDescription: GestureDescription?) { complete(false) }
            }, null)
            if (!accepted) complete(false)
        } catch (_: RuntimeException) { complete(false) }
        finally { handles.asReversed().forEach(TargetWindowOwner::release) }
    }
    private fun dispatchAllowed(request: ActionRequest, active: AccessibilitySessionState.Active, node: UiNodeDescriptor,
        selected: UiNodeDescriptor): Boolean {
        val current = capture()
        return authorized(request.token) && sessions.isCurrent(active) &&
            SafetyGate.evaluate(current, active.sessionId, active.targetPackage, System.currentTimeMillis(), request.terminal) == SafetyDecision.ALLOW &&
            current!!.nodes.singleOrNull { it.childIndexPath == node.childIndexPath && same(it, node) } != null &&
            current.nodes.singleOrNull { it.childIndexPath == selected.childIndexPath && same(it, selected) }?.let { freshSelected ->
                node.childIndexPath == selected.childIndexPath ||
                    ClickTransportResolver.target(freshSelected,current)?.let { same(it,node) && it.childIndexPath == node.childIndexPath } == true
            } == true
    }
    private fun same(a: UiNodeDescriptor, b: UiNodeDescriptor) = ServiceNodeReacquisition.same(a,b)
}
