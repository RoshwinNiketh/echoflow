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

EchoFlowAccessibilityService checks active session, exact event package, supported
event type and a bounded 300 ms coalescer before requesting rootInActiveWindow. It supplies a
capture-scoped AndroidSnapshotNode adapter to AccessibilitySnapshotEngine. The engine
checks root/window/subtree package and traverses depth-first with a bounded stack.
Only the service/adapter access Android roots and child handles; no downstream consumer
may walk platform nodes. No event or node handle enters an asynchronous queue.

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

Foreign-package CONTENT is never captured. Foreign events instead publish sanitized
PACKAGE_MISMATCH metadata (session, expected/observed package, timestamp and trigger),
including when returning to EchoFlow itself. Unknown/malformed package metadata becomes
null. This is a conservative context-invalidation signal, not proof of foreground from
an arbitrary background event. currentSnapshot becomes null and historical complete
data is explicitly not-current. ROOT_UNAVAILABLE remains distinct. A context revision
rejects target captures already in flight when the transition is observed. Returning
to the target permits fresh target snapshots. Diagnostics label historical metrics.

The coalescer owns one pending metadata request and one cancellable timer. The first
event captures promptly; events within 300 ms replace pending metadata without moving
the due time. One trailing capture samples the current tree. WINDOW_STATE_CHANGED
preempts ordinary content work immediately. Stop/restart cancels timers; session UUID,
timer ticket and context revision guard callbacks already dequeued. No event/node
objects are queued and no sleep occurs. Foreign transitions cancel pending work.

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
Returned trace/action/anchor collections are defensive immutable copies. Only the latest
diagnostic enum is retained. Resource/class/path/bounds are evidence, not durable replay
selectors. Snapshot-local IDs never become persistent selectors.

The service never reads event.text or source text/contentDescription for teaching.
Password-classified source/event/canonical target input is omitted. Even ordinary text
is not copied: target text/description/siblings and signature label anchors are absent;
SET_TEXT uses only the constant [REDACTED]. Existing canonical snapshots can still
contain ordinary visible text locally. No raw trees or traces are persisted or sent.
