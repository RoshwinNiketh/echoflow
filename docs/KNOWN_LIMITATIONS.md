# Known limitations

The canonical observation engine is implemented, with JVM fixture coverage and build/
lint checks. The project owner reports physical snapshot feasibility on YouTube, Chrome,
Zomato and Amazon; see PROJECT_STATUS.md. Recorder event fidelity (F6), selector
stability (F3), credential detection (F8), bonuses and Samsung T1â€“T14 are not validated.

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
- One active target only. No package discovery or guarantee that a syntactically valid
  package is installed. EchoFlow's own package cannot be selected in the UI; events
  from it or another package invalidate current target context without reading contents.
  A foreign event is conservatively treated as a context change even if background-
  originated. It is not definitive foreground detection or credential detection.
- Content bursts coalesce into a final trailing capture, not a complete event history.
  Timer execution can be delayed by the Android main loop or platform IPC. Immediate
  window-state events preempt content work and can exceed the content capture rate.
  Stop, restart or foreign context cancels pending work; Start awaits an eligible event.
- Larger traversal budgets (2,000 nodes/4,000 child requests) accommodate the design
  assumptions. The supplied physical samples fit the deadline, but do not establish a
  worst-case timing guarantee; the budget cannot preempt a blocking platform call.
- Only rootInActiveWindow is observed, not a multi-window forest. A missing window ID
  yields WINDOW_UNAVAILABLE; null root yields ROOT_UNAVAILABLE. Foreign embedded
  subtrees are excluded and the snapshot marked incomplete.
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
  missing, replaced or ambiguous; such events are omitted with a diagnostic. No guessing.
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


## Teaching diagnostics limitations

- Owner-reported physical trials in Zomato and Chrome record SCROLL_UNKNOWN while
  obvious taps and ordinary text entry remain absent. Delivery versus rejection is
  unresolved until the new raw/pipeline counters are collected on-device. F6 is not
  passed, and no Samsung T1–T14 result is inferred.
- Counters describe notifications delivered to the service, not physical gestures
  or events an app/Android never delivered. Existing platform notification timeout
  and app accessibility behavior may affect delivery. Focus/selection are diagnostic
  only; no click inference or resolver fallback was added.
- Only the first rejecting gate is counted as an omission. Later stages are not
  evaluated just for diagnostics. Sensitive and foreign sources remain uninspected;
  skipped inspection and getter failure are distinct from an inspected missing source.
- Context-loss counts are unavailable episodes, not counts of keyboard appearances
  or foreign package identities. Repeated mismatches in one episode do not increment
  again until a complete target snapshot returns. Opening EchoFlow may add own-app
  events and a context loss before Stop; these are separated from target events.
- Diagnostics contain fixed enum labels and saturating Long counts, not UI content,
  arbitrary package names or event history. They reset at the next successful teaching
  Start, freeze after Stop, and disappear on process death. They are not serialized,
  persisted, logged or transmitted. Canonical snapshot privacy behavior is unchanged.
