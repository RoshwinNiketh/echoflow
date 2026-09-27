package com.echoflow.accessibility

import java.util.ArrayDeque
import java.util.UUID

/** Capture-scoped port. Only the service's Android adapter may create platform handles. */
internal interface SnapshotNode : AutoCloseable {
    val packageName: String?
    val windowId: Int
    val childCount: Int
    fun read(limits: SnapshotLimits): NodeRead
    fun child(index: Int): SnapshotNode?
}

internal data class NodeRead(val values: UiNodeDescriptor, val textClipped: Boolean = false, val actionsClipped: Boolean = false,
    val inputFocused: Boolean? = null)

/** One canonical walker; no handle leaves capture, and no platform connection is owned here. */
class AccessibilitySnapshotEngine(
    private val sessions: AccessibilitySessionController,
    val limits: SnapshotLimits = SnapshotLimits(),
    private val monotonicMs: () -> Long = { System.nanoTime() / 1_000_000 },
    private val epochMs: () -> Long = System::currentTimeMillis,
) {
    private data class Frame(val handle: SnapshotNode, val id: String, val path: List<Int>, val children: Int, var next: Int = 0)

    @Synchronized
    internal fun capture(
        eventPackage: String?,
        trigger: SnapshotTrigger,
        windowClassName: String? = null,
        expectedSession: AccessibilitySessionState.Active? = null,
        expectedRevision: Long? = null,
        rootProvider: () -> SnapshotNode?,
    ): CaptureResult {
        val session = sessions.state() as? AccessibilitySessionState.Active
            ?: return CaptureResult(CaptureStatus.SESSION_INACTIVE)
        if (expectedSession != null && expectedSession != session) return CaptureResult(CaptureStatus.SESSION_INACTIVE)
        val revision = sessions.revision(session) ?: return CaptureResult(CaptureStatus.SESSION_INACTIVE)
        if (expectedRevision != null && expectedRevision != revision) return CaptureResult(CaptureStatus.SESSION_INACTIVE)
        if (eventPackage != session.targetPackage) return sessions.packageMismatch(session, eventPackage, trigger, epochMs(), revision)
        val start = monotonicMs()
        val timestamp = epochMs()
        val reasons = linkedSetOf<IncompleteReason>()
        val nodes = mutableListOf<UiNodeDescriptor>()
        val inputFocus = linkedMapOf<String, Boolean>()
        val stack = ArrayDeque<Frame>()
        var visited = 0
        var maxDepth = 0
        var childRequests = 0
        var foreground: String? = null

        fun finish(result: CaptureResult): CaptureResult =
            if (sessions.publish(session, result, revision)) result else CaptureResult(CaptureStatus.SESSION_INACTIVE)
        fun expired(): Boolean = (monotonicMs() - start >= limits.maxTraversalMs).also {
            if (it) reasons.add(IncompleteReason.TIME_LIMIT)
        }
        fun release(handle: SnapshotNode) {
            try { handle.close() } catch (_: RuntimeException) { reasons.add(IncompleteReason.NODE_UNAVAILABLE) }
        }
        fun enter(handle: SnapshotNode, path: List<Int>, parentId: String?): Boolean {
            var retained = false
            try {
                if (!sessions.isCurrent(session, revision) || expired()) return false
                visited++
                maxDepth = maxOf(maxDepth, path.size)
                if (handle.packageName != session.targetPackage) {
                    reasons.add(IncompleteReason.FOREIGN_SUBTREE)
                    return false
                }
                val read = handle.read(limits)
                if (expired() || !sessions.isCurrent(session, revision)) return false
                val value = read.values
                if (value.packageName != session.targetPackage) {
                    reasons.add(IncompleteReason.FOREIGN_SUBTREE)
                    return false
                }
                if (read.textClipped || listOf(value.text, value.contentDescription).any { (it?.length ?: 0) > limits.maxTextLength })
                    reasons.add(IncompleteReason.TEXT_LIMIT)
                if (read.actionsClipped || (value.supportedActions?.size ?: 0) > limits.maxActionsPerNode)
                    reasons.add(IncompleteReason.ACTION_LIMIT)
                val id = "n${nodes.size}"
                val node = SnapshotPrivacy.sanitize(value.copy(nodeId = id, parentNodeId = parentId,
                    childIndexPath = path, className = value.className?.take(limits.maxTextLength),
                    viewIdResourceName = value.viewIdResourceName?.take(limits.maxTextLength)), limits)
                nodes.add(node)
                if (!SnapshotPrivacy.isSensitive(node.password, node.inputType)) read.inputFocused?.let { inputFocus[id] = it }
                // Read child count separately: failure should preserve this node and all other branches.
                val children = try { handle.childCount.coerceAtLeast(0) } catch (_: RuntimeException) {
                    reasons.add(IncompleteReason.CHILD_UNAVAILABLE); 0
                }
                if (path.size >= limits.maxDepth) {
                    if (children > 0) reasons.add(IncompleteReason.DEPTH_LIMIT)
                } else {
                    stack.push(Frame(handle, id, path, children))
                    retained = true
                }
                return true
            } catch (_: RuntimeException) {
                reasons.add(IncompleteReason.NODE_UNAVAILABLE)
                return false
            } finally { if (!retained) release(handle) }
        }

        try {
            if (!sessions.isCurrent(session, revision)) return CaptureResult(CaptureStatus.SESSION_INACTIVE)
            val root = rootProvider() ?: return finish(CaptureResult(CaptureStatus.ROOT_UNAVAILABLE))
            // Root package/window reads must also release on failure or rejection.
            var handedToWalker = false
            try {
                if (!sessions.isCurrent(session, revision)) return CaptureResult(CaptureStatus.SESSION_INACTIVE)
                foreground = root.packageName
                if (foreground != session.targetPackage) return sessions.packageMismatch(session, foreground, trigger, timestamp, revision)
                if (root.windowId < 0) return finish(CaptureResult(CaptureStatus.WINDOW_UNAVAILABLE))
                handedToWalker = true
                enter(root, emptyList(), null)
            } finally { if (!handedToWalker) release(root) }

            while (stack.isNotEmpty()) {
                if (!sessions.isCurrent(session, revision)) return CaptureResult(CaptureStatus.SESSION_INACTIVE)
                val frame = stack.peek() ?: break
                if (frame.next >= frame.children) { release(stack.pop().handle); continue }
                if (expired()) break
                if (visited >= limits.maxNodes) { reasons.add(IncompleteReason.NODE_LIMIT); break }
                if (childRequests >= limits.maxChildRequests) { reasons.add(IncompleteReason.CHILD_REQUEST_LIMIT); break }
                val index = frame.next++
                childRequests++
                val child = try { frame.handle.child(index) } catch (_: RuntimeException) { null }
                if (child == null) { reasons.add(IncompleteReason.CHILD_UNAVAILABLE); continue }
                enter(child, frame.path + index, frame.id)
            }
        } catch (_: RuntimeException) {
            // Exception messages can contain application text; never store or log them.
            if (nodes.isEmpty()) return finish(CaptureResult(CaptureStatus.ERROR))
            reasons.add(IncompleteReason.NODE_UNAVAILABLE)
        } finally {
            while (stack.isNotEmpty()) release(stack.pop().handle)
        }
        if (!sessions.isCurrent(session, revision)) return CaptureResult(CaptureStatus.SESSION_INACTIVE)
        if (nodes.isEmpty() && IncompleteReason.TIME_LIMIT !in reasons) return finish(CaptureResult(CaptureStatus.ERROR))
        val (contextualNodes, siblingLimited) = SnapshotPolicies.withSiblingContext(nodes, limits)
        if (siblingLimited) reasons.add(IncompleteReason.SIBLING_LIMIT)
        val pruned = SnapshotPolicies.prune(contextualNodes)
        val windowClass = windowClassName?.take(limits.maxTextLength) ?: contextualNodes.firstOrNull()?.className
        val signature = SnapshotPolicies.signature(session.targetPackage, windowClass, pruned, limits)
        expired()
        val duration = (monotonicMs() - start).coerceAtLeast(0)
        val metrics = SnapshotMetrics(duration, visited, contextualNodes.size, pruned.size, maxDepth,
            true, reasons.isNotEmpty(), frozen(reasons), trigger, timestamp,
            contextualNodes.count { !it.viewIdResourceName.isNullOrBlank() },
            contextualNodes.count { it.visibleToUser && !it.text.isNullOrBlank() },
            contextualNodes.count { it.visibleToUser && !it.contentDescription.isNullOrBlank() },
            contextualNodes.count { it.clickable || it.editable || it.scrollable }, contextualNodes.count { it.editable })
        val snapshot = AccessibilitySnapshot(UUID.randomUUID().toString(), session.sessionId, timestamp,
            session.targetPackage, foreground ?: session.targetPackage, windowClass, trigger,
            contextualNodes, pruned, signature, metrics, java.util.Collections.unmodifiableMap(inputFocus))
        return finish(CaptureResult(if (snapshot.incomplete) CaptureStatus.TRUNCATED else CaptureStatus.SUCCESS, snapshot))
    }
}
