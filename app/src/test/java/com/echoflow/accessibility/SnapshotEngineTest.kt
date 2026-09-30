package com.echoflow.accessibility

import org.junit.Assert.*
import org.junit.Test

class SnapshotEngineTest {
    private val pkg = "org.example.target"
    private val limits = SnapshotLimits()

    private fun node(id: String = "n", text: String? = null, clickable: Boolean = false,
                     parent: String? = null, password: Boolean = false, inputType: Int? = null,
                     resource: String? = null, visible: Boolean = true, index: Int = 0) = UiNodeDescriptor(
        id, pkg, "View", resource, text, null, NodeBounds(0, 0, 10, 10), clickable,
        true, false, false, password, visible, listOf(index), inputType,
        parentNodeId = parent, supportedActions = listOf(16))

    private class FakeNode(val values: UiNodeDescriptor, val children: List<FakeNode?> = emptyList(),
                           val beforeRead: () -> Unit = {}) : SnapshotNode {
        var closed = 0
        var readCount = 0
        var unavailableWindow = false
        var countOverride: Int? = null
        override val packageName get() = values.packageName
        override val windowId get() = if (unavailableWindow) -1 else 1
        override val childCount get() = countOverride ?: children.size
        override fun read(limits: SnapshotLimits): NodeRead { readCount++; beforeRead(); return NodeRead(values) }
        override fun child(index: Int): SnapshotNode? = children.getOrNull(index)
        override fun close() { closed++ }
    }

    private fun session() = AccessibilitySessionController().also { it.start(pkg, 1) }
    private fun capture(root: FakeNode, limits: SnapshotLimits = this.limits): CaptureResult =
        AccessibilitySnapshotEngine(session(), limits, { 0L }, { 123L })
            .capture(pkg, SnapshotTrigger.MANUAL_REQUEST) { root }

