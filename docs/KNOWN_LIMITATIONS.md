# Known limitations

The canonical observation engine is implemented, with JVM fixture coverage and build/
lint checks. The project owner reports physical snapshot feasibility on YouTube, Chrome,
Zomato and Amazon; see PROJECT_STATUS.md. Recorder event fidelity (F6), selector
stability (F3), credential detection (F8), bonuses and Samsung T1–T14 are not validated.

- No production replay/action dispatch (the debug tap-proxy exception is described below), synthesis, persistence/database, speech, network,
  Gemini client, local inference, screenshots or cross-app workflow generalization.
- No credential/payment/OTP detector or enforcement gate. Password flags and recognized
  input types are redacted; a mislabeled custom widget or a mirrored secret in an
  ordinary label can still expose private content locally. Ordinary text is deliberately
  available in transient snapshots. No raw-text diagnostics, logs, export or AI transport.
- Android root/getChild calls are synchronous and non-preemptible. The 500 ms budget
  prevents further traversal at checks but cannot bound one blocking platform call.
  Capture currently runs synchronously in the service callback; measure responsiveness
  before deciding whether a capture executor is necessary. Stop invalidates publication;
  already executing platform calls can finish before their local references are released.
- A UI can change during traversal. Exact root/subtree package checks do not make a
  snapshot atomic or safe to act on. Future safety/replay must validate freshness and
  completeness. Partial/unknown data must never authorize an action.
- One active target only. Package syntax does not prove installation. Foreign events
  are classified from current window metadata rather than treated as departure by
  package alone. Unknown window metadata fails closed; this is not a credential gate.
- Content bursts coalesce into a final trailing capture, not a complete event history.
  Timer execution can be delayed by the Android main loop or platform IPC. Immediate
  window-state events preempt content work and can exceed the content capture rate.
  Stop, restart or foreign context cancels pending work; Start awaits an eligible event.
- Larger traversal budgets (2,000 nodes/4,000 child requests) accommodate the design
  assumptions. The supplied physical samples fit the deadline, but do not establish a
  worst-case timing guarantee; the budget cannot preempt a blocking platform call.
- An active target root is authoritative. Under an IME/accessibility overlay, only
  the session's previously verified target window ID may be recovered after checking
  its root identity again. No cache, missing/mismatched cached root, contradictory
  foreground metadata or more than 32 recovery windows fails closed. Unrelated
  application windows cannot override an active target root. Missing usable
  window metadata produces WINDOW_UNAVAILABLE. Foreign subtrees remain excluded.
  Window probing adds synchronous IPC outside the walker deadline/metrics; no new
  device latency or Android window-selection validation is claimed.
- Signature is an unproven heuristic. Stable-looking labels can change; numeric filters
  can remove useful anchors. A window event class is preferred, with root class as
  fallback, so signatures may differ if a window-state event was not observed.
- Nearby sibling context uses only directly observed siblings, bounded and deduplicated;
  it does not flatten row subtrees. Pruning retains ancestor containers, including
  invisible ancestors when needed to preserve relationships.
- Repository holds at most two bounded snapshots (latest partial plus last complete).
  Stop/restart/service interruption clears owned references; JVM strings are not
  securely erased, and future consumers must not retain snapshots beyond a session.
- Observation diagnostics show metrics/fingerprint, and teaching diagnostics show
  structural per-action summaries only. No instrumentation harness was added.

Flow/RunLog v2 migration and semantic validators remain future work. RecordedTrace v2
adds unknown-scroll evidence through SCROLL_UNKNOWN; no trace migration is implemented.
AI contracts are unchanged. A separate minimized/redacted AI view must be designed
before integration; never send snapshots or traces wholesale.

## Teaching limitations

- No teaching command/speech capture, user confirmation/save workflow, flow synthesis,
  persistence or replay. T1 and B1 are not passed by this recorder alone.
- Accessibility notifications are imperfect proxies for human actions. A source may be
  missing, replaced or ambiguous. Null-source clicks now need strong bounded focus/selection correlation; otherwise they are omitted.
