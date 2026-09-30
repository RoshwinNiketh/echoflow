package com.echoflow.accessibility

import java.util.Collections

/** Local transient observations, deliberately not an AI or persistence schema. */
data class SnapshotLimits(
    val maxNodes: Int = 2_000,
    val maxDepth: Int = 24,
    val maxTraversalMs: Long = 500,
    val maxTextLength: Int = 160,
    val maxSiblingTexts: Int = 4,
    val maxChildRequests: Int = 4_000,
    val maxActionsPerNode: Int = 32,
    val maxSignatureAnchors: Int = 64,
    val maxSignatureLabelLength: Int = 48,
) {
    init {
        require(maxNodes in 1..5_000 && maxDepth in 0..64 && maxTraversalMs in 1..1_000)
        require(maxTextLength in 1..1_024 && maxSiblingTexts in 0..16)
        require(maxChildRequests in 1..10_000 && maxActionsPerNode in 1..128)
        require(maxSignatureAnchors in 1..256 && maxSignatureLabelLength in 1..maxTextLength)
    }
}

enum class SnapshotTrigger {
    WINDOW_STATE_CHANGED, WINDOW_CONTENT_CHANGED, VIEW_CLICKED, VIEW_TEXT_CHANGED,
    VIEW_SCROLLED, VIEW_FOCUSED, VIEW_SELECTED, MANUAL_REQUEST, UNKNOWN,
}

enum class CaptureStatus {
    SUCCESS, SESSION_INACTIVE, PACKAGE_MISMATCH, ROOT_UNAVAILABLE,
    WINDOW_UNAVAILABLE, TRUNCATED, ERROR,
}

enum class IncompleteReason {
    NODE_LIMIT, DEPTH_LIMIT, TIME_LIMIT, CHILD_REQUEST_LIMIT, TEXT_LIMIT,
    SIBLING_LIMIT, ACTION_LIMIT, CHILD_UNAVAILABLE, NODE_UNAVAILABLE, FOREIGN_SUBTREE, METADATA_LIMIT;

    /** Bounded text/context enrichment loss is non-fatal; structural/unknown coverage loss stays closed. */
    val isAutomationFatal: Boolean get() = this != TEXT_LIMIT && this != SIBLING_LIMIT
}

data class SnapshotMetrics(
    val traversalDurationMs: Long,
    val visitedNodeCount: Int,
    val normalizedCount: Int,
    val prunedCount: Int,
    val maxDepthReached: Int,
    val rootAvailable: Boolean,
    val truncated: Boolean,
    val incompleteReasons: List<IncompleteReason>,
    val trigger: SnapshotTrigger,
    val capturedAtEpochMs: Long,
    val nodesWithResourceIds: Int,
    val nodesWithVisibleText: Int,
    val nodesWithContentDescriptions: Int,
    val actionableNodes: Int,
    val editableNodes: Int,
) {
    /** Fraction removed from normalized nodes, not a measure of UI coverage. */
    val pruningRatio: Double get() = if (normalizedCount == 0) 0.0 else
        1.0 - prunedCount.toDouble() / normalizedCount
}

class AccessibilitySnapshot internal constructor(
    val snapshotId: String,
    val sessionId: String,
    val capturedAtEpochMs: Long,
    val targetPackage: String,
    val foregroundPackage: String,
    val windowClassName: String?,
    val trigger: SnapshotTrigger,
    val nodes: List<UiNodeDescriptor>,
    val prunedNodes: List<UiNodeDescriptor>,
    val screenSignature: ScreenSignature,
    val metrics: SnapshotMetrics,
) {
    val incomplete: Boolean get() = metrics.incompleteReasons.any { it.isAutomationFatal } ||
        (metrics.truncated && metrics.incompleteReasons.isEmpty())
}

data class PackageTransition(
    val sessionId: String,
    val expectedTargetPackage: String,
    val observedPackage: String?,
    val timestampEpochMs: Long,
    val trigger: SnapshotTrigger,
)

data class CaptureResult(
    val status: CaptureStatus,
    val snapshot: AccessibilitySnapshot? = null,
    val packageTransition: PackageTransition? = null,
)

internal fun <T> frozen(values: Collection<T>): List<T> =
    Collections.unmodifiableList(ArrayList(values))
