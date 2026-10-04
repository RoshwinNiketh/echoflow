# V2 explicit one-shot CLICK

Current authority is documented in [V2_VISUAL_CLICK_AUTHORITY.md](V2_VISUAL_CLICK_AUTHORITY.md).
The canonical target-grounding/overlap sections below describe the superseded investigation
path, retained as optional diagnostics/fixtures. They are no longer mandatory V2 CLICK gates.

The existing **V2 — Plan current screen** remains a dry run. It offers only a locally
validated real CLICK to the new V2ClickExecutor; the synthetic fixture, ASK_USER, SCROLL
and failed proposals cannot enable **V2 — Execute proposed CLICK**. No product, package,
label or live element ID is hardcoded. The new control requires explicit user consent.

## Local authority and transport

V2ClickExecutor freezes the current graph's element list and capture diagnostics beside
the immutable planner request. Its private pending ticket has a unique local token.
Execution consumes that ticket before checking identity, conflict or service readiness.
The same planner-result object cannot be offered again. A new plan is required even
after a failed attempt. Repeated button events while armed do not create another call.
New planning, new capture/preview invalidation, Activity destruction and service
disconnection revoke pending/armed authority. This state and bounded reports are RAM only.

The service owns ServiceV2ClickExecutor and all Android handles/gestures. Pressing Execute
arms a single main-thread task after **5,000 ms**, allowing the user to return manually
to the target via Recents. It does not launch any app. If the dispatch task is delayed
or its checks cannot finish by **10,000 ms** after arming, it refuses as DEADLINE_EXPIRED. There is one check
sequence, no polling/retry. Leaving EchoFlow intentionally does not cancel the armed
attempt; destroying its Activity or disabling accessibility does.

The service reuses TargetWindowSelector/ServiceCaptureGate metadata inspection and the
existing AccessibilitySnapshotEngine/AndroidSnapshotNode canonical capture. It starts
one isolated service-owned accessibility session for the exact captured target package,
keeps that session active through dispatch/callback and stops it on every terminal path.
No V1 action requests, source selectors, shared session ownership or alternate tree
walker are introduced. Teaching overlays and the handoff banner are removed first.

Immediately before dispatch, the service requires:

- Exact authorized one-use ticket; unchanged runId, generation, compact projection,
  full flat graph (including local geometry), and capture diagnostics. The existing
  projection still enforces all stage/privacy/structural checks and its two-minute age.
- No V1 teaching/replay/semantic session, shared accessibility session or V2 capture
  conflict; connected service and an exact active local execution session.
- The same current foreground target window ID, bounds and physical display geometry
  as the capture. Missing metadata, replaced windows or masked capture content refuse.
- A present retained element with valid nonempty source bounds. The grounded current
  clickable target and its deterministic center must be inside the screen/captured window.
- No intersecting window above the target at the tap point, including IME and foreign
  overlays. This check is independent of screenshot capture mode.
- A fresh complete canonical snapshot approved by unchanged SafetyGate **and** existing
  CaptureSafetyGate; editable/sensitive/data-sensitive evidence also refuses.
- The selected OCR label matches current ordinary canonical text/description (case and
  whitespace normalized; explicit line labels supported). Current descendant labels can
  ground a containing clickable ancestor. Duplicate label witnesses for one action target
  coalesce; distinct nested click actions do not. V1 ClickTransportResolver is unchanged.
- Controls require unique ordinary anchors from the selected projected group. Prefer
  eligible anchors linked to the selected element by existing associations, nearby IDs
  or directional neighbors; otherwise consider eligible anchors in that group. An anchor
  is usable only if its current canonical witnesses prove a row/subtree containing
  exactly one candidate action. All usable anchors must identify the same action.
  Inaccessible/non-discriminating captions do not veto that proof. A coarse geometric
  group alone never establishes ownership. Conflicting rows/actions refuse. When no
  anchor is usable, the strict local fallback in
  [V2_GEOMETRIC_GROUNDING.md](V2_GEOMETRIC_GROUNDING.md) may prove a unique current
  label-matched action through verified display-space overlap and rival exclusion.
  Candidate/witness work remains bounded by the existing limits.
- The live target must expose CLICK, be clickable/visible/enabled/noneditable and remain
  the same descriptor across two fresh captures. Its current bbox center must not hit
  another descendant/unrelated clickable control. Bounded synchronous platform path
  reacquisition, refresh and exact descriptor/capability/window validation run before dispatch.

The post-grounding overlap check now uses the shared owner evaluator documented in
[V2_ACTION_OVERLAP.md](V2_ACTION_OVERLAP.md). Proven same-owner witnesses coalesce;
independently clickable ancestors also block execution. Cross-path aliases are never
inferred from bounds, resource names or capability sets alone.

The final checks run synchronously on the service main thread before dispatchGesture,
with another metadata/occlusion/authority check after the canonical capture. No platform
nodes, events or windows escape the service adapter. Canonical snapshots remain transient.
The captured generation is retained identity, not an independent live generation monitor;
fresh exact-window and canonical grounding provide the additional execution checks.
These checks do not make observation and Android input delivery an atomic transaction.

The gesture is a single Path moveTo at the locally derived current clickable-node center, one
GestureDescription.StrokeDescription starting at 0 with **80 ms** duration, matching the
existing V1 tap duration. There is exactly one dispatchGesture call site. No coordinate,
bbox or path enters the Gemini request/schema/response. No screenshot is taken for
execution, saved, cached or uploaded. No model/configuration/App Check change exists.

