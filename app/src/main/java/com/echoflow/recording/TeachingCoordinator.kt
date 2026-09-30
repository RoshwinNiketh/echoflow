package com.echoflow.recording

import com.echoflow.accessibility.*
import com.echoflow.flow.*
import com.echoflow.replay.StateVerifier
import com.echoflow.safety.*
import java.util.UUID
import kotlin.math.abs

enum class TeachingState { IDLE, WAITING_FOR_TARGET, ARMING, CAPTURING_GESTURE, FORWARDING_GESTURE, WAITING_AFTER, WAITING_DIRECT_RETRY, TEXT_EDITING, PAUSED_FOREIGN_APP, REVIEWING, STOPPED, ERROR }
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
enum class TeachingEffectVerification { AUTOMATIC, NEEDS_USER_CONFIRMATION, USER_CONFIRMED }
data class DemonstratedAction(val action: ActionType, val candidates: List<UiNodeDescriptor>,
    val selected: UiNodeDescriptor?, val before: ScreenSignature, val after: ScreenSignature?,
    val input: String? = null, val verified: Boolean,
    val container: UiNodeDescriptor? = null, val anchors: List<UiNodeDescriptor> = emptyList(),
    val selectedValueAfter: String? = null,
    val context: List<UiNodeDescriptor> = emptyList(), val collectionObserved: Boolean = false,
    val effectVerification: TeachingEffectVerification = TeachingEffectVerification.AUTOMATIC)

data class TeachingTargetReview(val stepIndex: Int, val labels: List<String>)
data class TeachingEffectReview(val stepIndex: Int)

interface TeachingRelayPort {
    fun removeOverlay(): Boolean
    fun relay(token: String, gesture: PhysicalGesture, completed: (Boolean) -> Unit)
}

