# Architecture

EchoFlow is a production-minded prototype for real-user teachable automation, not a
judge-specific script. Keep one Kotlin Android app module (minSdk 26), platform UI,
kotlinx.serialization, and plain AiProvider injection. No new runtime framework.

Packages remain accessibility, recording, flow, intent, replay, safety, storage,
reporting, speech, ai and util. The canonical snapshot engine and explicit observation
controls and an in-memory teaching recorder exist; other feature packages contain
contracts or placeholders. No storage, replay, networking, speech, synthesis or local
inference is implemented.

Planned path: explicit teaching → minimized trace → typed draft → user review →
persistent Flow. Intent matching receives only FlowSummary and SlotSummary, never
full flows or UI metadata. Matching yields MATCH, CLARIFY or UNKNOWN. CLARIFY retains
resolved values and missing slots; a future execution segment can retain a
RunContinuation with the next step and clarification, then revalidate before resuming.

Flow separates purpose (StepRole) from variability (StepBinding). Slot boundStepIds
represent demonstrated substitution; SlotSynthesis requests bounded undemonstrated
actions such as quantity steppers and saved-address rows. Schemas do not implement
these algorithms. Selectors express container, semantic anchor, ordinal and literal
or slot values. Deterministic resolution precedes semantic/AI fallback. Paths and
snapshot node IDs are never assumed durable selectors.

AiProvider is replaceable; GeminiAiProvider remains a non-networking stub. All AI
outputs are typed untrusted proposals requiring strict parsing and local semantic
validation. Never execute raw model text or relax parsing to accommodate poor output.

## Future mandatory safety requirements

- Package allowlisting and an active target package for capture and every action.
- Explicit recording/execution state; no automatic action outside an active flow.
- Bounded node traversal, bounded action/retry loops, and a stuck deadline within
  30 seconds for T10 (not merely a separate timeout for each retry).
- Independent local credential gate before every dispatched action, including
  gestures, node actions and global actions; fail closed on unreadable/unknown state.
- No taps on payment, OTP, password or authentication screens. Hand control to user.
- User-visible active, paused and hand-off state; explicit cancellation and safe resume.
- No background persistence of raw sensitive UI data. No raw tree transmission;
  only explicitly minimized/redacted data may be considered for AI.
- Learned flows must eventually persist with versioning, deletion and privacy policy.

The service declares window content, view IDs, relevant events and gesture capability.
It captures only during an explicit session. Dispatch is limited to the explicitly
opted-in debug one-shot physical-tap experiment described below; snapshot and recorder
paths never dispatch. Capability is not authorization. No INTERNET or microphone
permission exists; backup is disabled.

Inspectable learned steps do not imply manual confirmation before every replay step.
requiresUserConfirmation defaults false and is independent of the mandatory credential
gate. Teaching confirmation (T1) and ambiguity clarification (T13) are separate from
unattended replay (T2).

Reporting distinguishes COMPLETED (ordinary task completion), COMPLETED_TO_BOUNDARY
(successful completion up to credential boundary), ASKED_USER (paused segment),
STUCK, FAILED and CANCELLED. StopReason and stoppedAtStepId explain why/where; a
boundary-blocked step is NOT_DISPATCHED, never falsely marked performed.
These are contracts, not implemented safety or reporting behavior.

## Canonical observation subsystem

AccessibilityService is the only owner of the platform accessibility connection.
Other EchoFlow subsystems consume immutable normalized snapshots.

EchoFlowAccessibilityService checks the active session and usable target-application
window metadata before events can authorize teaching evidence. Target events then use
the existing bounded 300 ms capture coalescer. Each capture revalidates the window and
supplies a capture-scoped AndroidSnapshotNode to AccessibilitySnapshotEngine. This is
still the only tree walker; root/window/subtree package checks and bounded depth-first
traversal remain unchanged. No platform event/node/window enters an async queue.

AccessibilitySessionController serializes start/stop/publication with one monitor.
Capture does not hold this monitor. Each activation gets a new UUID; checks during
traversal and at publication discard stopped/replaced captures. Stop clears the
repository; process restart begins IDLE. onInterrupt/onUnbind/onDestroy also stop.
The engine serializes captures separately, preventing concurrent walks on one engine.

