# Architecture

EchoFlow is a production-minded prototype for real-user teachable automation, not a
judge-specific script. Keep one Kotlin Android app module (minSdk 26), platform UI,
kotlinx.serialization, and plain AiProvider injection. No new runtime framework.

Packages remain accessibility, recording, flow, intent, replay, safety, storage,
reporting, speech, ai and util. The canonical snapshot engine and explicit observation
controls exist; other feature packages contain contracts or placeholders. No recorder,
storage, replay, networking, speech, synthesis or local inference is implemented.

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