- Only current complete snapshots qualify as before evidence. The first interaction
  before a target snapshot can be missed intentionally. Screens can change between
  snapshots; before/after are observed evidence, not an atomic causal transaction.
- Intermediate after states can be absent when actions precede coalesced captures.
  Only the latest pending action gets a later valid after signature. Returning to
  EchoFlow flushes pending evidence and clears any unresolved after association.
- Structural-only matching can miss targets that require text/semantic evidence.
  Scroll direction remains unknown. Conservative duplicate suppression does not infer
  one physical gesture from arbitrary notifications. Coalescing windows need F6 evidence.
- A pending text/scroll action is already represented in the exposed immutable trace
  view. Expiry is evaluated on events/captures/status reads; with no activity it remains
  pending until the next callback or Stop, never growing into a queue.
- Stop or observation replacement completes the old trace in memory and prevents new
  appending. A new teaching Start replaces it; process death loses it. No secure memory
  erasure is claimed. Maximum action count is 200; overflow ends recording visibly.
- Traces omit all label/text/description/sibling content, even ordinary input. Structural
  resource IDs/classes remain, and canonical snapshots independently retain non-password
  text locally. This is not a complete credential detector or privacy classifier.


## Teaching correlation and diagnostics limitations

- Owner-reported Chrome counters establish that click events arrived with null sources,
  while VIEW_TEXT_CHANGED stayed zero during the reported omnibox trial. Focus/selection/
  content signals and heavy foreign/context churn were present. Scroll resolution worked
  when before-context was available. Zomato/Chrome initially recorded SCROLL_UNKNOWN
  without tap/text evidence. The new correlation path is not yet device-validated;
  F6 remains unresolved, and Samsung T1-T14 remain NOT TESTED.
- Missing/ambiguous focus sources still prevent click correlation and text fallback.
  Focus/selection alone never produce actions. A complete trustworthy before snapshot
  is required before the interaction; the first focus before such a snapshot may be lost.
- Click correlation waits 400 ms, uses event-time proximity and permits one candidate
  only. Conflicting evidence, callback delays beyond an additional 400 ms, confirmed
  departure, uncertainty-grace expiry and Stop omit pending clicks. A later proven
  distinct action can finalize a unique pending click early, before the later action. Overlapping distinct clicks can be omitted intentionally.
- Text fallback requires a recent unique editable episode and changed keyed content
  state. Null, redacted or inaccessible text gives no comparison evidence. Programmatic
  changes/autofill within an active focus episode cannot be distinguished perfectly from
  typing with these signals; fallback is observed editable-change evidence, not proof
  of physical keystrokes. No literal input is retained or exposed by the correlator.
- Editing episodes have a 2 s inactivity and 10 s total bound. Text bursts keep the
  existing 600 ms quiet / 2 s maximum span, so long phrases can split at those bounds.
  A late direct text signal for already-covered fallback state is coalesced; genuinely
  new input in that overlap needs a later changed complete snapshot to become evidence.
- HMAC fingerprints use a fresh random teaching-session key, are never displayed or
  serialized, and disappear with session state. Password flags/input types are checked
  before fingerprinting. Mislabelled credentials remain an existing unresolved privacy
  limitation; this task adds no credential classifier or action gate.
- Counters measure delivered notifications and gate outcomes, not physical gestures.
  Direct-path source omission may be followed by correlation acceptance; inspect both
  sections. Skipped/failed source inspection is distinct from an inspected null source.
  Context-loss counts measure unavailable episodes; classification/recovery counters
  measure metadata probes. No arbitrary foreign package list or event history is kept.
- Start resets diagnostics; Stop freezes them; process death loses them. No diagnostics,
  fingerprints, traces or raw UI data are persisted, logged, transmitted or sent to AI.


## First correlation device trial and targeted correction

