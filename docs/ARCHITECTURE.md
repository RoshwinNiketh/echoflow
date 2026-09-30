# Architecture

EchoFlow keeps one Kotlin app module, platform widgets, minSdk 26, SDK 35 and
kotlinx.serialization. Domain coordinators use plain ports. No DI, additional modules,
Compose, private app API or app-specific execution policy is present.

## Three layers

**ConcreteFlow** is Flow v3's `concreteSteps`, scoped to `sourcePackage`. Reviewed
selectors use resource IDs, descriptions, text, container/anchor criteria and scoped
ordinals. Same-app replay validates before-state, deterministically resolves current
nodes, reacquires them synchronously and verifies after-state. Paths and snapshot IDs
are transient reacquisition hints, never persisted selectors.

**TaskTemplate / GoalGraph** describes typed conditions and dependencies, with a
terminal goal and skill allowlists. It contains no second source-app navigation list.
The deterministic compiler emits only evidenced input/selection conditions and a
terminal goal; navigation gestures do not manufacture semantic goals. Many real tasks
need reviewed semantic enrichment before cross-app execution can do more than ask.

**SkillLibrary** grounds conditions against the current destination UI. Implemented
skills include input into a unique editable field, exact visible option/destination/entity
selection, and a uniquely scoped numeric increment/decrement region. Values are bounded
and effects verified. Missing prerequisites, unknown values, ambiguous controls or
unverifiable goals ask the user. Unsupported skill enums are model vocabulary, not
claims that all those skills execute. No source selectors are consumed in this mode.
Same-app changed synthesized parameters stay in ReplayCoordinator, with goal-bound
insertion before an observed compatible concrete step. Unique structural scope and
verified predicates bound each skill; no compatible state means a question. Separate
semantic/cross-app mode ignores source insertion metadata and source selectors.

## Platform ownership and lifetime

EchoFlowAccessibilityService alone owns platform roots/windows, overlay, gestures and
node/global actions. AccessibilitySnapshotEngine remains the single canonical walker,
with its existing node/depth/time/text/context budgets, immutable normalized snapshots,
capture-time redaction and exact-session publication invalidation. Raw snapshots have
no serialization, persistence or network adapter. The legacy event recorder remains
for regression coverage but is not started by the production teaching UI.

TargetWindowOwner reads only package metadata of the active root. A verified target
window ID may be recovered beneath accessibility overlay or input-method windows.
An active foreign application cannot authorize target recovery. Window IDs are
session-local; root/window handles are released synchronously. No arbitrary foreign
window contents are traversed. A bounded current path reacquisition for action is not
a second walker: the full safety capture still uses the canonical engine.

EchoFlowRuntime holds process-local coordinators and the transactional repository.
Process restart loads reviewed flows and finished reports, never an active observation,
teaching session or run. Handler scheduling is condition-driven, every 150 ms only
while automation is active. Global run deadline is 30 seconds; teaching is at most five
minutes/200 actions, with three-second gesture-effect waits. There are no blocking
workflow sleeps. UUID tokens/generations reject old callbacks; cancellation is idempotent.
An already accepted platform gesture cannot be retracted, but no later action is authorized.

## Physical teaching

Explicit target/session -> fresh BEFORE snapshot -> bounded physical gesture -> bounded
candidate set -> remove accessibility overlay and check absence -> main-loop boundary ->
fresh safety capture -> relay -> transport callback -> fresh AFTER state -> verified
semantic evidence -> re-arm. Overlapping nodes do not block forwarding; unresolved
semantic candidates enter human-readable target review before draft compilation.
Containment and newly focused/selected/checked evidence can resolve overlaps locally.
Coordinates/paths are transient and cleared.
Tap, long press and vertical swipe replay are supported; horizontal swipes have no safe
replay mapping and abort. Multitouch, unsafe edges, magnification and unsupported display
state fail closed. Overlay interception suspends on foreign context or any visible IME.

Text comes only from focused ordinary editable nodes in canonical snapshots, debounced
at 600 ms with a two-second burst bound. Sensitive text is never inspected. Settled
values may become reviewed safe demonstrated slots. IME_ACTION inference requires
observed IME disappearance, a settled ordinary value, exposed ACTION_IME_ENTER, changed
structural target state and the submitted value visible in a noneditable target node.
Keyboard disappearance alone is insufficient. This inference requires device validation.

Stopping produces a deterministic draft; Save/Discard is explicit. The draft contains
steps, input slots, evidenced goals and a learned structural completion/handoff pattern.
Raw semantic evidence and snapshots are discarded after compilation, not persisted.
Ambiguity requires explicit confirmation; interrupted unverified evidence is rejected.

## Execution and safety

ReplayCoordinator tracks WAITING_FOR_TARGET, RUNNING, WAITING_POSTCONDITION and terminal
states. Every step uses current complete evidence and SafetyGate before dispatch.
ServiceActionExecutor repeats the gate on a fresh canonical capture, verifies active
token/session, follows the selected current path, checks package/class/resource/bounds/
semantic state, performs one supported accessibility action and releases handles.
Click/long-click gesture fallback derives coordinates from fresh node bounds; there is
no saved coordinate execution. IME_ACTION is API 30+ only with exposed platform support.
Scroll currently requires semantic accessibility support; unsupported scroll fallback fails.

SafetyGate blocks stale/incomplete/unreadable/wrong-context state, recognizes password
input types/data-sensitive flags and generic authentication/OTP/payment semantics, and
stops on the learned handoff boundary. A learned terminal yields COMPLETED_TO_BOUNDARY
with a non-dispatched boundary marker. An unrelated authentication screen yields ASKED_USER.
Changed state skips discriminating satisfied postconditions or asks a relevant question;
no destructive resets or unbounded recovery loops exist. Equal before/after structural
patterns cannot alone verify a click; observed target state must change.

## AI, storage and UI

AiProvider is the domain boundary. Firebase SDK imports occur only in GeminiAiProvider.
Intent routing is deterministic first, then optional cloud structured intent matching.
Strict decoding and local flow/slot/choice validation precede running. Missing Firebase
config, invalid output or unavailable synthesis/grounding produce explicit unavailable
results. PrivacyProjection is the sole model-facing UI/intent projection: bounded safe
labels, local candidate IDs and semantic roles, no raw bounds, paths, editable text,
event history or full snapshot. No AI result calls the platform port directly.

FlowRepository uses Android AtomicFile as a small transactional alternative to DataStore.
The versioned strict envelope stores at most 100 validated Flow v3s and 20 finished,
redacted RunLog v2s. Unsupported/missing versions, malformed input and false boundary
reports are rejected. No migration or automatic corrupted-data overwrite exists.

MainActivity provides command/transcript review, microphone permission handling,
explicit target picker, Run/Teach, teaching review/save/discard, cancellation, initial
slot clarification, flow selection/deletion, last run and an advanced metrics view.
Mid-run clarification does not yet retain/resume a continuation: restore state and rerun.
VisualFallbackPolicy models eligibility only. No screenshots are captured or persisted.
