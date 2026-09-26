# Known limitations

The canonical observation engine is implemented, with JVM fixture coverage and build/
lint checks. No physical-device or third-party-app validation has run. Samsung T1–T14,
bonuses and runtime F-tests remain NOT TESTED.

- No recorder, replay/action dispatch, synthesis, persistence/database, speech, network,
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
  assumptions, not measured performance. The 500 ms deadline remains unvalidated on
  physical devices and may need tuning; it cannot preempt a blocking platform call.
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
- Diagnostics show metrics/fingerprint only, so semantic selector/label quality needs
  additional evidence beyond counts. No instrumentation harness was added.

Flow/RunLog v2 migration and semantic validators remain future work. Existing AI/domain
contracts are unchanged by this task. A separate minimized/redacted AI view must be
designed before any integration; never send the snapshot wholesale.
