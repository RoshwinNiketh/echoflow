# Architecture

EchoFlow is a production-minded prototype for real-user teachable automation, not a
judge-specific script. Keep one Kotlin Android app module (minSdk 26), platform UI,
kotlinx.serialization, and plain AiProvider injection. No new runtime framework.

Packages remain accessibility, recording, flow, intent, replay, safety, storage,
reporting, speech, ai and util. Activity and service lifecycle shell exist; other
feature packages contain contracts or placeholders. No traversal, recorder, storage,
replay, networking, speech, synthesis or local inference is implemented.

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

The service declares window content, view IDs, relevant events and gesture capability
for future automation, but performs no capture or dispatch. Capability is not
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