class TeachingCoordinator(private val port: TeachingRelayPort, private val now: () -> Long,
    private val epoch: () -> Long, private val diagnostics: ObservationDiagnostics = ObservationDiagnostics()) {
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
    private var pendingGeneration = 0L
    private var dispatchStartedAt: Long? = null
    private var dispatchStartEpoch: Long? = null
    private var dispatchAcceptedAt: Long? = null
    private var callbackCompletedAt: Long? = null
    private data class PendingEffectCandidate(val snapshot: AccessibilitySnapshot, val ime: Boolean,
        val observedAt: Long, val generation: Long, val token: String, val session: AccessibilitySessionState.Active,
        val effect: TeachingEffect, val beforeCallback: Boolean)
    // One normalized snapshot: prefer attributable evidence over newer unrelated churn.
    private var bufferedEffect: PendingEffectCandidate? = null
    private var verificationBaseline: AccessibilitySnapshot? = null
    private var verificationIme = false
    private var retryNotice = false
    private var retryMessage = RETRY_MESSAGE
    private var originalAllowed = false
    private var originalIme = false
    private var directRetryStartedAt: Long? = null
    private var directRetryEpoch: Long? = null
    private var directRetryCompletedTap = false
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
        invalidatePending()
        diagnostics.teachingTransport = TeachingTransportDiagnostic()
        diagnostics.teachingCandidates = TeachingCandidateDiagnostic()
        diagnostics.directRetry = DirectRetryDiagnostic()
        retryNotice = false
        state = TeachingState.WAITING_FOR_TARGET; message = "Demonstrate in the selected app"
    }
    /** [foregroundChanged] is affirmative platform evidence of another foreground package; a missing root is not. */
    fun snapshot(snapshot: AccessibilitySnapshot?, keyboardVisible: Boolean? = null, foregroundChanged: Boolean = false) {
        if (!active) return
        if (now() - started > 300_000 || actions.size >= 200) { abort("Teaching session limit reached"); return }
        val s = session!!
        val gap = !foregroundChanged && (snapshot == null || (snapshot.incomplete && snapshot.sessionId == s.sessionId &&
            snapshot.targetPackage == s.targetPackage && snapshot.foregroundPackage == s.targetPackage))
        if (gap && state == TeachingState.WAITING_DIRECT_RETRY) {
            // Zero-action observation window: unavailable state is absence of evidence. Wait; never act or attribute.
            if (pendingExpired()) finishDirectFailure()
            return
        }
        // Pending relay: a gap is not an interruption. Wait within the 3 s bound; this path never acts or attributes.
        // At the deadline a completed tap takes the normal retry ladder; an unresolved transport falls through below.
        if (gap && (state == TeachingState.WAITING_AFTER || (state == TeachingState.FORWARDING_GESTURE &&
                (now() - waitStarted < 3_000 || completedTapPending())))) {
            // Evidence buffered before unknown state is stale; only a later usable capture may attribute.
            bufferedEffect = null
            if (now() - waitStarted >= 3_000) retryPending()
            return
        }
        if (snapshot == null || snapshot.incomplete || snapshot.sessionId != s.sessionId || snapshot.targetPackage != s.targetPackage ||
            snapshot.foregroundPackage != s.targetPackage) {
            val packageChanged = foregroundChanged ||
                (snapshot != null && (snapshot.foregroundPackage != s.targetPackage || snapshot.targetPackage != s.targetPackage))
            endDirectRetry(if (packageChanged) DirectRetryEnd.PACKAGE_CHANGE else DirectRetryEnd.STATE_CANCEL)
            if (!retainCompletedTap(latest,reviewPath = if (packageChanged) TeachingReviewPath.PACKAGE_CHANGE else TeachingReviewPath.SNAPSHOT_UNAVAILABLE)) {
                if (before != null) markRetryNotice(if (state == TeachingState.WAITING_DIRECT_RETRY) DIRECT_FAILURE else RETRY_MESSAGE)
                if (interactionPending()) unresolved = true
            }
            port.removeOverlay(); invalidatePending(); editing = null; editBefore = null
            settledInput = null; imeVisible = false
            state = TeachingState.PAUSED_FOREIGN_APP; return
        }
        val decision = SafetyGate.evaluate(snapshot,s.sessionId,s.targetPackage,epoch())
        if (decision != SafetyDecision.ALLOW) { finishBoundary(snapshot); return }
        if (state == TeachingState.FORWARDING_GESTURE) {
            latest = snapshot
            if (now() - waitStarted >= 3_000) retryPending()
            else if (dispatchStartedAt == null) {
                verificationBaseline = snapshot; verificationIme = keyboardVisible ?: imeVisible
            } else observeEffect(snapshot,keyboardVisible ?: imeVisible)
            return
        }
        if (state == TeachingState.WAITING_AFTER) {
            if (now() - waitStarted >= 3_000) { latest = snapshot; retryPending(); return }
            observeEffect(snapshot,keyboardVisible ?: imeVisible)?.let(::verifyPending)
            latest = snapshot; return
        }
        if (state == TeachingState.WAITING_DIRECT_RETRY) {
            latest = snapshot
            if (pendingExpired()) { finishDirectFailure(); return }
            observeEffect(snapshot,keyboardVisible ?: imeVisible)?.let(::verifyPending)
            return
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
        if (state in setOf(TeachingState.WAITING_FOR_TARGET, TeachingState.PAUSED_FOREIGN_APP)) {
            state = TeachingState.ARMING; message = if (retryNotice) retryMessage else "Ready"
        }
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
        val touched = fresh.nodes.filter { n -> p.x >= n.bounds.left && p.x <= n.bounds.right &&
            p.y >= n.bounds.top && p.y <= n.bounds.bottom }
        val hits = DemonstrationResolution.credible(action, touched)
        diagnostics.teachingCandidates = TeachingCandidateDiagnostic.from(touched,fresh.nodes)
        if (hits.size > 16) { abort("Too many overlapping actionable controls to review safely"); return false }
        candidates = hits.map { it.copy(siblingTexts = emptyList()) }
        before = fresh; kind = gesture.kind; originalAllowed = true; originalIme = imeVisible
        if (!port.removeOverlay()) { abort("Overlay removal failed"); return false }
        state = TeachingState.FORWARDING_GESTURE; retryNotice = false; message = "Processing…"; injectionDone = false; waitStarted = now()
        dispatchStartedAt = null; dispatchStartEpoch = null; dispatchAcceptedAt = null; callbackCompletedAt = null
        bufferedEffect = null; verificationBaseline = null; verificationIme = imeVisible
        val attempt = ++pendingGeneration
        val generation = token!!
        val exactSession = session
        port.relay(generation, gesture) { accepted ->
            if (token != generation || pendingGeneration != attempt || session != exactSession || !active || state != TeachingState.FORWARDING_GESTURE) return@relay
            diagnostics.teachingTransport = diagnostics.teachingTransport.copy(lastTeachingTransportResult =
                if (accepted) TeachingTransportResult.ACCEPTED else TeachingTransportResult.REJECTED)
            if (!accepted || now() - waitStarted >= 3_000) retryPending(completedOrRejected = true) else {
                // Legacy synchronous ports have no separate acceptance notification.
                if (dispatchStartedAt == null) { dispatchStartedAt = now(); dispatchStartEpoch = epoch() }
                dispatchAcceptedAt = dispatchAcceptedAt ?: now(); callbackCompletedAt = callbackCompletedAt ?: now()
                injectionDone = true
                verificationBaseline = verificationBaseline ?: before
                state = TeachingState.WAITING_AFTER
                bufferedEffect?.let(::verifyPending)
            }
        }
        return true
    }
    fun transportStarted(expectedToken: String, transport: TeachingTransport): Long? {
        if (!active || token != expectedToken || state != TeachingState.FORWARDING_GESTURE || now()-waitStarted >= 3_000) return null
        dispatchStartedAt = now(); dispatchStartEpoch = epoch(); dispatchAcceptedAt = null; callbackCompletedAt = null
        bufferedEffect = null; verificationBaseline = verificationBaseline ?: before
        diagnostics.teachingTransport = TeachingTransportDiagnostic(transport)
        return pendingGeneration
    }
    fun transportAccepted(expectedToken: String, generation: Long, accepted: Boolean) {
        if (!pendingMatches(expectedToken,generation) || dispatchStartedAt == null) return
        if (accepted) dispatchAcceptedAt = now() else bufferedEffect = null
        diagnostics.teachingTransport = diagnostics.teachingTransport.copy(lastTeachingTransportResult =
            if (accepted) TeachingTransportResult.ACCEPTED else TeachingTransportResult.REJECTED)
    }
    fun transportCallbackObserved(expectedToken: String, generation: Long) {
        if (pendingMatches(expectedToken,generation)) callbackCompletedAt = now()
    }
    private fun pendingMatches(expectedToken: String, generation: Long) = active && token == expectedToken &&
        pendingGeneration == generation && state == TeachingState.FORWARDING_GESTURE
    fun directRetryGeneration(expectedToken: String): Long? =
        if (active && token == expectedToken && state == TeachingState.WAITING_DIRECT_RETRY) pendingGeneration else null
    fun pendingSnapshotGeneration(expectedToken: String): Long? =
        if (active && token == expectedToken && (state == TeachingState.WAITING_DIRECT_RETRY ||
                (state == TeachingState.WAITING_AFTER && injectionDone && dispatchAcceptedAt != null && callbackCompletedAt != null)))
            pendingGeneration else null
    fun pendingSnapshotRemainingMs(): Long =
        ((if (directRetryStartedAt != null) DIRECT_RETRY_WINDOW_MS else 3_000) -
            (now() - (directRetryStartedAt ?: waitStarted))).coerceAtLeast(0)
    fun pendingSnapshot(expectedToken: String, generation: Long, expectedSession: AccessibilitySessionState.Active,
        snapshot: AccessibilitySnapshot?, keyboardVisible: Boolean, foregroundChanged: Boolean = false) {
        if (pendingSnapshotGeneration(expectedToken) != generation || session != expectedSession) return
        if (snapshot == null || snapshot.incomplete || snapshot.sessionId != expectedSession.sessionId ||
            snapshot.targetPackage != expectedSession.targetPackage || snapshot.foregroundPackage != expectedSession.targetPackage) {
            this.snapshot(snapshot,keyboardVisible,foregroundChanged); return
        }
        if (SafetyGate.evaluate(snapshot,expectedSession.sessionId,expectedSession.targetPackage,epoch()) != SafetyDecision.ALLOW) {
            finishBoundary(snapshot); return
        }
        this.snapshot(snapshot,keyboardVisible)
    }
    fun directRetrySnapshot(expectedToken: String, generation: Long, snapshot: AccessibilitySnapshot?, keyboardVisible: Boolean,
        foregroundChanged: Boolean = false) {
        if (directRetryGeneration(expectedToken) == generation) this.snapshot(snapshot,keyboardVisible,foregroundChanged)
    }
    private fun pendingAction() = when (kind) {
        GestureKind.LONG_PRESS -> ActionType.LONG_CLICK
        GestureKind.UP -> ActionType.SCROLL_FORWARD
        GestureKind.DOWN -> ActionType.SCROLL_BACKWARD
        GestureKind.TAP -> ActionType.CLICK
        else -> null
    }
    private fun observeEffect(snapshot: AccessibilitySnapshot, keyboardVisible: Boolean): PendingEffectCandidate? {
        val direct = state == TeachingState.WAITING_DIRECT_RETRY
        val start = (if (direct) directRetryStartedAt else dispatchStartedAt) ?: return null
        val startEpoch = (if (direct) directRetryEpoch else dispatchStartEpoch) ?: return null
        val baseline = verificationBaseline ?: return null
        val s = session ?: return null
        val observed = now()
        if (observed <= start || pendingExpired() || snapshot.capturedAtEpochMs <= startEpoch ||
            snapshot.snapshotId == baseline.snapshotId || snapshot.incomplete || snapshot.sessionId != s.sessionId ||
            snapshot.targetPackage != s.targetPackage || snapshot.foregroundPackage != s.targetPackage ||
            SafetyGate.evaluate(snapshot,s.sessionId,s.targetPackage,epoch()) == SafetyDecision.BLOCK) return null
        val type = pendingAction()
        if (type == null) {
            if (injectionDone && StateVerifier.changed(baseline,snapshot)) abort("Horizontal swipe has no safe replay mapping")
            return null
        }
        val effect = TeachingEffectVerifier.verify(type,DemonstrationResolution.credible(type,candidates),baseline,
            snapshot,verificationIme,keyboardVisible)
        val candidate = PendingEffectCandidate(snapshot,keyboardVisible,observed,pendingGeneration,token!!,s,effect,
            !direct && callbackCompletedAt == null)
        val old = bufferedEffect
        if (old == null || old.effect.result != TeachingEffectResult.VERIFIED ||
            (effect.result == TeachingEffectResult.VERIFIED && old.effect.selected == null && effect.selected != null)) bufferedEffect = candidate
        return candidate
    }
    private fun verifyPending(candidate: PendingEffectCandidate) {
        val direct = state == TeachingState.WAITING_DIRECT_RETRY
        if ((!direct && (!injectionDone || dispatchAcceptedAt == null || callbackCompletedAt == null || state != TeachingState.WAITING_AFTER)) ||
            candidate.generation != pendingGeneration || candidate.token != token || candidate.session != session || pendingExpired() ||
            candidate.observedAt <= ((if (direct) directRetryStartedAt else dispatchStartedAt) ?: return)) return
        val prior = before ?: return
        val baseline = verificationBaseline ?: return
        val snapshot = candidate.snapshot
        val type = pendingAction() ?: return
        val valid = DemonstrationResolution.credible(type,candidates)
        // Re-evaluate strict attribution, using evidence validated when it was observed within this attempt.
        val effect = TeachingEffectVerifier.verify(type,valid,baseline,snapshot,verificationIme,candidate.ime)
        if (effect.result != TeachingEffectResult.VERIFIED) {
            diagnostics.teachingTransport = diagnostics.teachingTransport.copy(lastTeachingTransportResult = TeachingTransportResult.EFFECT_UNVERIFIED,
                lastTeachingVerification = TeachingVerification.NONE)
            return
        }
        val selected = effect.selected ?: if (effect.evidence == TeachingVerification.AMBIGUOUS_VERIFIED) null
            else DemonstrationResolution.resolve(type, valid, snapshot.nodes)
        endDirectRetry(DirectRetryEnd.VERIFIED)
        diagnostics.teachingTransport = diagnostics.teachingTransport.copy(lastTeachingTransportResult = TeachingTransportResult.VERIFIED,
            lastTeachingVerification = effect.evidence, effectObservedBeforeCallback = candidate.beforeCallback)
        val container = prior.nodes.find { it.nodeId == selected?.parentNodeId }
        val anchors = prior.nodes.filter { it.parentNodeId == container?.nodeId && it.nodeId != selected?.nodeId &&
            it.visibleToUser && !it.password && !it.editable && !it.text.isNullOrBlank() }.take(4)
        val afterTarget = snapshot.nodes.singleOrNull { it.viewIdResourceName != null && it.viewIdResourceName == selected?.viewIdResourceName &&
            (it.selected == true || it.checked == true) && !it.password && !it.editable }
        actions.add(DemonstratedAction(type,candidates.toList(),selected,structural(prior.screenSignature),
            structural(snapshot.screenSignature),verified=true,container=container,anchors=anchors,
            selectedValueAfter=afterTarget?.text,context=context(prior.nodes,valid),
            collectionObserved=prior.nodes.any { parent -> parent.scrollable &&
                parent.className?.substringAfterLast('.') in setOf("RecyclerView","ListView","GridView") &&
                valid.any { n -> n.childIndexPath.size > parent.childIndexPath.size &&
                    n.childIndexPath.take(parent.childIndexPath.size) == parent.childIndexPath } }))
        latest = snapshot
        invalidatePending(); port.removeOverlay(); state = TeachingState.ARMING; retryNotice = false; message = "Ready"
    }
    fun transportCandidateMatches(expectedToken: String, current: UiNodeDescriptor): Boolean =
        active && token == expectedToken && state == TeachingState.FORWARDING_GESTURE && candidates.any { original ->
            original.packageName == current.packageName && original.className == current.className &&
                original.viewIdResourceName == current.viewIdResourceName && original.childIndexPath == current.childIndexPath &&
                original.bounds == current.bounds && original.text == current.text && original.contentDescription == current.contentDescription
        }
    /** Called synchronously by the service immediately before removing the processing guard. */
    fun relayDispatching(expectedToken: String, snapshot: AccessibilitySnapshot): Boolean {
        val s = session ?: return false
        if (!active || token != expectedToken || state != TeachingState.FORWARDING_GESTURE ||
            now() - waitStarted >= 3_000 ||
            SafetyGate.evaluate(snapshot, s.sessionId, s.targetPackage, epoch()) != SafetyDecision.ALLOW) return false
        verificationBaseline = snapshot
        verificationIme = imeVisible
        return true
    }
    fun prepareReview(): List<TeachingTargetReview> {
        check(active || state == TeachingState.REVIEWING)
        require(!unresolved) { "Unverified interaction was interrupted; re-teach the flow" }
        // Review itself can arrive before the pending verification deadline or next capture.
        if (completedTapPending()) {
            check(port.removeOverlay()); endDirectRetry(DirectRetryEnd.STATE_CANCEL)
            retainCompletedTap(latest,reviewPath = TeachingReviewPath.EXPLICIT_REVIEW)
        }
        check(before == null && editing == null) { "Wait for the gesture/text effect before stopping" }
        check(port.removeOverlay())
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
    fun effectReviews(): List<TeachingEffectReview> {
        check(state == TeachingState.REVIEWING)
        return actions.mapIndexedNotNull { i, action ->
            if (action.effectVerification == TeachingEffectVerification.NEEDS_USER_CONFIRMATION) TeachingEffectReview(i) else null
        }
    }
    fun confirmEffect(stepIndex: Int) {
        check(state == TeachingState.REVIEWING)
        val action = actions[stepIndex]
        check(action.effectVerification != TeachingEffectVerification.AUTOMATIC)
        actions[stepIndex] = action.copy(effectVerification = TeachingEffectVerification.USER_CONFIRMED)
    }
    fun discardEffect(stepIndex: Int) {
        check(state == TeachingState.REVIEWING)
        check(actions[stepIndex].effectVerification == TeachingEffectVerification.NEEDS_USER_CONFIRMATION)
        actions.removeAt(stepIndex)
    }
    fun review(command: String, kind: TerminalKind): Flow {
        prepareReview()
        val snapshot = latest ?: error("No target state")
        val result = TeachingCompiler.compile(command, session!!.targetPackage, actions.toList(), structural(snapshot.screenSignature), kind)
        state = TeachingState.REVIEWING; token = null; clearEvidence(); return result
    }
    fun stop() { endDirectRetry(DirectRetryEnd.STATE_CANCEL); port.removeOverlay(); state = TeachingState.STOPPED; token = null; clearEvidence() }
    fun directRetryWindowsRemoved() {
        if (active && state == TeachingState.WAITING_DIRECT_RETRY && diagnostics.directRetry.end == DirectRetryEnd.ACTIVE)
            diagnostics.directRetry = diagnostics.directRetry.copy(zeroWindowsConfirmed = true)
    }
    private fun endDirectRetry(reason: DirectRetryEnd) {
        if (state == TeachingState.WAITING_DIRECT_RETRY && diagnostics.directRetry.end == DirectRetryEnd.ACTIVE)
            diagnostics.directRetry = diagnostics.directRetry.copy(end = reason,
                elapsedMs = (now() - (directRetryStartedAt ?: now())).coerceAtLeast(0))
    }
    private fun abort(reason: String) { stop(); state = TeachingState.ERROR; message = reason }
    private fun invalidatePending() {
        pendingGeneration++; before = null; candidates = emptyList(); kind = null; injectionDone = false
        dispatchStartedAt = null; dispatchStartEpoch = null; dispatchAcceptedAt = null; callbackCompletedAt = null
        bufferedEffect = null; verificationBaseline = null
        directRetryStartedAt = null; directRetryEpoch = null; originalAllowed = false
        directRetryCompletedTap = false
    }
    private fun retryPending(completedOrRejected: Boolean = injectionDone) {
        if (!port.removeOverlay()) { abort("Overlay removal failed"); return }
        val s = session!!
        if (kind == GestureKind.TAP && (completedOrRejected || completedTapPending()) && originalAllowed && before != null && candidates.isNotEmpty() &&
            SafetyGate.evaluate(latest,s.sessionId,s.targetPackage,epoch()) == SafetyDecision.ALLOW) {
            // Preserve canonical intent evidence only. No physical gesture or coordinates survive here.
            directRetryCompletedTap = completedTapPending()
            pendingGeneration++; bufferedEffect = null; injectionDone = false
            dispatchStartedAt = null; dispatchAcceptedAt = null; callbackCompletedAt = null
            verificationBaseline = before; verificationIme = originalIme
            directRetryStartedAt = now(); directRetryEpoch = epoch()
            state = TeachingState.WAITING_DIRECT_RETRY; message = DIRECT_INSTRUCTION; retryNotice = false
            diagnostics.teachingTransport = TeachingTransportDiagnostic(TeachingTransport.DIRECT_PHYSICAL_RETRY,TeachingTransportResult.RETRY)
            diagnostics.directRetry = DirectRetryDiagnostic(entries = diagnostics.directRetry.entries + 1, end = DirectRetryEnd.ACTIVE)
            return
        }
        if (retainCompletedTap(latest,reviewPath = TeachingReviewPath.RETRY_INELIGIBLE)) { state = TeachingState.ARMING; return }
        invalidatePending(); state = TeachingState.ARMING
        markRetryNotice()
    }
    private fun interactionPending() = before != null || editing != null || state == TeachingState.CAPTURING_GESTURE
    private fun completedTapPending() = kind == GestureKind.TAP && before != null && originalAllowed &&
        ((state in setOf(TeachingState.FORWARDING_GESTURE,TeachingState.WAITING_AFTER) &&
        dispatchAcceptedAt != null && callbackCompletedAt != null) ||
            (state == TeachingState.WAITING_DIRECT_RETRY && directRetryCompletedTap))
    private fun retainCompletedTap(afterSnapshot: AccessibilitySnapshot?, directTimeout: Boolean = false,
        reviewPath: TeachingReviewPath): Boolean {
        if (!completedTapPending() && !(directTimeout && state == TeachingState.WAITING_DIRECT_RETRY &&
                kind == GestureKind.TAP && before != null && originalAllowed)) return false
        val s = session ?: return false
        val prior = before!!
        val valid = DemonstrationResolution.credible(ActionType.CLICK,candidates)
        if (valid.isEmpty()) return false
        // Review retains only the original safe semantic intent, never the unsafe/foreign screen's nodes.
        fun semantic(n: UiNodeDescriptor) = n.copy(bounds=NodeBounds(0,0,0,0),siblingTexts=emptyList())
        val options = valid.map(::semantic)
        val after = listOfNotNull(afterSnapshot,latest).firstOrNull { it.capturedAtEpochMs > (dispatchStartEpoch ?: directRetryEpoch ?: Long.MAX_VALUE) &&
            it.capturedAtEpochMs <= epoch() &&
            SafetyGate.evaluate(it,s.sessionId,s.targetPackage,it.capturedAtEpochMs) == SafetyDecision.ALLOW }
        actions.add(DemonstratedAction(ActionType.CLICK,options,options.singleOrNull(),structural(prior.screenSignature),
            after?.let { structural(it.screenSignature) },verified=false,
            context=context(prior.nodes,valid).map(::semantic),
            collectionObserved=prior.nodes.any { parent -> parent.scrollable &&
                parent.className?.substringAfterLast('.') in setOf("RecyclerView","ListView","GridView") &&
                valid.any { n -> n.childIndexPath.size > parent.childIndexPath.size &&
                    n.childIndexPath.take(parent.childIndexPath.size) == parent.childIndexPath } },
            effectVerification=TeachingEffectVerification.NEEDS_USER_CONFIRMATION))
        diagnostics.directRetry = diagnostics.directRetry.copy(reviewPath = reviewPath)
        invalidatePending(); markRetryNotice(EFFECT_REVIEW_MESSAGE)
        return true
    }
    private fun finishBoundary(snapshot: AccessibilitySnapshot) {
        endDirectRetry(DirectRetryEnd.SAFETY_CANCEL)
        if (!retainCompletedTap(snapshot,reviewPath = TeachingReviewPath.SAFETY_CANCEL)) {
            if (interactionPending()) unresolved = true
            if (before != null) markRetryNotice(if (state == TeachingState.WAITING_DIRECT_RETRY) DIRECT_FAILURE else RETRY_MESSAGE)
        }
        latest = snapshot; port.removeOverlay(); invalidatePending(); editing = null; editBefore = null
        settledInput = null
        state = TeachingState.WAITING_FOR_TARGET; message = "Boundary reached. Stop teaching for review."
    }
    private fun pendingExpired() = pendingSnapshotRemainingMs() == 0L
    private fun finishDirectFailure() {
        if (!port.removeOverlay()) { abort("Overlay removal failed"); return }
        endDirectRetry(DirectRetryEnd.TIMEOUT)
        if (retainCompletedTap(latest,directTimeout = true,reviewPath = TeachingReviewPath.DIRECT_TIMEOUT)) { state = TeachingState.ARMING; return }
        invalidatePending(); state = TeachingState.ARMING; markRetryNotice(DIRECT_FAILURE)
    }
    private fun markRetryNotice(text: String = RETRY_MESSAGE) {
        diagnostics.teachingTransport = diagnostics.teachingTransport.copy(lastTeachingTransportResult = TeachingTransportResult.RETRY,
            lastTeachingVerification = TeachingVerification.NONE, effectObservedBeforeCallback = false)
        retryNotice = true; retryMessage = text; message = text
    }
    private fun clearEvidence() { actions.clear(); latest = null; invalidatePending(); editing = null; editBefore = null; settledInput = null; imeVisible = false }
    private companion object {
        const val RETRY_MESSAGE = "Tap was not applied. Please try this step again."
        const val EFFECT_REVIEW_MESSAGE = "Effect not verified automatically — confirm this step during review."
        const val DIRECT_RETRY_WINDOW_MS = 4_000L
        const val DIRECT_INSTRUCTION = "Direct retry — tap the intended control until it responds."
        const val DIRECT_FAILURE = "Direct retry was not verified. Try the step again."
    }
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
        require(evidence.isNotEmpty() && evidence.size <= 200 && evidence.all {
            it.selected != null && (it.effectVerification == TeachingEffectVerification.USER_CONFIRMED ||
                (it.verified && it.effectVerification == TeachingEffectVerification.AUTOMATIC))
        }) { "Every effect and target must be explicitly resolved before saving" }
        val slots = mutableListOf<Slot>()
        var steps = evidence.mapIndexed { i, a ->
            val node = a.selected!!; require(!node.password)
            // Reviewed intent still needs a replay postcondition context, not teaching-time machine proof.
            val afterContext = a.after ?: if (a.effectVerification == TeachingEffectVerification.USER_CONFIRMED)
                (evidence.getOrNull(i+1)?.before ?: terminal).copy(anchorLabels=emptyList()) else null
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
                input = slot?.let { StepInput.SlotReference(it.id) }, expectedBefore = a.before, expectedAfter = afterContext,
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
        // One reviewed tap that completed the task is an app-independent "open this destination" intent.
        // The exemplar label is source evidence for cross-app grounding only; same-app replay keeps its concrete step.
        val single = evidence.singleOrNull()
        val destination = if (kind == TerminalKind.COMPLETION && slots.isEmpty() && single?.action == ActionType.CLICK)
            destinationLabel(single)?.let { GoalNode("destination0", GoalPredicate(GoalKind.DESTINATION_OPENED, SelectorValue.Literal(it)),
                allowedSkills = setOf(GenericSkill.OPEN_SEMANTIC_DESTINATION, GenericSkill.ASK_USER),
                clarification = "Which control opens the learned destination in this app?") } else null
        val learned = if (destination != null) listOf(destination) else semanticGoals + insertions
        val goals = learned + GoalNode("terminal", GoalPredicate(if (kind == TerminalKind.USER_HANDOFF) GoalKind.USER_HANDOFF_READY else GoalKind.TASK_COMPLETE),
            learned.map { it.id }, setOf(GenericSkill.ASK_USER))
        return Flow(id = UUID.randomUUID().toString(), name = command.take(160), description = "Reviewed physical demonstration",
            sourcePackage = pkg, intentExamples = emptyList(), slots = slots, concreteSteps = steps,
            canonicalUtterance = command, taskTemplate = TaskTemplate(goals, "terminal"), terminalCondition = TerminalCondition(kind, terminal))
            .also(FlowValidator::requireValid)
    }
    private fun destinationLabel(a: DemonstratedAction): String? {
        val n = a.selected ?: return null
        if (n.editable || n.password) return null
        fun safe(v: String?) = com.echoflow.ai.PrivacyProjection.safeText(v)?.trim()?.takeIf { it.isNotEmpty() }
        return safe(n.text) ?: safe(n.contentDescription) ?: a.context.filter { it.parentNodeId == n.nodeId && !it.editable && !it.password }
            .mapNotNull { safe(it.text ?: it.contentDescription) }.distinct().singleOrNull()
    }
}