The bounded report distinguishes ARMED, DISPATCHED, COMPLETED, CANCELLED and failed
dispatch, with optional fixed failure, elementId, runId and generation. Completion
callbacks have a **1,000 ms** timeout; that timeout never dispatches another gesture.
Revoking authority cannot undo a gesture Android has already accepted. COMPLETED is
transport evidence only: every report says **App effect NOT VERIFIED**.

## Safe refusal and current scope

OCR-only targets lacking sufficient fresh canonical evidence refuse with precise
TARGET_UNVERIFIED_NO_MATCH, TARGET_UNVERIFIED_AMBIGUOUS or TARGET_NOT_CLICKABLE codes.
Live rows may move only when their current row/anchor/action evidence uniquely resolves
the same intended target; no old OCR coordinate is reused. Changed labels, unsupported
actions, hidden targets, sensitive state, window changes and stale runs refuse. A successful
planner proposal does not guarantee executable grounding. See the strict geometric
fallback's acceptance rules and screen-equivalence limitation in
[V2_GEOMETRIC_GROUNDING.md](V2_GEOMETRIC_GROUNDING.md). This deliberately stricter
boundary preserves contributor SafetyGate/current-state requirements. It must not be
relaxed to make an inaccessible screen pass a physical test.

There is no SCROLL/TYPE/BACK/WAIT/DONE execution, loop, recapture, OCR, new model call,
second gesture, semantic-effect verification, retry or persistence after a click.
V1 provider, routing, safety and execution implementations are unchanged; the shared
runtime/service only register and disconnect the isolated V2 component.

## Validation and physical procedure

V2ClickExecutorTest covers consent-only arming, local center resolution, stale run,
generation, changed graph/geometry, invalid/out-of-screen bounds, missing/invented IDs,
ASK_USER/SCROLL/fixture refusal, consumption/reoffering, no service, V1 conflict, expiry,
in-progress capture, replacement during the armed delay, sensitive/incomplete/wrong-session
snapshots, missing/moved/ambiguous/nonactionable canonical targets, revocation, bounded
exceptions, coordinate protocol rejection and at most one mock dispatch. JVM tests do
not establish real Android gesture delivery or the target app's effect.

Additional V2TargetGroundingTest cases cover repeated controls, duplicate/nested action
semantics, canonical row anchors, moved rows, explicit merged anchor lines, broad-root
refusal, missing/nonclickable targets and overlapping current actions. No physical
success is inferred from those fixtures. See [V2_EXECUTION_INVESTIGATION.md](V2_EXECUTION_INVESTIGATION.md).

Validation: the full JVM suite, testDebugUnitTest, assembleDebug and lintDebug passed.
The checked-in wrapper's testDebugUnitTest, assembleDebug and lintDebug passed; lint
retains two existing dependency-update warnings. Tracked and untracked whitespace
checks passed. No commit or push was performed.

1. Install the debug APK without clearing data. Enable accessibility and internet; stop
   V1 sessions. Open an ordinary target menu without credential/payment/editable fields.
2. Capture it through **V2 — Capture app screen**, keeping the target foreground until
   completion. Return to EchoFlow; confirm perception/spatial SUCCESS and inspect the
   local projection. Complete planning/execution within two minutes of the capture.
3. Enter **Add McAloo Tikki Burger Combo** (or another actually visible ordinary target)
   and tap **V2 — Plan current screen**. Require CLICK with the correct current ADD ID,
   matching run/generation and **NOT EXECUTED**. Confirm nothing happened yet. Element
   IDs depend on that run; no particular number is expected across captures.
4. Tap **V2 — Execute proposed CLICK** once. Immediately use Recents to return to the
   unchanged target screen within five seconds. Do not scroll/type/touch the target.
   There is no automatic app launch and no repeated readiness polling.
5. Observe at most one tap. Return to EchoFlow and inspect its bounded gesture/failure
   report. COMPLETED does not claim the item was added; inspect the target manually.
   Inspect the precise TARGET_UNVERIFIED_* / TARGET_NOT_CLICKABLE refusal and DEBUG log. Staying in EchoFlow,
   an open keyboard covering the point, a changed window or late return should refuse.
6. Verify the Execute control cannot replay the consumed proposal. Replanning requires
   fresh valid evidence; no automatic capture/planning follows. Test stale age, new capture,
   service disconnection and ASK_USER/SCROLL proposals without overriding refusals.
7. Record device/OS, app/version, date, repetitions, Git revision plus uncommitted build
   state, and redacted evidence. The user reports physical attempts refused with the
   previous TARGET_UNVERIFIED and STALE_RUN codes, followed by two
   TARGET_UNVERIFIED_AMBIGUOUS outcomes. Only planner logs accompany those two outcomes;
   the initial exact grounding branch was unconfirmed. A later supplied EchoFlowV2Click
   log confirms NO_RELIABLE_ANCHOR with two candidates and zero usable anchors. The
   new geometric fallback is physically
   **NOT TESTED** here; no phone was attached. The preceding planner milestone passed on a McDonald's/
   Zomato screen with matching runId=1/generation=2 and NOT EXECUTED. Official TEST_MATRIX
   definitions/statuses remain unchanged.
