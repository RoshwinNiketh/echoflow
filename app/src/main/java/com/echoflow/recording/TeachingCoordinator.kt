package com.echoflow.recording

import com.echoflow.accessibility.*
import com.echoflow.flow.*
import com.echoflow.replay.StateVerifier
import com.echoflow.safety.*
import java.util.UUID
import kotlin.math.abs

enum class TeachingState { IDLE, WAITING_FOR_TARGET, ARMING, CAPTURING_GESTURE, FORWARDING_GESTURE, WAITING_AFTER, TEXT_EDITING, PAUSED_FOREIGN_APP, REVIEWING, STOPPED, ERROR }
enum class GestureKind { TAP, LONG_PRESS, UP, DOWN, LEFT, RIGHT }
data class TouchPoint(val x: Float, val y: Float, val elapsedMs: Long)
/** Not serializable. Coordinates are owned by one transport operation only. */
data class PhysicalGesture(val points: List<TouchPoint>, val kind: GestureKind)
object GestureClassifier {
    fun classify(points: List<TouchPoint>, width: Int, height: Int): PhysicalGesture? {
        if (points.size !in 2..64 || width <= 0 || height <= 0 || points.any {
                !it.x.isFinite() || !it.y.isFinite() || it.x < 24 || it.y < 24 || it.x > width - 24 || it.y > height - 24 }) return null
        if (points.zipWithNext().any { (a,b) -> b.elapsedMs < a.elapsedMs } || points.first().elapsedMs != 0L) return null
        val a = points.first(); val b = points.last(); val duration = b.elapsedMs
        if (duration !in 20..2_000) return null
        val dx = b.x - a.x; val dy = b.y - a.y
        val kind = if (abs(dx) < 24 && abs(dy) < 24) {
            if (points.any { abs(it.x - a.x) > 24 || abs(it.y - a.y) > 24 }) return null
            if (duration >= 500) GestureKind.LONG_PRESS else GestureKind.TAP
        } else if (abs(dx) > abs(dy)) { if (dx > 0) GestureKind.RIGHT else GestureKind.LEFT }
        else { if (dy > 0) GestureKind.DOWN else GestureKind.UP }
        return PhysicalGesture(points.toList(), kind)
    }
}

/** Bounded memory-only safe semantic evidence; never a disk/network DTO. */
data class DemonstratedAction(val action: ActionType, val candidates: List<UiNodeDescriptor>,
    val selected: UiNodeDescriptor?, val before: ScreenSignature, val after: ScreenSignature,
    val input: String? = null, val verified: Boolean,
    val container: UiNodeDescriptor? = null, val anchors: List<UiNodeDescriptor> = emptyList(),
    val selectedValueAfter: String? = null,
    val context: List<UiNodeDescriptor> = emptyList(), val collectionObserved: Boolean = false)

data class TeachingTargetReview(val stepIndex: Int, val labels: List<String>)

interface TeachingRelayPort {
    fun removeOverlay(): Boolean
    fun relay(token: String, gesture: PhysicalGesture, completed: (Boolean) -> Unit)
}