The owner reports a Chrome omnibox interaction with NO deliberate scroll, yet the
trace contained two SCROLL_UNKNOWN actions and no CLICK/SET_TEXT. Focus sources were
present=4/resolved=1/unresolved=3; selection sources present=2/resolved=1/unresolved=1.
One null-source click entered pending and was cancelled. One editable episode started,
with zero fingerprint changes. The prior policy reported 74 confirmed departures while
the user remained in Chrome, demonstrating excessive foreground invalidation; benign
foreign=45, uncertain=9, recovered=0. No physical success is claimed for the corrections.

- Unknown context now suspends acceptance for at most 400 ms (configurable up to 500),
  preserving bounded correlation and an existing text burst. Repeated unknown samples
  do not restart grace. A fresh complete target capture must arrive before expiry;
  metadata recovery alone or historical snapshots cannot authorize evidence.
- Confirmed departure clears both pending correlation and the cached target-window ID,
  preventing an old background target from being recovered under another app's IME.
  Returning to the active target must verify a new cache entry. Root/window metadata
  behavior and IPC timing still need device validation.
- Scroll suppression during editing is intentionally conservative: genuine physical
  scrolling while editing may also be omitted. Non-editable selection churn does not
  end editing, but actual non-editable focus or episode expiry does. No general
  programmatic-scroll detector or full B1 noise rejection is implemented.
- Recovered target captures retain the same strict editable-state/HMAC comparison.
  If Chrome exposes null/non-comparable text, EDITABLE_TEXT_UNAVAILABLE increases and
  SET_TEXT stays omitted. No event.text, polling loop or heuristic text guess was added.
- F6 remains unresolved and Samsung T1-T14 remain NOT TESTED. Repeat the same physical
  scenario with the updated context, scroll-suppression and action-boundary counters.

## EXPERIMENT: overlay tap proxy limitations

- The service has one explicitly opted-in debug physical-tap dispatch path; there is
  still no production replay. TouchInteractionController was rejected after the owner
  observed altered Zomato UI. Accessibility-overlay fidelity is also unproven until
  physical testing. JVM success does not establish normal-tap equivalence.
- The experiment requires API 30+, default display, active observation, stopped
  teaching and a complete CURRENT target snapshot. minSdk remains 26. Waiting for the
  target is included in the 30-second lifetime; there is no overlay while waiting.
- Only a single short tap is supported. Movement, long hold, multiple pointers or
  malformed input consumes/aborts the attempt without forwarding. The first tap of a
  double tap can be forwarded; double-tap semantics are not implemented. The overlay
  intentionally intercepts the physical sequence rather than forwarding raw events.
- Keyboard-visible, magnified, rotated/resized, system-edge/navigation/bar/cutout
  interactions fail closed. API 33+ additionally requires a readable unit-scale
  fullscreen magnification configuration; window magnification mode is rejected.
  A conservative 24 dp interior margin may reject legitimate edge controls.
- Dispatch is one synthetic 60 ms tap, not an exact reproduction of hardware timing.
  Callback completion does not prove which application handler consumed it, nor that
  Zomato reacted identically. Target context checks and snapshots are not atomic with
  OS input delivery; the target may change after the final check. An already accepted
  OS gesture cannot be retracted by stopping observation; its late result is ignored.
- The 30-second watchdog, 700 ms tap bound, 200 ms settling delay and two-second
  callback/after deadline are checked on the service thread. Blocking Android IPC or
  a stalled main thread can delay cleanup; these are not hard real-time guarantees.
  Physical latency and overlay/inset behavior still need measurement.
- Removal must be confirmed before dispatch. Failure prevents injection and triggers
  non-touchable/removal cleanup, with service disable as a last resort; re-enabling
  accessibility may then be necessary. No Android removal-failure behavior is claimed
  device-validated. Unconfirmed cleanup blocks re-arming.
- Resolution may be ambiguous/unresolved/sensitive while the physical tap is still
  forwarded once. Sensitive nodes are excluded from retained candidates and structural
  comparison. This experiment does not implement credential detection or authorize
  future replay. Resource IDs/classes are structural metadata, not durable selectors.