SnapshotRepository is synchronized, keeping latest result and last complete snapshot,
at most two bounded snapshots when the latest is partial. It has no persistence.
Failure results explicitly distinguish inactive, mismatched, unavailable root/window
and error; partial data is TRUNCATED with reasons. Last complete data is historical,
never evidence that a failed/partial current capture is complete.

Foreign-package CONTENT is never captured. Event package alone does not establish
foreground departure. rootInActiveWindow package identity is authoritative: an active
target root is CURRENT without enumerating other application roots. Its nonnegative
window ID is cached with the observation session ID and expected package. Replacement,
Stop and confirmed departure clear this one-entry cache; it never persists.

When the active root is foreign, TargetWindowPolicy uses only matching window ID/type/
active/focused metadata. A consistent foreign APPLICATION foreground root is DEPARTED,
including EchoFlow. Missing/contradictory metadata is UNCERTAIN, not proof of departure.
If the active root is an INPUT_METHOD or ACCESSIBILITY_OVERLAY, only the cached target
window ID may be selected from the bounded (maximum 32) metadata list. Its root ID and
package must be reverified. Other application roots are never scanned/probed. Cached
ownership mismatch or an absent cached window fails closed. An active target root
cannot be overridden by another application's stale active/focused flags.

Confirmed departure publishes sanitized PACKAGE_MISMATCH (observed package null) and
immediately invalidates pending correlation. UNCERTAIN publishes WINDOW_UNAVAILABLE,
so no new action may use the repository while uncertain. The recorder preserves only
bounded structural click/editing state for a configurable **400 ms grace** (maximum
500 ms), with no extension from repeated uncertain samples. A fresh complete current
same-session target snapshot within grace permits resumption. Expiry invalidates the
retained evidence and closes the existing text burst. Historical success is never
reinstated as current. The existing single correlation timer also bounds grace; it may
request one coalesced recovery capture when target context returns. There is no capture
polling loop. Real target content/focus events continue to drive recovered-root captures.