class TeachingCoordinator(private val port: TeachingRelayPort, private val now: () -> Long,
    private val epoch: () -> Long) {
    var state = TeachingState.IDLE; private set
    var token: String? = null; private set
    var message = ""; private set
    var session: AccessibilitySessionState.Active? = null; private set
    private var started = 0L
    private val actions = mutableListOf<DemonstratedAction>()
    private var latest: AccessibilitySnapshot? = null
    private var before: AccessibilitySnapshot? = null
    private var candidates = emptyList<UiNodeDescriptor>()
    private var kind: GestureKind? = null
    private var waitStarted = 0L
    private var injectionDone = false
    private var editing: UiNodeDescriptor? = null
    private var editBefore: ScreenSignature? = null
    private var editAt = 0L
    private var editStart = 0L
    private var unresolved = false
    private var imeVisible = false
    private var settledInput: Pair<UiNodeDescriptor, AccessibilitySnapshot>? = null
    val active get() = token != null && state !in setOf(TeachingState.REVIEWING, TeachingState.STOPPED, TeachingState.ERROR)
    val count get() = actions.size
    fun start(session: AccessibilitySessionState.Active) {
        check(!active); this.session = session; token = UUID.randomUUID().toString(); started = now()
        actions.clear(); latest = null; before = null; editing = null; editBefore = null; candidates = emptyList(); unresolved = false
        imeVisible = false; settledInput = null
        state = TeachingState.WAITING_FOR_TARGET; message = "Demonstrate in the selected app"
    }
    fun snapshot(snapshot: AccessibilitySnapshot?, keyboardVisible: Boolean? = null) {
        if (!active) return
        if (now() - started > 300_000 || actions.size >= 200) { abort("Teaching session limit reached"); return }
        val s = session!!
        if (snapshot == null || snapshot.incomplete || snapshot.sessionId != s.sessionId || snapshot.targetPackage != s.targetPackage) {
            if (before != null || editing != null) unresolved = true
            port.removeOverlay(); before = null; candidates = emptyList(); kind = null; editing = null; editBefore = null
            settledInput = null; imeVisible = false
            state = TeachingState.PAUSED_FOREIGN_APP; return
        }
        if (state != TeachingState.WAITING_AFTER && SafetyGate.evaluate(snapshot, s.sessionId, s.targetPackage, epoch()) != SafetyDecision.ALLOW) {
            latest = snapshot; port.removeOverlay(); before = null; editing = null; candidates = emptyList()
            state = TeachingState.WAITING_FOR_TARGET; message = "Boundary reached. Stop teaching for review."; return
        }
        if (state == TeachingState.WAITING_AFTER) {
            if (now() - waitStarted > 3_000) { abort("Gesture effect could not be verified"); return }
            val prior = before
            if (injectionDone && prior != null && StateVerifier.changed(prior, snapshot)) {
                val type = when (kind) {
                    GestureKind.LONG_PRESS -> ActionType.LONG_CLICK
                    GestureKind.UP -> ActionType.SCROLL_FORWARD
                    GestureKind.DOWN -> ActionType.SCROLL_BACKWARD
                    GestureKind.TAP -> ActionType.CLICK
                    else -> null
                }
                if (type == null) { abort("Horizontal swipe has no safe replay mapping"); return }
                val valid = DemonstrationResolution.credible(type, candidates)
                val selected = DemonstrationResolution.resolve(type, valid, snapshot.nodes)
                val container = prior.nodes.find { it.nodeId == selected?.parentNodeId }
                val anchors = prior.nodes.filter { it.parentNodeId == container?.nodeId && it.nodeId != selected?.nodeId &&
                    it.visibleToUser && !it.password && !it.editable && !it.text.isNullOrBlank() }.take(4)
                val afterTarget = snapshot.nodes.singleOrNull { it.viewIdResourceName != null && it.viewIdResourceName == selected?.viewIdResourceName &&
                    (it.selected == true || it.checked == true) && !it.password && !it.editable }
                actions.add(DemonstratedAction(type, candidates.toList(), selected, structural(prior.screenSignature),
                    structural(snapshot.screenSignature), verified = true, container = container, anchors = anchors,
                    selectedValueAfter = afterTarget?.text, context = context(prior.nodes, valid),
                    collectionObserved = prior.nodes.any { parent -> parent.scrollable &&
                        parent.className?.substringAfterLast('.') in setOf("RecyclerView", "ListView", "GridView") &&
                        valid.any { n -> n.childIndexPath.size > parent.childIndexPath.size &&
                            n.childIndexPath.take(parent.childIndexPath.size) == parent.childIndexPath } }))
                before = null; candidates = emptyList(); kind = null; state = TeachingState.ARMING
            }
            latest = snapshot; return
        }
        val focused = snapshot.nodes.singleOrNull { it.focused && it.editable && !it.password && it.visibleToUser }
        val settled = settledInput
        if (keyboardVisible == false && imeVisible && settled != null &&
            now() - editAt in 600..5_000 && 16908372 in settled.first.supportedActions.orEmpty() &&
            StateVerifier.changed(settled.second, snapshot) && structural(settled.second.screenSignature) != structural(snapshot.screenSignature) &&
            snapshot.nodes.any { !it.editable && !it.password && it.visibleToUser && it.text == settled.first.text }) {
            actions.add(DemonstratedAction(ActionType.IME_ACTION, listOf(settled.first), settled.first,
                structural(settled.second.screenSignature), structural(snapshot.screenSignature), verified = true))
            settledInput = null
        }
        if (keyboardVisible != null) imeVisible = keyboardVisible
        val old = latest?.nodes?.find { it.childIndexPath == focused?.childIndexPath && it.viewIdResourceName == focused?.viewIdResourceName }
        if (focused != null && old != null && focused.text != old.text && !focused.text.isNullOrEmpty()) {
            if (editing == null) { editBefore = structural(latest!!.screenSignature); editStart = now() }
            editing = focused.copy(siblingTexts = emptyList()); editAt = now(); state = TeachingState.TEXT_EDITING
        }
        latest = snapshot
        settleText()
        if (state in setOf(TeachingState.WAITING_FOR_TARGET, TeachingState.PAUSED_FOREIGN_APP)) state = TeachingState.ARMING
    }
    fun settleText() {
        val edit = editing ?: return
        if (now() - editAt < 600 && now() - editStart < 2_000) return
        val snapshot = latest ?: return
        if (SafetyGate.evaluate(snapshot, session!!.sessionId, session!!.targetPackage, epoch()) == SafetyDecision.ALLOW) {
            actions.add(DemonstratedAction(ActionType.SET_TEXT, listOf(edit), edit, editBefore!!,
                structural(snapshot.screenSignature), edit.text?.take(160), true))
            settledInput = edit to snapshot
        }
        editing = null; editBefore = null; state = TeachingState.ARMING
    }
    fun gesture(gesture: PhysicalGesture, fresh: AccessibilitySnapshot): Boolean {
        if (!active || state != TeachingState.ARMING || fresh.sessionId != session?.sessionId ||
            SafetyGate.evaluate(fresh, session!!.sessionId, session!!.targetPackage, epoch()) != SafetyDecision.ALLOW) return false
        val targetBounds = fresh.nodes.firstOrNull()?.bounds ?: return false
        if (gesture.points.any { it.x < targetBounds.left || it.x > targetBounds.right || it.y < targetBounds.top || it.y > targetBounds.bottom }) return false
        state = TeachingState.CAPTURING_GESTURE
        settledInput = null
        val p = gesture.points.first()
        val action = when (gesture.kind) { GestureKind.UP -> ActionType.SCROLL_FORWARD; GestureKind.DOWN -> ActionType.SCROLL_BACKWARD
            GestureKind.LONG_PRESS -> ActionType.LONG_CLICK; else -> ActionType.CLICK }
        val hits = DemonstrationResolution.credible(action, fresh.nodes.filter { n -> p.x >= n.bounds.left && p.x <= n.bounds.right &&
            p.y >= n.bounds.top && p.y <= n.bounds.bottom })
        if (hits.size > 16) { abort("Too many overlapping actionable controls to review safely"); return false }
        candidates = hits.map { it.copy(siblingTexts = emptyList()) }
        before = fresh; kind = gesture.kind
        if (!port.removeOverlay()) { abort("Overlay removal failed"); return false }
        state = TeachingState.FORWARDING_GESTURE; injectionDone = false; waitStarted = now()
        val generation = token!!
        port.relay(generation, gesture) { accepted ->
            if (token != generation || !active || state != TeachingState.FORWARDING_GESTURE) return@relay
            if (!accepted) abort("Gesture forwarding failed") else { injectionDone = true; state = TeachingState.WAITING_AFTER }
        }
        return true
    }
    fun prepareReview(): List<TeachingTargetReview> {
        check(active || state == TeachingState.REVIEWING); check(port.removeOverlay())
        require(!unresolved) { "Unverified interaction was interrupted; re-teach the flow" }
        check(before == null && editing == null) { "Wait for the gesture/text effect before stopping" }
        state = TeachingState.REVIEWING; token = null
        return actions.mapIndexedNotNull { i, a -> if (a.selected != null) null else {
            val options = DemonstrationResolution.credible(a.action, a.candidates)
            require(options.isNotEmpty()) { "No semantic action target was observed" }
            TeachingTargetReview(i, options.mapIndexed { index, n ->
                val label = com.echoflow.ai.PrivacyProjection.safeText(n.text ?: n.contentDescription)
                val nearby = a.context.filter { it.parentNodeId == n.parentNodeId && it.nodeId != n.nodeId && !it.editable }
                    .mapNotNull { com.echoflow.ai.PrivacyProjection.safeText(it.text) }.distinct().take(2).joinToString(", ")
                "${index + 1}. ${label ?: "Unlabelled control"} (${if (n.scrollable) "scroll region" else "action control"}, ${n.className?.substringAfterLast('.') ?: "view"})" +
                    if (nearby.isBlank()) "" else " — beside $nearby"
            })
        } }
    }
    fun confirmTarget(stepIndex: Int, optionIndex: Int) {
        check(state == TeachingState.REVIEWING)
        val a = actions[stepIndex]
        val n = DemonstrationResolution.credible(a.action, a.candidates)[optionIndex]
        val container = a.context.find { it.nodeId == n.parentNodeId }
        actions[stepIndex] = a.copy(selected = n, container = container,
            anchors = a.context.filter { it.parentNodeId == n.parentNodeId && it.nodeId != n.nodeId &&
                !it.editable && !it.password && !it.text.isNullOrBlank() }.take(4))
    }
    fun review(command: String, kind: TerminalKind): Flow {
        prepareReview()
        val snapshot = latest ?: error("No target state")
        val result = TeachingCompiler.compile(command, session!!.targetPackage, actions.toList(), structural(snapshot.screenSignature), kind)
        state = TeachingState.REVIEWING; token = null; clearEvidence(); return result
    }
    fun stop() { port.removeOverlay(); state = TeachingState.STOPPED; token = null; clearEvidence() }
    private fun abort(reason: String) { stop(); state = TeachingState.ERROR; message = reason }
    private fun clearEvidence() { actions.clear(); latest = null; before = null; candidates = emptyList(); editing = null; editBefore = null; kind = null; settledInput = null; imeVisible = false }
    private fun structural(s: ScreenSignature) = s.copy(anchorLabels = emptyList(), anchorViewIds = s.anchorViewIds.toList())
    private fun context(nodes: List<UiNodeDescriptor>, candidates: List<UiNodeDescriptor>): List<UiNodeDescriptor> {
        val parents = candidates.mapNotNull { it.parentNodeId }.toSet()
        val numericParents = nodes.filter { !it.editable && it.text?.toIntOrNull() in 1..20 }.mapNotNull { it.parentNodeId }.toSet()
        val groups = nodes.filter { n -> n.nodeId in parents || n.viewIdResourceName?.substringAfterLast('/')?.let {
            Regex("(^|_)(address|destination)(_|$)").containsMatchIn(it.lowercase(java.util.Locale.ROOT)) } == true ||
            n.nodeId in numericParents || (n.scrollable && candidates.any { c -> c.childIndexPath.size > n.childIndexPath.size &&
                c.childIndexPath.take(n.childIndexPath.size) == n.childIndexPath }) }
        val groupIds = groups.map { it.nodeId }.toSet()
        val related = nodes.filter { n -> n.nodeId in groupIds || groups.any { group -> n.childIndexPath.size > group.childIndexPath.size &&
            n.childIndexPath.take(group.childIndexPath.size) == group.childIndexPath } }
        // Never infer a first result or numeric region from an arbitrarily truncated collection.
        return if (related.size <= 128) related.map { it.copy(siblingTexts = emptyList()) } else emptyList()
    }
}