- Structural projections omit bounds and labels. Geometry-only/content-only changes
  can be invisible to comparison. Focus means input focus, not accessibility focus;
  custom widgets may expose no usable focus state. A complete after snapshot may not
  arrive before the bound. No after evidence is accepted for cancelled/rejected taps.
- No coordinates, content, event objects or tree history enter diagnostic DTOs, UI,
  traces, serialization, persistence or network. Coordinates are transient through
  gesture construction; no RecordedAction is synthesized. Process death loses all
  experiment state. F6 remains NOT PASSED; T1-T14 remain NOT TESTED.


## Physical pre-touch instability and bounded recovery

The owner reports one API-36 Zomato attempt that armed once with no add failure, then
lost context before TOUCH_DOWN (zero touch input and zero gesture dispatch attempts).
The later normal Search tap happened after removal. Proxy forwarding and behavioral
equivalence remain UNTESTED; F6 remains NOT PASSED and T1-T14 remain NOT TESTED.

The new 400 ms stability interval is a prototype default, not a device-validated
threshold. It uses canonical capture/context notifications and a final current-target
probe; it cannot prove continuous ownership between observations. An absent/partial
snapshot cannot authorize installation. No overlay remains during target/stability
waiting. Transient pre-touch loss retains the attempt only after successful removal;
confirmed departure, session change and post-DOWN loss remain terminal.

Recovery never renews the absolute 30-second deadline. Three overlay installations
are the maximum; further churn ends TARGET_UNSTABLE. The 30-second deadline and
stability callbacks still depend on the service thread and non-preemptible platform
calls. A user tap during a waiting interval is ordinary app input and is not captured
or replayed by the proxy. Removing an overlay after DOWN aborts the consumed sequence;
there is no replacement gesture. Physical cleanup, overlay stability and input fidelity
still require device evidence. No recorder correlation or target-window policy was
relaxed by this lifecycle change.

Initial activation is deliberately distinct from departure after acquisition: while
EchoFlow is foreground and no valid target snapshot has yet been acquired, the attempt
waits without an overlay so the user can switch apps. This initial wait shares the
same absolute deadline and reservation. After the first valid target snapshot, any
confirmed DEPARTED result is terminal, including during stability/recovery waiting.
The user explicitly selected this initial-switch behavior; target validation for
installation and forwarding is unchanged.


## Injection completion is not application success

The latest isolated API-36 Zomato proxy attempt received one DOWN/UP, removed the
overlay, dispatched/accepted/completed one gesture and obtained an after snapshot.
Its point was ambiguous, no screen/tree change was observed, and Search did not open.
A separate attempt armed three times then lost context with zero DOWN and zero
dispatch; Search opened normally only after the proxy disappeared. That second result
cannot validate forwarding. Behavioral equivalence remains NOT VALIDATED; F6 remains
NOT PASSED and Samsung T1-T14 remain NOT TESTED.

The new 80 ms post-removal delay (configurable 50-120 ms) tests a suspected input-routing
race; neither the cause nor this delay is device-validated. There is no overlay during
WAITING_FOR_DISPATCH_SETTLE, but a second real user interaction or a foreground change
may occur during that interval. Validation fails closed on observed context loss and
never retries the consumed input. OS delivery remains non-atomic with the final check.
The original 30-second deadline and existing two-second safety timeout are not extended.

GESTURE_COMPLETED means Android finished injection only. Observed-effect counters
require a fresh complete same-session after snapshot and distinguish change from no
change. Focus must newly appear; unchanged focus is not an effect. Screen/tree/focus
changes may be programmatic, and missing change may reflect incomplete accessibility
semantics or late rendering. Neither outcome proves the intended app action succeeded
or failed. No after snapshot yields neither effect counter. Resolver ambiguity is
unchanged and remains a separate problem; no RecordedAction is synthesized.


## Single tested forwarding success; target ambiguity remains

