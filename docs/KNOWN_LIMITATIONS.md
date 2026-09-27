# Known limitations

The canonical observation engine is implemented, with JVM fixture coverage and build/
lint checks. The project owner reports physical snapshot feasibility on YouTube, Chrome,
Zomato and Amazon; see PROJECT_STATUS.md. Recorder event fidelity (F6), selector
stability (F3), credential detection (F8), bonuses and Samsung T1–T14 are not validated.

- No replay/action dispatch, synthesis, persistence/database, speech, network,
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

## Touch diagnostics and latest physical evidence

- Later owner-reported Chrome evidence: conservative null-source CLICK correlation
  succeeded; SET_TEXT remains unavailable. Zomato exposed zero target CLICK/TEXT,
  zero usable target focus/selection evidence and no editable episode. With no
  deliberate scroll, five target scroll notifications yielded three SCROLL_UNKNOWN
  actions. They look programmatic, but their cause is unverified. Existing scroll
  recording is unchanged; touch diagnostics are not an action inference mechanism.
- System touch-boundary event availability and ordering must be tested on the actual
  device/accessibility configuration. Subscribing does not prove delivery. No touch
  exploration mode, interception, overlay, forwarding or raw MotionEvent handler was
  enabled in that prior experiment. Missing events can leave every scroll counted outside a
  touch episode; that alone does not prove programmatic scrolling.
- A touch interval can contain unrelated changes, foreign semantic notifications,
  animations or delayed events. Semantic episode counters include all packages;
  target scroll totals are separately identified without retaining foreign names.
  Event-time ordering and monotonic receipt bounds reduce stale association but
  cannot establish physical causation. No coordinates or gesture classification exist.
- Before snapshots may predate Start; no historical/partial/non-current result is
  accepted. After evidence waits at least 150 ms and at most 1 second after End,
  within the 5-second episode bound. Slow IPC, missing complete captures, context loss,
  new touches or malformed sequences can intentionally leave after evidence absent.
  Only one episode can be active or awaiting after; no event history is retained.
- Structural identity uses package/resource/class/bounds/flags/path, not durable
  selectors. Layout movement/reparenting may appear as removal/addition; missing
  input-focus values cannot prove focus transitions. Sensitive nodes are excluded.
  Screen-signature comparisons omit labels, so label-only changes are invisible.
  All differences are diagnostic observations, not demonstrated CLICK/SET_TEXT.
- Stop freezes a fixed-counter summary; teaching Start resets it. Diagnostics and
  structural projections remain local/memory-only, with no persistence, logging,
  network, AI or action dispatch. UI output contains no coordinates or node labels.
- F6 remains **NOT PASSED**; Samsung T1-T14 remain **NOT TESTED**. New touch delivery,
  timing and diff behavior still require physical-device evidence with device/OS/app
  version, dates and repetitions. JVM/build evidence cannot establish feasibility.

## Delegating controller experiment: not yet validated on device

- The owner's API 36 trial delivered zero AccessibilityEvent touch boundaries. That
  path is removed; a debug-only/default-off TouchInteractionController probe replaces
  it. Chrome click correlation succeeded; SET_TEXT remains absent. Zomato lacks target
  semantic evidence and still has unexplained scroll noise.
- Touch exploration changes input handling. Delegation is requested before diagnostics
  for every ACTION_DOWN, including foreign/IME/system/EchoFlow touches. Unchanged
  physical Zomato interaction has **not** yet been demonstrated for this implementation.
  Registration/flag read-back and mock tests cannot prove it.
- Enablement requires API 33+, the capability and explicit experimental teaching opt-in.
  It is disabled for older APIs and non-debug builds. Failed cleanup requests disableSelf;
  the user may need to re-enable the service. Other accessibility services may affect
  platform behavior and are outside this probe's flag ownership.
- A service-owned, non-renewable 120-second watchdog and 1-second delegation-confirmation
  timer bound the experiment. Handler/IPC delays mean this is not a hard real-time
  scheduling guarantee; measure cleanup timing on-device. Explicit Stop does not wait
  for the watchdog. Reconnection requires explicit teaching Start again.
- Only the default display is supported. Display-local point/snapshot-screen alignment
  under magnification, transformed windows, overlays, IMEs, multi-window layouts or stale
  geometry is unproven. Containment does not prove input delivery. There is no additional
  tree walk, foreign-tree hit test, gesture classification or action inference.
- Long/malformed episodes or missing complete captures may have no after state. Missing
  STATE_DELEGATING is reported; unexpected exploring/dragging states disarm. Semantic
  touch counters span teaching, so scroll-outside totals while unarmed cannot establish
  programmatic scrolling.
- Points never enter state, traces, UI, logs, serialization, disk or network. Structural
  candidates may contain internal node bounds, but UI excludes bounds, labels, descriptions
  and foreign package names. Existing password guards exclude sensitive candidates;
  mislabelled credentials remain an existing limitation. Disarm clears probe evidence.
- F6 remains **NOT PASSED**; Samsung T1-T14 remain **NOT TESTED**. No physical success,
  controller-derived click synthesis or cross-app automation is claimed.