/** Strong behavioral/containment evidence resolves overlap; unrelated credible peers need human review. */
object DemonstrationResolution {
    fun credible(action: ActionType, nodes: List<UiNodeDescriptor>) = nodes.filter { n ->
        n.visibleToUser && n.enabled && !n.password && when (action) {
            ActionType.SET_TEXT, ActionType.IME_ACTION -> n.editable
            ActionType.SCROLL_FORWARD, ActionType.SCROLL_BACKWARD -> n.scrollable
            ActionType.LONG_CLICK -> n.clickable || 32 in n.supportedActions.orEmpty()
            else -> n.clickable
        }
    }
    fun resolve(action: ActionType, candidates: List<UiNodeDescriptor>, after: List<UiNodeDescriptor>): UiNodeDescriptor? {
        val valid = credible(action, candidates)
        if (valid.size == 1) return valid.single()
        val changed = valid.filter { old -> old.viewIdResourceName != null && after.singleOrNull {
            it.viewIdResourceName == old.viewIdResourceName && it.className == old.className
        }?.let { n -> (!old.focused && n.focused) || (old.selected != true && n.selected == true) ||
            (old.checked != true && n.checked == true) } == true }
        if (changed.size == 1) return changed.single()
        // A single actionable leaf inside all other hit containers is stronger than point geometry.
        return valid.singleOrNull { leaf -> leaf.childIndexPath.isNotEmpty() && valid.all { other ->
            other == leaf || (other.childIndexPath.size < leaf.childIndexPath.size &&
                leaf.childIndexPath.take(other.childIndexPath.size) == other.childIndexPath)
        } }
    }
}