All root/window handles remain synchronous and are released on every path. API 33+
identity probes request no node prefetch. Foreign roots receive only active-root or
cached-root identity checks, never UI text/description/child traversal. The node adapter
has idempotent close. Window probing adds synchronous IPC outside walker metrics and
requires physical measurement. See [Android window metadata](https://developer.android.com/reference/android/view/accessibility/AccessibilityWindowInfo).

The coalescer owns one pending metadata request and one cancellable timer. The first
event captures promptly; events within 300 ms replace pending metadata without moving
the due time. One trailing capture samples the current tree. WINDOW_STATE_CHANGED
preempts ordinary content work immediately. Stop/restart cancels timers; session UUID,
timer ticket and context revision guard callbacks already dequeued. No event/node
objects are queued and no sleep occurs. Confirmed/uncertain context loss cancels pending work; benign foreign noise does not.

Protective defaults are 2,000 nodes, 4,000 child fetches, depth 24 and a 500 ms
cooperative deadline. Limits are not pruning substitutes: pruning follows collection
of as complete a bounded tree as possible. A 1,200-node fixture verifies count budgets
only; the provisional time budget requires physical-device tuning.

Nodes receive deterministic traversal IDs (n0, n1, ...) local to a snapshot UUID.
Parents reference normalized nodes; paths are observational, never durable selectors.
All published collections are defensive unmodifiable copies; Android objects never
appear in snapshot models. Snapshots deliberately have no serialization/network adapter.
The existing AiProvider is untouched. Future AI requires its own minimized/redacted view.

Passwords are classified before reading text using isPassword and recognized text/web/
visible/number password input types. Text and description are omitted; normalized
password remains true. Siblings derive only from sanitized, visible direct siblings,
nearest first with lower-index ties, distinct and bounded. Ordinary non-password
text remains local/transient and can still be private. No raw text is logged/displayed.

Pruning retains useful visible nodes plus observed ancestors; signatures sort/deduplicate
candidate IDs/labels and reject editable, password and obvious numeric/time-like labels.
The diagnostics fingerprint supports comparison but is not proof of stable identity.
These generic policies require F2/F3/F7 measurement; no app-specific rules exist.

API 26–32 handles are recycled in finally-based cleanup; on API 33+ references are
simply released because pooling was discontinued and recycle is deprecated/no-op.
See [Android AccessibilityNodeInfo](https://developer.android.com/reference/android/view/accessibility/AccessibilityNodeInfo#recycle())
and [InputType flags](https://developer.android.com/reference/android/text/InputType).
Limits, deadline caveats and metric definitions are in METRICS.md. Android IPC cannot
be preempted by the traversal budget. No action is dispatched by any snapshot path.

## Teaching recorder

RecordingSessionController is a synchronized, memory-only consumer of canonical
snapshots. It owns no Android connection, event, node or tree walker. The service
copies source package/resource ID/class/bounds/clickable/editable/sensitive flags
synchronously through its existing node adapter, closes the source handle, then
delivers RecordingEvent before asking the unchanged CaptureCoalescer for a snapshot.
The service forwards capture publication results afterward. Foreign context results
are forwarded without accessing a foreign event source.

States: IDLE → WAITING_FOR_TARGET_SNAPSHOT → RECORDING → STOPPED. Starting teaching
requires an exact active observation binding and may occur while EchoFlow is foreground.
A current, complete target snapshot arms recording. Partial/confirmed foreign context
flushes safe pending evidence and waits again; transient uncertain-window context uses
the bounded grace described above. Observation stop/restart finalizes the
bound trace and stops recording; it never follows another observation session. A new
teaching Start replaces the previous trace. Process death discards all recording state.

CLICK, SET_TEXT and SCROLL_UNKNOWN are the only demonstrated action types produced.
Window events are state signals only. No BACK, long-click or scroll direction is
inferred. The pure resolver first requires package/visibility, then exact resource ID
and class (bounds disambiguate repeats). Without an ID it requires unique class/bounds/
clickable/editable agreement. Missing IDs do not fall back to a different ID. Ambiguous,
missing and sensitive targets produce bounded diagnostic codes, not guessed actions.

Before evidence is the repository's current SUCCESS snapshot for the same session,
target and foreground package, observed before post-event capture. Its capture time
must not be newer than the event's received time. Historical and partial data are
rejected. Traces retain a structural projection of that real ScreenSignature: package,
window class and observed resource anchors; all label anchors are omitted for privacy.
This is not a fabricated screen signature, nor a guarantee of exact pre-gesture state.

After evidence attaches only to the latest waiting action/burst from a new, current,
complete same-session capture, with matching context revision and a timestamp at least
as new as the last burst event. A distinct action before capture leaves earlier after
evidence unknown. Context loss, omission or stop invalidates waiting associations.
No historical/stale capture can populate screenAfter.

One pending text/scroll burst and one after-association are retained. Quiet thresholds
are 600 ms text / 350 ms scroll; maximum burst spans are 2,000 / 1,000 ms. Expiry is
evaluated on input, capture publication and status reads (no independent timer/queue).
Distinct actions, Stop, confirmed departure, grace expiry and session changes flush safe pending evidence. Click
duplicates require the same structural target and identical platform event timestamp
within 100 ms; real rapid clicks with different timestamps remain distinct.

At most 200 logical actions (configurable); overflow stops with ACTION_LIMIT_REACHED.
Returned trace/action/anchor collections are defensive immutable copies. The latest diagnostic enum and fixed saturating counters are retained, with no event history. Resource/class/path/bounds are evidence, not durable replay
selectors. Snapshot-local IDs never become persistent selectors.

The service never reads event.text or source text/contentDescription for teaching.
Password-classified source/event/canonical target input is omitted. Even ordinary text
is not copied: target text/description/siblings and signature label anchors are absent;
SET_TEXT uses only the constant [REDACTED]. Existing canonical snapshots can still
contain ordinary visible text locally. No raw trees or traces are persisted or sent.


## Teaching interaction correlation

TeachingInteractionCorrelator is pure Kotlin, owned by RecordingSessionController.
It has no Android references, persistence, network calls or dispatch. Focus/selection
remain non-actions: the service now copies their TARGET-only structural sources and
requests a canonical coalesced snapshot. No event/source text or description is read.
TeachingSourcePolicy rejects foreign and sensitive source inspection before the getter.

Click state: EMPTY -> PENDING -> accepted, ambiguous, timed out or cancelled. There is
one pending null-source click and at most two recent structural focus/selection signals.
Overflow poisons the overlap window rather than evicting competing evidence. The direct
sourced-click path is preferred. A pending click requires a complete current before
snapshot; candidates on either side must be within **400 ms** (configurable, maximum
500 ms) in AccessibilityEvent.eventTime/notificationTime, with bounded receipt lifetime.
Unique resolution uses the original bounded before structure, never a later tree as a
fabricated before. The node must be visible, enabled, non-sensitive and clickable or
editable. Different candidates, ambiguous/unresolved nearby signals, additional source-less
clicks, confirmed context loss or session changes fail closed. Normally the entire
window closes before acceptance. A later uniquely resolved demonstrated direct action,
or proven editable fingerprint change, can instead close the window early: append a
unique valid CLICK before that later action. No candidate or ambiguity means omission,
not inference. Same-notification sourced clicks retain the preferred direct path. A single service timer rechecks window
context before polling; callbacks more than one additional window late time out. Timers
hold no event, snapshot or platform handle; Stop/restart clears the correlator so old
work cannot publish. Direct/correlated clicks use the same duplicate suppression.

Editing state: EMPTY -> ACTIVE unique editable focus/selection episode -> changed
snapshot evidence or invalidation. A complete initial target snapshot supplies the
baseline; each later complete snapshot must uniquely resolve the same structural
identity. Snapshot-local nodeId is not identity. The episode expires after **2,000 ms**
without focus/change evidence and has a **10,000 ms** maximum, both configurable. A
changed state alone without this episode never creates an action. Null text is unknown,
not empty. Incomplete, sensitive, ambiguous, departed or stale-session evidence clears
the episode; a single WINDOW_UNAVAILABLE sample instead uses the bounded grace above. No focus/selection signal means no fallback.

Each teaching Start generates a random 256-bit key. HMAC-SHA-256 fingerprints ordinary
editable node.text transiently from the canonical snapshot; only the digest, structural
metadata, snapshot IDs and label-free signatures survive the callback. Password/input-
type guards run before any fingerprint. Temporary UTF-8 bytes are cleared; the key is
cleared on close. No fingerprint/key enters traces, UI, diagnostics, serialization or
logs. This does not claim secure JVM memory erasure or detect mislabeled credentials.

Changed editable state produces SET_TEXT with [REDACTED], real before and after
structural signatures. It shares the existing 600 ms quiet / 2,000 ms maximum text
burst path with direct text events. A direct event suppresses the next matching
fallback update. Conversely, direct text notifications for a state already covered
by fallback in the current editing episode are coalesced even after the burst flush;
if they signify new input, the next changed complete snapshot supplies that evidence.
This avoids duplicating direct and fallback signals without inspecting event.text.

Diagnostics add fixed focus/selection source/resolution counts, click pending/correlated/
ambiguous/timeout/cancelled counts, editable episode/change/fallback/overlap/sensitive
counts, and foreign-context/window-recovery counts. Existing action pipelines describe
the direct path: OMIT_SOURCE can coexist with a later correlated click acceptance.
Correlation acceptance/coalescing counters report the final fallback path separately.
CONTEXT_LOSSES counts unavailable episodes. Recovery/uncertain counters count metadata
observations; confirmed departure counts entry into PACKAGE_MISMATCH. None measures
keyboard invocations or physical gestures.


### Editing-related scroll noise correction

A target VIEW_SCROLLED remains counted but does not produce SCROLL_UNKNOWN while a
valid unique editable episode is active. Suppression does not clear pending click or
text-burst state. Epoch/session/revision, complete-current snapshot, editable identity,
visibility/enabled state and password guards remain required. Expiry, actual focus
movement to a non-editable control, or a distinct demonstrated boundary restores the
normal scroll path. Non-editable VIEW_SELECTED suggestion churn alone is not proof
that editable focus moved. This generic rule has no app IDs/classes and is not full
B1 noise rejection; a real scroll while editing can also be omitted.

Additional fixed counters: ACTIVE_TARGET_ROOT_ACCEPTED, CACHED_TARGET_WINDOW_RECOVERED,
TRANSIENT_UNCERTAIN_SUSPENDED, UNCERTAIN_GRACE_EXPIRED, SCROLL_SUPPRESSED_DURING_EDITING,
CLICK_FINALIZED_AT_ACTION_BOUNDARY and EDITABLE_TEXT_UNAVAILABLE. Existing generic
summary rendering displays them without new UI structure. The confirmed-departure
counter now increments on transition to PACKAGE_MISMATCH rather than every repeated
foreign notification; recovery counters still count successful metadata probes.

## EXPERIMENT: one-shot accessibility-overlay tap proxy

The `exp/teaching-overlay-proxy` branch starts at d9ebce8. It does not import the
system touch-boundary or TouchInteractionController experiments. The owner rejected
TouchInteractionController because Zomato's visible UI differed with the probe enabled;
physical UI fidelity was not proven. The accessibility-overlay alternative is under
evaluation, not established as behaviorally transparent.

Only EchoFlowAccessibilityService owns WindowManager, the transparent View touch
callback and gesture dispatch. The Activity sends arm/cancel commands and reads safe
DTOs through OverlayProxyControl; it never owns an overlay. The pure OverlayTapProxy
coordinator uses small platform/scheduler ports; ProxyPointResolver and structural
comparison operate only on normalized snapshot data. No extra tree walker exists.

A debuggable build, API 30+, explicit unchecked opt-in and active observation are
required. minSdk stays 26. Teaching and the proxy are mutually exclusive: a temporary
recorder reservation prevents Start Teaching until the proxy finishes, and an active
teaching session prevents arming. A stopped trace remains unchanged. Existing recorder
correlation, credential plans, Flow/RecordedTrace and AI schemas remain unchanged.

Arming waits for a complete CURRENT exact-target same-session snapshot before adding
an overlay, allowing the user to switch from EchoFlow normally. Waiting is included in
one non-extending 30-second lifetime. The window uses TYPE_ACCESSIBILITY_OVERLAY,
FLAG_NOT_FOCUSABLE | FLAG_LAYOUT_IN_SCREEN, transparent/translucent pixels,
SOFT_INPUT_ADJUST_NOTHING and cutout mode NEVER. It is hidden from accessibility,
contains no visual payload, and consumes the original physical sequence.

A single pointer DOWN/UP must stay within ViewConfiguration touch slop and 700 ms;
movement, cancellation, multiple pointers, malformed sequences or context loss abort.
Only the default display's safe interior is supported. IME visibility, magnification,
rotation/display changes and system gesture/bar/cutout regions fail closed. A valid
point is resolved before confirmed immediate window removal. Only then is one 60 ms
GestureDescription dispatched; coordinates are cleared after gesture construction.
There is no retry or pass-through of the original tap. Removal failure prevents
injection, attempts non-touchable/removal cleanup, and disables the service as a last
resort. Unconfirmed cleanup blocks re-arming.

Resolution requires exact package, visible/enabled nodes and containing bounds. It
prefers editable/clickable nodes, then other actionable nodes, with deterministic
nested descendant preference. Unrelated overlaps are ambiguous. Sensitive candidates
are never retained. Ambiguous, unresolved or sensitive taps may still be forwarded
once for the explicitly authorized physical-fidelity experiment; this is not a general
execution or credential-safety mechanism and creates no RecordedAction.

Before evidence is a minimized structural projection of a complete current snapshot.
Only a completed gesture callback schedules a 200 ms settle delay, then requests a
capture through the existing CaptureCoalescer. After evidence requires a fresh snapshot
beyond the request-time snapshot-ID fence, complete and current for the same target
and session. A two-second callback/after deadline and the overall lifetime bound the
wait. Cancellation, rejected dispatch or unknown/foreign context cannot establish
successful after evidence. Late callbacks are invalidated by a generation token.

Comparison reports screen/tree change, unique focused/editable-focused nodes after,
and newly present editable nodes. Input focus is a nonserialized snapshot sidecar;
no persisted schema changes. Safe candidates retain package/resource ID/class,
clickable/editable flags and child path, without bounds, labels or descriptions.
Coordinates exist only in the pending tap and temporary gesture construction, never
in DTOs, UI, traces, logs, serialization, storage or network. Platform event objects
remain callback-scoped. Diagnostics are fixed counters and one safe result, lost on
process death. F6 remains NOT PASSED; Samsung T1-T14 remain NOT TESTED.