The owner now reports a physical API-36 Zomato Search success: one DOWN/UP was
consumed, the overlay removed, the 80 ms settle completed, dispatch accepted/completed,
and an after snapshot obtained with screen/tree change and observedEffect=true.
Search opened correctly. Forwarding is PHYSICALLY VALIDATED FOR THIS SINGLE TESTED
ZOMATO SEARCH INTERACTION. The earlier failed forwarded trial remains relevant to
repeatability; this one success does not validate other controls/apps. Structural
identification remained POINT_AMBIGUOUS=1, POINT_UNIQUE=0 and is NOT YET VALIDATED.
F6 remains NOT PASSED and T1-T14 remain NOT TESTED.

Ambiguity diagnostics explain only the resolver's existing preferred competing set,
not every containing UI node. At most five entries are retained; candidateCount covers
the full bounded set, and truncated indicates omitted entries. Pairwise relations cover
only retained ordinals (maximum four per entry). Paths imply structural ancestry or
siblinghood, never semantic equivalence or stable selectors. Identical paths with
inconsistent node identity report UNKNOWN; matching path and internal identity can
report SAME_NODE without exposing that identity. Resource IDs/classes can be absent
or unstable, and focusable/focused metadata can be unknown. Exact structural ordering
ties preserve canonical traversal order; ordering is not a durable cross-screen ID.

Bounds are intentionally omitted, so the explanation can show an ancestor relationship
without displaying the geometry that prevented unique resolution. Password/sensitive
candidates never appear; foreign nodes are excluded before candidate selection. No
coordinates, raw text, descriptions, sibling labels, typed values or foreign package
names are added to diagnostics. No recorder schema, action inference, resolution rule,
physical forwarding lifecycle, persistence, network or AI behavior changes here.
The new diagnostic payload itself still needs device inspection.


## Relative geometry diagnostics (no resolution policy change)

Ambiguous candidates now expose dense area and center-proximity ranks: rank 1 is
smallest containing area or closest center, equal values share a rank, and the next
distinct value receives the next rank. Ranks use the entire existing bounded competing
set before the five-entry diagnostic cap; rank 1 may therefore be omitted from the
retained entries. Candidate display order is unchanged. Area uses overflow-safe exact
integer multiplication internally; proximity uses squared Euclidean center-to-touch
distance with widened floating-point arithmetic (not normalized by node size).
Only ranks escape: no raw point, bounds, dimensions, pixel area or distance is retained
in diagnostics. These separate signals never select a winner or alter forwarding.

Structural roles use exact known Android/AndroidX collection/container class names,
editable/clickable flags and resource-ID presence only. Editable takes precedence;
known collections remain collections even when clickable. Known generic containers
without an ID can be marked generic; a clickable LinearLayout with an ID remains a
clickable control. Unknown custom subclasses cannot reliably be classified from class
name alone. Resource-ID presence does not prove stability; no ID words are interpreted.
Geometry and roles are diagnostic evidence, not semantic identity or durable selectors.


## Context-reason diagnostics are observational

Two new owner-reported Zomato trials ended CONTEXT_LOST before TOUCH_DOWN, after two
and three overlay installations respectively. No dispatch was attempted. The fixed
last-reason and phase/trigger counters can identify which generic target-window policy
branch led to a future failure, but do not by themselves prove that the accessibility
overlay caused it. Repeated synchronous target-window probes may update the last
reason after earlier events; the UI retains no sequence or package/window identifiers.
A null matched window kind is displayed as NOT_FOUND, which also covers cases where
active target ownership was already authoritative without enumerating that window.

No foreign tree, package name, window ID, raw platform exception text, labels or
node content enters these diagnostics. A policy reason describes available metadata
and retains the existing fail-closed CURRENT/UNCERTAIN/DEPARTED result. There is no
new recovery path, grace interval or overlay install. The one previously observed
successful Search forwarding tap does not establish reliability across attempts.
F6 remains NOT PASSED and T1-T14 remain NOT TESTED.