object TeachingCompiler {
    fun selectors(node: UiNodeDescriptor, pkg: String): List<Selector> = buildList {
        val role = if (node.editable) "editable" else if (node.scrollable) "scrollable" else if (node.clickable) "button" else null
        node.viewIdResourceName?.let { add(Selector(SelectorRung.RESOURCE_ID, pkg, NodeCriteria(resourceId = SelectorValue.Literal(it), className = node.className, semanticRole = role))) }
        com.echoflow.ai.PrivacyProjection.safeText(node.contentDescription)?.takeIf { !node.editable }?.let { add(Selector(SelectorRung.CONTENT_DESCRIPTION, pkg, NodeCriteria(contentDescription = SelectorValue.Literal(it), className = node.className, semanticRole = role))) }
        com.echoflow.ai.PrivacyProjection.safeText(node.text)?.takeIf { !node.editable }?.let { add(Selector(SelectorRung.TEXT, pkg, NodeCriteria(text = SelectorValue.Literal(it), className = node.className, semanticRole = role))) }
    }
    private fun scopedSelectors(a: DemonstratedAction, pkg: String): List<Selector> {
        firstResult(a, pkg)?.let { return listOf(it) }
        val base = selectors(a.selected!!, pkg)
        val container = a.container?.viewIdResourceName?.let { NodeCriteria(resourceId = SelectorValue.Literal(it)) }
        val anchor = com.echoflow.ai.PrivacyProjection.safeText(a.anchors.singleOrNull()?.text)?.let { SelectorAnchor(NodeCriteria(text = SelectorValue.Literal(it)), AnchorRelation.SAME_ROW) }
        return if (container != null || anchor != null) base.map { it.copy(container = container, anchor = anchor) } else base
    }
    private fun firstResult(a: DemonstratedAction, pkg: String): Selector? {
        if (a.action != ActionType.CLICK) return null
        val n = a.selected ?: return null
        fun within(node: UiNodeDescriptor, root: UiNodeDescriptor) = node.nodeId == root.nodeId ||
            (node.childIndexPath.size > root.childIndexPath.size && node.childIndexPath.take(root.childIndexPath.size) == root.childIndexPath)
        val parent = a.context.filter { it.scrollable && it.viewIdResourceName != null && within(n, it) &&
            it.className?.substringAfterLast('.') in setOf("RecyclerView", "ListView", "GridView") }
            .maxByOrNull { it.childIndexPath.size } ?: return null
        val card = a.context.singleOrNull { it.parentNodeId == parent.nodeId && within(n, it) } ?: return null
        val peers = a.context.filter { it.parentNodeId == parent.nodeId && it.visibleToUser && it.enabled &&
            !it.password && it.className == card.className && it.viewIdResourceName == card.viewIdResourceName }
        if (peers.size < 2 || peers.first().nodeId != card.nodeId || peers.any { it.editable || it.scrollable }) return null
        fun matches(node: UiNodeDescriptor) = node.visibleToUser && node.enabled && !node.password && node.clickable &&
            node.className == n.className && node.viewIdResourceName == n.viewIdResourceName
        // Each repeated card must expose exactly one equivalent actionable target, with the same structural template.
        fun template(root: UiNodeDescriptor) = a.context.filter { within(it, root) }.map {
            listOf(it.childIndexPath.drop(root.childIndexPath.size), it.className, it.viewIdResourceName, it.clickable, it.editable)
        }
        if (peers.any { peer -> a.context.count { within(it, peer) && matches(it) } != 1 || template(peer) != template(card) }) return null
        if (a.context.count { within(it, parent) && matches(it) } != peers.size) return null
        return Selector(SelectorRung.ORDINAL, pkg,
            NodeCriteria(resourceId = n.viewIdResourceName?.let(SelectorValue::Literal), className = n.className, semanticRole = "button"),
            container = NodeCriteria(resourceId = SelectorValue.Literal(parent.viewIdResourceName!!)), ordinal = 0)
    }
    fun compile(command: String, pkg: String, evidence: List<DemonstratedAction>, terminal: ScreenSignature, kind: TerminalKind): Flow {
        require(evidence.isNotEmpty() && evidence.size <= 200 && evidence.all { it.verified && it.selected != null }) { "Unresolved demonstration requires re-teaching or reviewed AI enrichment" }
        val slots = mutableListOf<Slot>()
        var steps = evidence.mapIndexed { i, a ->
            val node = a.selected!!; require(!node.password)
            require(a.action != ActionType.SET_TEXT || com.echoflow.ai.PrivacyProjection.safeText(a.input) != null) { "Input is not a safe ordinary variable" }
            val id = "step$i"
            val slot = if (a.action == ActionType.SET_TEXT) Slot("input$i", "Demonstrated input", SlotType.TEXT,
                demonstratedValue = a.input ?: error("Missing input"), boundStepIds = listOf(id), boundGoalIds = listOf("goal$i"), semanticRole = "query").also(slots::add) else null
            val compiledSelectors = scopedSelectors(a, pkg)
            val strongIdentity = compiledSelectors.any { s ->
                fun named(c: NodeCriteria) = listOfNotNull(c.text, c.contentDescription).any {
                    it is SelectorValue.SlotReference || (it is SelectorValue.Literal && it.value.isNotBlank())
                }
                val namedIdentity = named(s.target) || s.anchor?.let { named(it.criteria) } == true
                // Reviewed names survive bounded context loss; repeated names still need runtime disambiguation.
                val peers = a.context.filter { com.echoflow.replay.SelectorResolver.matches(it, s.target, emptyMap()) }
                s.rung == SelectorRung.ORDINAL || (namedIdentity && (peers.isEmpty() || peers.singleOrNull() == node ||
                    s.anchor?.let { anchor ->
                        val label = a.context.filter { com.echoflow.replay.SelectorResolver.matches(it, anchor.criteria, emptyMap()) }.singleOrNull()
                        label?.parentNodeId != null && peers.filter { it.parentNodeId == label.parentNodeId }.singleOrNull() == node
                    } == true))
            }
            Step(id, a.action, if (slot == null) StepRole.NAVIGATION else StepRole.INPUT,
                if (slot == null) StepBinding.FIXED else StepBinding.SLOT_BOUND, compiledSelectors,
                input = slot?.let { StepInput.SlotReference(it.id) }, expectedBefore = a.before, expectedAfter = a.after,
                requiresUserConfirmation = a.action == ActionType.CLICK && (a.collectionObserved || a.context.any { parent -> parent.scrollable &&
                    parent.className?.substringAfterLast('.') in setOf("RecyclerView", "ListView", "GridView") &&
                    node.childIndexPath.size > parent.childIndexPath.size &&
                    node.childIndexPath.take(parent.childIndexPath.size) == parent.childIndexPath }) && !strongIdentity)
        }
        // Bind only exact, unique ordinary demonstrated values, never resource IDs or substrings.
        fun variable(v: SelectorValue?, i: Int): SelectorValue? {
            val literal = (v as? SelectorValue.Literal)?.value ?: return v
            val matches = slots.filter { it.demonstratedValue == literal && it.boundStepIds.any { id -> id.removePrefix("step").toInt() < i } }
            return matches.singleOrNull()?.let { SelectorValue.SlotReference(it.id) } ?: v
        }
        fun bind(c: NodeCriteria, i: Int) = c.copy(text = variable(c.text, i), contentDescription = variable(c.contentDescription, i))
        steps = steps.mapIndexed { i, step ->
            val selectors = step.selectors.map { s ->
                val target = bind(s.target, i)
                // A variable entity must constrain every rung, including resource-ID alternatives.
                val entity = slots.singleOrNull { s.rung != SelectorRung.ORDINAL && it.demonstratedValue != null &&
                    it.boundStepIds.any { id -> id.removePrefix("step").toInt() < i } &&
                    (evidence[i].selected?.text == it.demonstratedValue || evidence[i].selected?.contentDescription == it.demonstratedValue) }
                val constrained = if (entity == null) target else if (evidence[i].selected?.text == entity.demonstratedValue)
                    target.copy(text = SelectorValue.SlotReference(entity.id)) else target.copy(contentDescription = SelectorValue.SlotReference(entity.id))
                s.copy(target = constrained,
                    container = s.container?.let { bind(it, i) }, anchor = s.anchor?.let { it.copy(criteria = bind(it.criteria, i)) })
            }
            val refs = selectors.flatMap { listOfNotNull(it.target, it.container, it.anchor?.criteria) }
                .flatMap { listOfNotNull(it.text, it.contentDescription) }.filterIsInstance<SelectorValue.SlotReference>().map { it.slotId }.toSet()
            slots.indices.forEach { j -> if (slots[j].id in refs) slots[j] = slots[j].copy(boundStepIds = (slots[j].boundStepIds + step.id).distinct()) }
            step.copy(selectors = selectors, binding = if (refs.isNotEmpty()) StepBinding.SLOT_BOUND else step.binding)
        }
        // Navigation gestures do not fabricate app-independent goals. Emit only conditions supported by evidence.
        val semanticGoals = steps.mapIndexedNotNull { i, step ->
            val slot = slots.find { (step.input as? StepInput.SlotReference)?.slotId == it.id }
            when {
                slot != null -> GoalNode("goal$i", GoalPredicate(GoalKind.VALUE_EQUALS, SelectorValue.SlotReference(slot.id)),
                    allowedSkills = setOf(GenericSkill.ENTER_QUERY, GenericSkill.ASK_USER))
                evidence[i].selectedValueAfter != null -> GoalNode("goal$i", GoalPredicate(GoalKind.OPTION_SELECTED,
                    SelectorValue.Literal(evidence[i].selectedValueAfter!!)), allowedSkills = setOf(GenericSkill.SELECT_OPTION, GenericSkill.ASK_USER))
                else -> null
            }
        }
        val insertions = mutableListOf<GoalNode>()
        evidence.forEachIndexed { i, a ->
            val nodes = a.context.filter { it.visibleToUser && it.enabled && !it.password }
            val numeric = nodes.filter { !it.editable && it.text?.toIntOrNull() in 1..20 && it.parentNodeId != null }
                .filter { counter -> nodes.any { it.parentNodeId == counter.parentNodeId && it.clickable && (it.text ?: it.contentDescription) in setOf("+", "increase", "increment") } }
            if (numeric.size == 1 && slots.none { it.synthesis == SlotSynthesis.STEPPER }) {
                val n = numeric.single(); val parent = nodes.singleOrNull { it.nodeId == n.parentNodeId && it.viewIdResourceName != null }
                if (parent != null) {
                    val id = "count$i"; val goal = "countGoal$i"
                    slots.add(Slot(id, "Count", SlotType.NUMBER, required = false, demonstratedValue = n.text,
                        synthesis = SlotSynthesis.STEPPER, semanticRole = "quantity", boundGoalIds = listOf(goal)))
                    insertions.add(GoalNode(goal, GoalPredicate(GoalKind.VALUE_EQUALS, SelectorValue.SlotReference(id)),
                        dependencies = insertions.map { it.id },
                        allowedSkills = setOf(GenericSkill.ADJUST_NUMERIC_VALUE, GenericSkill.ASK_USER), optional = true,
                        insertion = GoalInsertion("step$i", a.before, NodeCriteria(resourceId = SelectorValue.Literal(parent.viewIdResourceName!!)))))
                }
            }
            val groups = nodes.filter { it.viewIdResourceName?.substringAfterLast('/')?.lowercase()?.let { name ->
                Regex("(^|_)(address|destination)(_|$)").containsMatchIn(name) } == true }
            groups.singleOrNull()?.let { group ->
                val rows = nodes.filter { it.parentNodeId == group.nodeId && !it.editable && it.clickable && !it.text.isNullOrBlank() && (it.checked != null || it.selected != null) }
                val selected = rows.singleOrNull { it.checked == true || it.selected == true }
                if (rows.size >= 2 && selected != null && rows.all { com.echoflow.ai.PrivacyProjection.safeText(it.text) != null } && slots.none { it.semanticRole == "destination" }) {
                    val id = "destination$i"; val goal = "destinationGoal$i"
                    slots.add(Slot(id, "Saved destination", SlotType.CHOICE, required = false, demonstratedValue = selected.text,
                        synthesis = SlotSynthesis.SELECTOR_ROW, choices = rows.mapNotNull { it.text }, semanticRole = "destination", boundGoalIds = listOf(goal)))
                    insertions.add(GoalNode(goal, GoalPredicate(GoalKind.DESTINATION_SELECTED, SelectorValue.SlotReference(id)),
                        dependencies = insertions.map { it.id },
                        allowedSkills = setOf(GenericSkill.SELECT_DESTINATION, GenericSkill.ASK_USER), optional = true,
                        insertion = GoalInsertion("step$i", a.before, NodeCriteria(resourceId = SelectorValue.Literal(group.viewIdResourceName!!)))))
                }
            }
        }
        val goals = semanticGoals + insertions + GoalNode("terminal", GoalPredicate(if (kind == TerminalKind.USER_HANDOFF) GoalKind.USER_HANDOFF_READY else GoalKind.TASK_COMPLETE),
            (semanticGoals + insertions).map { it.id }, setOf(GenericSkill.ASK_USER))
        return Flow(id = UUID.randomUUID().toString(), name = command.take(160), description = "Reviewed physical demonstration",
            sourcePackage = pkg, intentExamples = emptyList(), slots = slots, concreteSteps = steps,
            canonicalUtterance = command, taskTemplate = TaskTemplate(goals, "terminal"), terminalCondition = TerminalCondition(kind, terminal))
            .also(FlowValidator::requireValid)
    }
}
