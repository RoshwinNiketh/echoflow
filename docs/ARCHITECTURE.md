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
It captures only during an explicit session and performs no dispatch. Capability is not
authorization. No INTERNET or microphone permission exists; backup is disabled.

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

Foreign-package CONTENT is never captured. Event package alone no longer proves
foreground departure. TargetWindowPolicy consumes safe window IDs/types/active/focused
flags and root package identity, not window titles or UI content. A unique usable
target application context preserves the current repository during benign foreign
notifications. Another active/focused application (including EchoFlow) publishes a
sanitized PACKAGE_MISMATCH with observedPackage null; no foreign identity is retained
by teaching. Uncertain/missing/ambiguous metadata publishes WINDOW_UNAVAILABLE. Both
invalidate current teaching context and pending correlation; confirmed departure also
increments the observation revision. Historical successful snapshots never become
current by implication. Only a new complete target capture restores recording.

The service prefers the active target root when window metadata agrees. If the active
root belongs to an IME/accessibility overlay, it may select the unique focused target
APPLICATION window instead. Background targets behind another foreground app are
rejected. Unclassified system windows and multi-window ambiguity fail closed. At most
32 windows are examined. Only active/focused application roots are package-probed;
foreign roots are never passed to the walker or read for text/children/description.
All handles are released in the synchronous scope, even on failure. API 33+ identity
probes request no node prefetch; older APIs use their available root getter. The node
adapter's close is idempotent so service-scope and walker cleanup can safely overlap.
This is a single-target selector, not a multi-app collector. Window probing has extra
synchronous IPC cost not included in walker metrics and needs device measurement.
See [Android window types, focus and active-window semantics](https://developer.android.com/reference/android/view/accessibility/AccessibilityWindowInfo).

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
A current, complete target snapshot arms recording. Missing/partial/foreign context
flushes safe pending evidence and waits again. Observation stop/restart finalizes the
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
Distinct actions, Stop and context/session changes flush safe pending evidence. Click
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
editable. Different candidates, ambiguous/unresolved nearby signals, additional distinct
clicks, context loss or session changes fail closed. The whole window closes before
acceptance so later competition can veto it. A single service timer rechecks window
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
the episode. No focus/selection signal means no fallback.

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
CONTEXT_LOSSES counts unavailable episodes; window classification/recovery counters
count metadata observations, not physical transitions or keyboard invocations.