    @Test fun pruningKeepsActionableNodes() {
        val nodes = listOf(node("click", clickable = true), node("edit").copy(editable = true), node("scroll").copy(scrollable = true))
        assertEquals(nodes, SnapshotPolicies.prune(nodes))
    }
    @Test fun pruningKeepsMeaningfulLabels() {
        val nodes = listOf(node(text = "Menu"), node("desc").copy(contentDescription = "More"))
        assertEquals(nodes, SnapshotPolicies.prune(nodes))
    }
    @Test fun pruningRemovesEmptyDecorations() { assertTrue(SnapshotPolicies.prune(listOf(node())).isEmpty()) }
    @Test fun pruningPreservesStructuralAncestors() {
        val nodes = listOf(node("parent", visible = false), node("child", "Menu", parent = "parent"), node("decoration"))
        assertEquals(listOf("parent", "child"), SnapshotPolicies.prune(nodes).map { it.nodeId })
    }
    @Test fun pruningIsDeterministicAndDoesNotMutateInput() {
        val nodes = mutableListOf(node("a"), node("b", "Text"))
        assertEquals(SnapshotPolicies.prune(nodes), SnapshotPolicies.prune(nodes))
        assertEquals(2, nodes.size)
    }
    @Test fun signatureIndependentOfTraversalOrder() {
        val nodes = listOf(node("b", "Search", resource = "b"), node("a", "Menu", resource = "a"))
        assertEquals(SnapshotPolicies.signature(pkg, "Window", nodes, limits),
            SnapshotPolicies.signature(pkg, "Window", nodes.reversed(), limits))
    }
    @Test fun signatureDeduplicatesAnchors() {
        val signature = SnapshotPolicies.signature(pkg, null, listOf(node("a", "Menu", resource = "id"), node("b", "Menu", resource = "id")), limits)
        assertEquals(listOf("id"), signature.anchorViewIds)
        assertEquals(listOf("Menu"), signature.anchorLabels)
    }
    @Test fun signatureFingerprintDetectsChangedAnchorsWithoutShowingLabels() {
        val a = SnapshotPolicies.signature(pkg, null, listOf(node(text = "Menu")), limits)
        val b = SnapshotPolicies.signature(pkg, null, listOf(node(text = "Search")), limits)
        assertEquals(64, SnapshotPolicies.signatureFingerprint(a).length)
        assertNotEquals(SnapshotPolicies.signatureFingerprint(a), SnapshotPolicies.signatureFingerprint(b))
        assertEquals(SnapshotPolicies.signatureFingerprint(a), SnapshotPolicies.signatureFingerprint(a))
    }
    @Test fun signatureExcludesDynamicAndEditableLabels() {
        val nodes = listOf(node("a", "12:45 PM"), node("b", "12345 items"), node("c", "1234"),
            node("d", "Query").copy(editable = true), node("e", "x".repeat(49)), node("f", "Menu"))
        assertEquals(listOf("Menu"), SnapshotPolicies.signature(pkg, null, nodes, limits).anchorLabels)
    }
    @Test fun passwordFlagRedactsTextAndDescription() {
        val result = SnapshotPrivacy.sanitize(node(text = "secret", password = true).copy(contentDescription = "secret"), limits)
        assertNull(result.text); assertNull(result.contentDescription); assertTrue(result.password)
    }
    @Test fun passwordInputVariationsRedact() {
        for (type in listOf(0x81, 0x91, 0xE1, 0x12)) {
            val result = SnapshotPrivacy.sanitize(node(text = "secret", inputType = type), limits)
            assertNull(result.text); assertTrue(result.password)
        }
    }
    @Test fun ordinaryTextRemainsLocallyAvailable() {
        assertEquals("Menu", SnapshotPrivacy.sanitize(node(text = "Menu", inputType = 1), limits).text)
    }
    @Test fun siblingTextIsRedactedBoundedAndDeduplicated() {
        val nodes = listOf(node("p"), node("secret", "secret", parent = "p", password = true),
            node("label", "Item", parent = "p"), node("duplicate", "Item", parent = "p"), node("button", parent = "p"))
        val contextual = SnapshotPolicies.withSiblingContext(nodes, limits).first
        assertEquals(listOf("Item"), contextual.last().siblingTexts)
        assertFalse(contextual.any { "secret" in it.siblingTexts })
    }
    @Test fun siblingLimitReportsBoundedContextLoss() {
        val root = FakeNode(node(), listOf(FakeNode(node(text = "One")), FakeNode(node(text = "Two")), FakeNode(node(text = "Three"))))
        val result = capture(root, limits.copy(maxSiblingTexts = 1))
        assertEquals(CaptureStatus.TRUNCATED, result.status)
        assertTrue(IncompleteReason.SIBLING_LIMIT in result.snapshot!!.metrics.incompleteReasons)
        assertFalse(result.snapshot!!.incomplete)
    }
    @Test fun traversalIdsUniqueAndParentsLocal() {
        val root = FakeNode(node(), listOf(FakeNode(node(text = "A")), FakeNode(node(text = "B"))))
        val nodes = capture(root).snapshot!!.nodes
        assertEquals(listOf("n0", "n1", "n2"), nodes.map { it.nodeId })
        assertNull(nodes[0].parentNodeId)
        assertEquals("n0", nodes[2].parentNodeId)
        assertEquals(listOf(1), nodes[2].childIndexPath)
        assertEquals(1, root.closed)
        assertTrue(root.children.all { it!!.closed == 1 })
    }
    @Test fun nodeLimitProducesPartialSnapshot() {
        val root = FakeNode(node(), listOf(FakeNode(node(text = "A")), FakeNode(node(text = "B"))))
        val result = capture(root, limits.copy(maxNodes = 2))
        assertEquals(CaptureStatus.TRUNCATED, result.status)
        assertEquals(2, result.snapshot!!.nodes.size)
        assertTrue(IncompleteReason.NODE_LIMIT in result.snapshot!!.metrics.incompleteReasons)
        assertEquals(0, root.children[1]!!.readCount)
    }
    @Test fun depthLimitClosesUnwalkedParent() {
        val root = FakeNode(node(text = "Root"), listOf(FakeNode(node(text = "Child"))))
        val result = capture(root, limits.copy(maxDepth = 0))
        assertTrue(IncompleteReason.DEPTH_LIMIT in result.snapshot!!.metrics.incompleteReasons)
        assertEquals(1, root.closed); assertEquals(0, root.children[0]!!.readCount)
    }
    @Test fun childRequestLimitBoundsMissingChildren() {
        val root = FakeNode(node(text = "Root")).also { it.countOverride = Int.MAX_VALUE }
        val result = capture(root, limits.copy(maxChildRequests = 3))
        assertTrue(IncompleteReason.CHILD_REQUEST_LIMIT in result.snapshot!!.metrics.incompleteReasons)
        assertEquals(1, result.snapshot!!.metrics.visitedNodeCount)
    }
    @Test fun deadlineProducesExplicitTruncationAndClosesRoot() {
        var time = 0L
        val root = FakeNode(node(text = "Root"))
        val result = AccessibilitySnapshotEngine(session(), limits.copy(maxTraversalMs = 1), { time++ })
            .capture(pkg, SnapshotTrigger.MANUAL_REQUEST) { root }
        assertEquals(CaptureStatus.TRUNCATED, result.status)
        assertTrue(IncompleteReason.TIME_LIMIT in result.snapshot!!.metrics.incompleteReasons)
        assertEquals(1, root.closed)
    }
    @Test fun textAndActionLimitsAreReported() {
        val result = capture(FakeNode(node(text = "x".repeat(200)).copy(supportedActions = (1..40).toList())))
        assertEquals(160, result.snapshot!!.nodes.single().text!!.length)
        assertEquals(32, result.snapshot!!.nodes.single().supportedActions!!.size)
        assertTrue(result.snapshot!!.metrics.incompleteReasons.containsAll(listOf(IncompleteReason.TEXT_LIMIT, IncompleteReason.ACTION_LIMIT)))
    }
    @Test fun inactiveSessionDoesNotRequestRoot() {
        var requested = false
        val result = AccessibilitySnapshotEngine(AccessibilitySessionController()).capture(pkg, SnapshotTrigger.UNKNOWN) { requested = true; null }
        assertEquals(CaptureStatus.SESSION_INACTIVE, result.status); assertFalse(requested)
    }
    @Test fun unrelatedEventPublishesOnlySanitizedTransitionWithoutRequestingRoot() {
        val sessions = session()
        val result = AccessibilitySnapshotEngine(sessions).capture("org.other.app", SnapshotTrigger.UNKNOWN) { error("Must not request root") }
        assertEquals(CaptureStatus.PACKAGE_MISMATCH, result.status)
        assertEquals(result, sessions.repository.read().latestResult)
        assertNull(result.snapshot)
        assertEquals("org.other.app", result.packageTransition!!.observedPackage)
        assertEquals(pkg, result.packageTransition!!.expectedTargetPackage)
    }
    @Test fun foregroundMismatchNeverReadsText() {
        val root = FakeNode(node(text = "Private").copy(packageName = "org.other.app"))
        assertEquals(CaptureStatus.PACKAGE_MISMATCH, capture(root).status)
        assertEquals(0, root.readCount); assertEquals(1, root.closed)
    }
    @Test fun foreignSubtreeSkippedWithoutReading() {
        val foreign = FakeNode(node(text = "Private").copy(packageName = "org.other.app"))
        val result = capture(FakeNode(node(text = "Root"), listOf(foreign)))
        assertEquals(1, result.snapshot!!.nodes.size); assertEquals(0, foreign.readCount)
        assertTrue(IncompleteReason.FOREIGN_SUBTREE in result.snapshot!!.metrics.incompleteReasons)
    }
    @Test fun nullRootIsExplicit() {
        assertEquals(CaptureStatus.ROOT_UNAVAILABLE, AccessibilitySnapshotEngine(session()).capture(pkg, SnapshotTrigger.UNKNOWN) { null }.status)
    }
    @Test fun missingWindowIsExplicit() {
        val root = FakeNode(node()).also { it.unavailableWindow = true }
        assertEquals(CaptureStatus.WINDOW_UNAVAILABLE, capture(root).status)
        assertEquals(1, root.closed)
    }
    @Test fun badChildPreservesOtherNodesAndClosesAllHandles() {
        val bad = FakeNode(node()) { throw IllegalStateException("secret exception text") }
        val good = FakeNode(node(text = "Good"))
        val result = capture(FakeNode(node(), listOf(bad, good)))
        assertEquals(CaptureStatus.TRUNCATED, result.status)
        assertEquals("Good", result.snapshot!!.nodes.last().text)
        assertEquals(1, bad.closed); assertEquals(1, good.closed)
    }
    @Test fun rootFailureIsExplicitAndReleased() {
        val root = FakeNode(node()) { throw IllegalStateException("private") }
        assertEquals(CaptureStatus.ERROR, capture(root).status)
        assertEquals(1, root.closed)
    }
    @Test fun stoppingClearsRepositoryAndActiveState() {
        val sessions = session()
        AccessibilitySnapshotEngine(sessions, monotonicMs = { 0 }).capture(pkg, SnapshotTrigger.UNKNOWN) { FakeNode(node(text = "Menu")) }
        assertNotNull(sessions.repository.read().latestSuccessfulSnapshot)
        sessions.stop()
        assertEquals(AccessibilitySessionState.Idle, sessions.state())
        assertEquals(SnapshotRepositoryState(), sessions.repository.read())
    }
    @Test fun replacedSessionCannotPublishInFlightSnapshot() {
        val sessions = session()
        val root = FakeNode(node(text = "Old data")) { sessions.stop(); sessions.start(pkg) }
        val result = AccessibilitySnapshotEngine(sessions).capture(pkg, SnapshotTrigger.UNKNOWN) { root }
        assertEquals(CaptureStatus.SESSION_INACTIVE, result.status)
        assertEquals(SnapshotRepositoryState(), sessions.repository.read())
        assertEquals(1, root.closed)
    }
    @Test fun malformedPackagesRejected() {
        for (value in listOf("", " ", "app", "org..app", "org.example.*", " org.example.app", "org.example/app", "org.1app")) {
            assertThrows(IllegalArgumentException::class.java) { AccessibilitySessionController().start(value) }
        }
    }
    @Test fun metricsAreCorrect() {
        val result = capture(FakeNode(node(), listOf(FakeNode(node(text = "Menu", clickable = true, resource = "id")), FakeNode(node()))))
        val metrics = result.snapshot!!.metrics
        assertEquals(3, metrics.visitedNodeCount); assertEquals(3, metrics.normalizedCount)
        assertEquals(2, metrics.prunedCount); assertEquals(1.0 / 3.0, metrics.pruningRatio, 0.00001)
        assertEquals(1, metrics.nodesWithResourceIds); assertEquals(1, metrics.nodesWithVisibleText)
        assertEquals(1, metrics.actionableNodes); assertEquals(1, metrics.maxDepthReached)
        assertEquals(123L, metrics.capturedAtEpochMs); assertEquals(0L, metrics.traversalDurationMs)
        assertTrue(metrics.rootAvailable); assertFalse(metrics.truncated)
    }
    @Test fun outputListsAreImmutableCopies() {
        val sourceActions = mutableListOf(16)
        val snapshot = capture(FakeNode(node(text = "Menu").copy(supportedActions = sourceActions))).snapshot!!
        sourceActions.add(32)
        assertEquals(listOf(16), snapshot.nodes.single().supportedActions)
        assertThrows(UnsupportedOperationException::class.java) { (snapshot.nodes as MutableList).clear() }
        assertThrows(UnsupportedOperationException::class.java) { (snapshot.nodes.single().supportedActions as MutableList).clear() }
    }
    @Test fun defaultBudgetsTraverse1200NodesBeforePruning() {
        val root = FakeNode(node(), (0 until 1199).map { FakeNode(node(clickable = it % 20 == 0)) })
        val result = capture(root) // Frozen clock isolates node/request limits, not device timing.
        assertEquals(CaptureStatus.SUCCESS, result.status)
        assertEquals(1200, result.snapshot!!.metrics.visitedNodeCount)
        assertEquals(1200, result.snapshot!!.metrics.normalizedCount)
        assertEquals(61, result.snapshot!!.metrics.prunedCount)
        assertFalse(result.snapshot!!.incomplete)
    }
    @Test fun packageTransitionInvalidatesCurrentSnapshotAndTargetCanResume() {
        val sessions = session()
        val engine = AccessibilitySnapshotEngine(sessions, monotonicMs = { 0 }, epochMs = { 123 })
        val first = engine.capture(pkg, SnapshotTrigger.UNKNOWN) { FakeNode(node(text = "Target")) }
        assertTrue(sessions.repository.read().isLatestSuccessfulSnapshotCurrent)
        val transition = engine.capture("org.other.app", SnapshotTrigger.WINDOW_STATE_CHANGED) { error("Foreign tree forbidden") }
        assertEquals(CaptureStatus.PACKAGE_MISMATCH, transition.status)
        assertNull(sessions.repository.read().currentSnapshot)
        assertFalse(sessions.repository.read().isLatestSuccessfulSnapshotCurrent)
        assertSame(first.snapshot, sessions.repository.read().latestSuccessfulSnapshot)
        assertEquals(123L, transition.packageTransition!!.timestampEpochMs)
        val resumed = engine.capture(pkg, SnapshotTrigger.WINDOW_STATE_CHANGED) { FakeNode(node(text = "Returned")) }
        assertEquals(CaptureStatus.SUCCESS, resumed.status)
        assertSame(resumed.snapshot, sessions.repository.read().currentSnapshot)
        assertTrue(sessions.repository.read().isLatestSuccessfulSnapshotCurrent)
    }
    @Test fun invalidObservedPackageIsNotRetained() {
        val result = AccessibilitySnapshotEngine(session()).capture("private arbitrary text", SnapshotTrigger.UNKNOWN) { error("Forbidden") }
        assertEquals(CaptureStatus.PACKAGE_MISMATCH, result.status)
        assertNull(result.packageTransition!!.observedPackage)
        assertNull(result.snapshot)
    }
    @Test fun transitionDuringCaptureRejectsOldTargetPublication() {
        val sessions = session()
        val active = sessions.state() as AccessibilitySessionState.Active
        val root = FakeNode(node(text = "Stale")) {
            sessions.packageMismatch(active, "android", SnapshotTrigger.WINDOW_STATE_CHANGED, 123)
        }
        val result = AccessibilitySnapshotEngine(sessions).capture(pkg, SnapshotTrigger.UNKNOWN) { root }
        assertEquals(CaptureStatus.SESSION_INACTIVE, result.status)
        assertEquals(CaptureStatus.PACKAGE_MISMATCH, sessions.repository.read().latestResult!!.status)
        assertNull(sessions.repository.read().currentSnapshot)
        assertEquals(1, root.closed)
    }
    @Test fun latestCompleteCaptureSurvivesPartialButStopClearsBoth() {
        val sessions = session()
        val engine = AccessibilitySnapshotEngine(sessions, limits.copy(maxNodes = 1), { 0 })
        val complete = engine.capture(pkg, SnapshotTrigger.UNKNOWN) { FakeNode(node(text = "Menu")) }
        engine.capture(pkg, SnapshotTrigger.UNKNOWN) { FakeNode(node(text = "Menu"), listOf(FakeNode(node()))) }
        assertEquals(CaptureStatus.TRUNCATED, sessions.repository.read().latestResult!!.status)
        assertEquals(complete.snapshot, sessions.repository.read().latestSuccessfulSnapshot)
        sessions.stop(); assertEquals(SnapshotRepositoryState(), sessions.repository.read())
    }
    @Test fun siblingContextPrefersNearestLabels() {
        val nodes = listOf(node("a", "Far", parent = "p", index = 0),
            node("b", "Near", parent = "p", index = 1), node("c", parent = "p", index = 2))
        val result = SnapshotPolicies.withSiblingContext(nodes, limits.copy(maxSiblingTexts = 1)).first
        assertEquals(listOf("Near"), result.last().siblingTexts)
    }
    @Test fun missingChildPreservesOtherBranches() {
        val result = capture(FakeNode(node(), listOf(null, FakeNode(node(text = "Readable")))))
        assertEquals("Readable", result.snapshot!!.nodes.last().text)
        assertTrue(IncompleteReason.CHILD_UNAVAILABLE in result.snapshot!!.metrics.incompleteReasons)
    }
    @Test fun stopDuringRootAcquisitionClosesWithoutReading() {
        val sessions = session()
        val root = FakeNode(node(text = "Private"))
        val result = AccessibilitySnapshotEngine(sessions).capture(pkg, SnapshotTrigger.UNKNOWN) { sessions.stop(); root }
        assertEquals(CaptureStatus.SESSION_INACTIVE, result.status)
        assertEquals(0, root.readCount); assertEquals(1, root.closed)
        assertEquals(SnapshotRepositoryState(), sessions.repository.read())
    }
    @Test fun newControllerNeverRestoresSession() {
        val active = session()
        assertTrue(active.state() is AccessibilitySessionState.Active)
        assertEquals(AccessibilitySessionState.Idle, AccessibilitySessionController().state())
    }
    @Test fun stopDoesNotWaitForCaptureAndRejectsLatePublication() {
        val sessions = session()
        val entered = java.util.concurrent.CountDownLatch(1)
        val resume = java.util.concurrent.CountDownLatch(1)
        val result = java.util.concurrent.atomic.AtomicReference<CaptureResult>()
        val root = FakeNode(node(text = "Transient")) { entered.countDown(); check(resume.await(2, java.util.concurrent.TimeUnit.SECONDS)) }
        val worker = Thread { result.set(AccessibilitySnapshotEngine(sessions, monotonicMs = { 0 })
            .capture(pkg, SnapshotTrigger.UNKNOWN) { root }) }
        worker.start()
        try {
            assertTrue(entered.await(2, java.util.concurrent.TimeUnit.SECONDS))
            sessions.stop()
            assertEquals(SnapshotRepositoryState(), sessions.repository.read())
        } finally { resume.countDown(); worker.join(2_000) }
        assertFalse(worker.isAlive)
        assertEquals(CaptureStatus.SESSION_INACTIVE, result.get().status)
        assertEquals(SnapshotRepositoryState(), sessions.repository.read())
        assertEquals(1, root.closed)
    }
}
