# First bounded V2 agent

The user reports the frozen visual CLICK path passed physically on a Zomato/McDonald's
screen: planner CLICK(elementId=12), visual bbox authority, gesture COMPLETED and visible
ADD reaction. Device/OS/app versions, repetitions and independent evidence are not supplied.
This is user-reported single-action evidence, not official TEST_MATRIX status or evidence
that the new bounded agent loop passes. The new loop is physically NOT TESTED.

## Ownership and components

EchoFlowRuntime (application-context singleton) owns V2AgentController and V2AgentRuntimePort.
The Activity only starts/stops the session and renders its scalar status. The service
connects the existing CLICK transport through a report-observing decorator and supplies
the existing exact-window inspector. Activity pause/recreation cannot cancel or duplicate
an active agent session; accessibility service loss cancels it. No new background service,
OCR engine, graph builder, CLICK executor or stability detector is introduced.

Added files: v2/agent/V2AgentController.kt, v2/agent/V2AgentRuntimePort.kt, debug/release
V2AgentDiagnostics.kt, V2AgentControllerTest.kt and V2AgentPerceptionRuntimeTest.kt.
Changed wiring: EchoFlowRuntime, MainActivity, EchoFlowAccessibilityService,
VisualPerceptionRuntime and the existing ServiceVisualPerception agent capture profile.
PlannerProtocol, CurrentScreenPlanner instructions and V2GeminiPlanner real-screen schema
gain DONE. The deterministic fixture instructions/schema, Flash-Lite model, Firebase
backend/configuration, OCR, graph generation and projection limits are unchanged.
V2ClickExecutor.kt, ServiceV2ClickExecutor.kt and V2ClickExecutorTest.kt are unchanged
in this pass; the physically passed one-shot path is reused.

## State machine and bounds

IDLE -> ARMED -> PLANNING -> WAITING_FOR_TARGET -> EXECUTING -> WAITING_FOR_STABILITY
-> PERCEIVING -> PLANNING. The latter cycle repeats only with a newer validated run.
Gesture ARMED waits for the existing one-shot check; DISPATCHED is transport acceptance,
not completion. Only COMPLETED starts stability/perception. Terminal states are COMPLETED
(DONE), STOPPED (ASK_USER/NEEDS_SCROLL/limit), FAILED (typed failure/timeout/refusal) and
CANCELLED (Stop agent). There is one active session and one operation at a time.

MAX_STEPS=3, MAX_PLANNER_CALLS=3 and at most three CLICK dispatch attempts. Planner calls
are sequential and each screen is planned at most once. Three completed CLICKs stop
immediately as STEP_LIMIT_REACHED; no fourth planner call, click or unnecessary capture.
Two completed CLICKs followed by DONE consume three planner calls. There are zero backend,
malformed-response, screenshot-error or execution retries. A phase timeout stops the session:
20 s planner, 15 s execution, 45 s combined stability/perception, with a 180 s total session
bound. The underlying SDK/perception/CLICK deadlines are also retained and can stop earlier.

## Fresh perception and unchanged CLICK

The initial screen must already be a current, complete, privacy-valid projected run with
positive stability confirmation (not a latest-frame/launch-timeout fallback). The user
captures it, returns to EchoFlow, enters the existing goal field and presses the debug-only
Run bounded agent control. Initial planning uses CurrentScreenPlanner -> PlannerUiProjection
-> V2GeminiPlanner -> strict local validation. The user returns once through Recents and
leaves the target foreground; there is no app launch automation. Every CLICK still uses
the existing five-second arming delay, 80 ms tap, ten-second attempt deadline, exact
graph/run/generation and visual bbox authority. No accessibility semantic gate returns.

After gesture COMPLETED, the controller starts the existing perception service in a
strict agent profile. It reuses LaunchReadinessMachine/VisualStabilityWatcher, existing
frame signatures and privacy checks. The first observation sample is deferred by the
existing 350 ms sampling interval, not an invented fixed settling sleep. Subsequent samples
establish stability; only the selected stable frame enters one OCR pass and the existing
flat/spatial graph builders. Observation samples are RAM-only and are not extra planner
calls or agent steps. PERCEIVING begins when this existing pipeline locks the final frame
for OCR. No planner call is made while waiting for stability/OCR.

Before each CLICK the exact planned window/run/generation/display binding is mandatory.
After COMPLETED that old binding is retired for execution: the strict agent profile resolves
by the same target package and may adopt a safe new dialog, sheet or replacement window.
It refuses foreign ownership, intersecting foreign/unknown covering UI, blocked privacy,
screenshot failures and stability timeout. A successful sample superseded by a verified
same-package rebind is discarded; the existing bounded watcher resets stability evidence.
Unexplained stale associations still fail closed. Screenshot errors never trigger retries. It disables the manual pipeline's metadata recovery and latest-frame timeout
fallback; ordinary manual capture behavior remains unchanged. Each runtime capture allocates
a new PerceptionRunIds.next() run. The controller requires nextRunId > previousRunId and
the same target package, then plans the newly completed projection. Generation
belongs to each perception run and is validated exactly for its request/click; it is not
invented as a process-global counter across separate watchers.

## Terminal protocol, concurrency and privacy

DONE has the exact shape {"action":"DONE"}; extra fields/coordinates are rejected. It
executes no gesture and immediately ends further capture/planner work. The prompt permits
DONE only with evidence in the new currently visible projection, not assumed previous
CLICK success. ASK_USER stops with a bounded privacy-filtered local message. SCROLL remains
parseable and stops as NEEDS_SCROLL without execution. TYPE/BACK/WAIT/OPEN_APP are absent.

Callbacks carry both session identity and operation identity; planner/execution results
also validate run/generation/element identity. Old session/operation callbacks cannot
advance a new session. Runtime coroutine cancellation plus epoch checks suppress late
planner work, capture runtime tickets suppress stale results, and the unchanged executor
owns one-shot gesture authority. Activity destruction leaves an active application-owned
session intact. Manual V2 operations and new V1 UI runs are blocked while the agent is
active; existing service conflicts still refuse. Window events and phase boundaries
recheck post-action package/covering safety while settling, and exact fresh-window safety before subsequent actions.
During an Android-accepted gesture, exact old-window event comparisons are deferred; completion
is still required before perception, and the existing execution/callback deadlines remain. Stop cancels pending work; it cannot undo
a gesture Android already accepted.

The active step record contains only indices, enums/IDs/run/generation/transport outcomes
and next run IDs. It is bounded and cleared on termination/replacement. The private goal
and expected capture metadata are released on termination. Only a compact scalar final
summary and optional safe ASK_USER question remain visible. No history, goal, projection,
OCR/private text, request/response, screenshots or geometry is persisted/uploaded/logged.
All frames/previews remain owned by the existing RAM-only pipeline. No keys, billing,
Firebase/App Check settings or V1 domain behavior changed.

Exact-window identity is not whole-screen semantic equivalence. External changes inside
the same window can remain undetected during planning/arming without a new frame. Keep
the target unchanged during the retest and inspect actual effects manually. COMPLETED
remains transport evidence only, and DONE is a planner observation rather than independent
semantic effect verification. Official TEST_MATRIX definitions/statuses remain unchanged.

## Retest and logs

```powershell
adb logcat -v threadtime 'EchoFlowV2Agent:D' '*:S'
```

For agent plus unchanged CLICK transport evidence:

```powershell
adb logcat -v threadtime 'EchoFlowV2Agent:D' 'EchoFlowV2Click:D' '*:S'
```

1. Install the new debug APK without clearing data. Enable accessibility/network, stop
   other sessions, and start Logcat. Keep quota availability in mind; failures stop once.
2. Use existing Capture app screen on an ordinary target with a visible outcome indicator;
   wait for completion/stability and return to EchoFlow without changing the target.
3. Enter a goal requiring one ordinary CLICK and visibly provable completion. Press
   Run bounded agent, return once via Recents within five seconds and do not touch the
   target between steps. Do not run the manual planner first; the agent counts its own call.
4. Expect PLANNING/run N -> CLICK -> gesture COMPLETED -> WAITING_FOR_STABILITY -> PERCEIVING
   -> PLANNING/run > N -> DONE/COMPLETED. Inspect the actual effect manually and record the
   session ID, states, run/generation, action/ID, counts, gesture, nextRunId and reasons.
5. If a safe visible two-step task exists, repeat with a goal needing two ordinary CLICKs:
   N CLICK -> fresh N+1 CLICK -> fresh N+2 DONE, with three planner calls/two gestures.
   Do not force DONE if the projection cannot prove completion; ASK_USER/NEEDS_SCROLL,
   limits or failures are valid bounded stops.
6. Test Stop agent before dispatch and while settling; no later loop work should occur.
   Record device/OS, app/version, date, repetitions, revision plus uncommitted build state
   and sanitized evidence. No agent-loop physical success is claimed here.

EchoFlowV2Agent DEBUG logs contain sessionId, state, step/planner counts, runId/generation,
action/elementId, gesture, nextRunId, elapsedMs and fixed typed stop/failure reasons. Post-action transition metadata adds previous/next run IDs,
windowIdentityMatch, sameTargetPackage, coveringWindowSafe, privacySafe, transitionAccepted and
a fixed transitionRejection. NOT_CHECKED means the relevant check has not yet produced evidence.
Goals, questions, text, images, coordinates, secrets and raw requests/responses are excluded.
Release logging is a no-op. The compact UI shows the same bounded status without coordinates.

## Post-action window correction and physical retest

User-reported first bounded CLICK completed and opened a same-app customization UI, then
the loop stopped WAITING_FOR_STABILITY/STALE_WINDOW. The former controller checkEnvironment
line 82 used steps > 0 to enforce the old exact window while settling. The service capture
profile and fresh-result controller also enforced the previous window identity. These were
post-action constraints, not evidence that the CLICK failed.

The correction retains exact validation for planning/executing the next action, but establishes
a new safe same-package binding after COMPLETED. The capture service uses its existing window
selector and canonical privacy gate; no new walker or OCR pipeline. Agent-only capture rejects
any intersecting higher/equal-layer foreign or unknown window, including heads-up/system UI,
on every supported capture API. This conservative policy can also refuse overlapping system
bars/IME; it does not guess which covering pixels are harmless. Manual capture is unchanged.

Install the updated debug APK without clearing data. Start sanitized Logcat, capture the
ordinary initial menu, enter the same goal, press Run bounded agent and return once via
Recents. Leave the target untouched. Expect first CLICK COMPLETED, then stability/perception
of the customization UI with a newer run ID. A changed window should log windowIdentityMatch=false
with transitionAccepted=true only after safe stable perception; the next planner decision
uses that fresh run. DONE, ASK_USER, NEEDS_SCROLL, limits or typed failures are possible outcomes.
Separately introduce a covering notification/foreign app after the click; it must stop before
that content becomes planner input. Also verify Stop agent prevents subsequent work. Record
device/OS/app versions, date, repetition count and sanitized logs. The corrected loop is not
claimed physically passed until retested. Three-call/three-click limits and zero retries remain.

## Modal classification follow-up

Physical retest reports a successful first click and a same-target customization sheet,
followed immediately by POST_ACTION_UNSAFE_WINDOW with privacy NOT_CHECKED. The previous
agentPostWindowSafety used `checked is CaptureGateResult.Allowed` as coveringWindowSafe;
therefore any selector/readiness/metadata rejection looked like a covering-window failure.
The supplied log does not establish DISPLAY_OCCLUSION_CHANGED, the type/owner of an actual
cover, or any other specific selector branch. No exact physical cause is claimed without
new captureRejection/count evidence.

Source inspection shows the selector's active/focused preference could leave an underlying
window selected even when a higher visible verified target application modal exists.
Post-action selection now promotes the unique highest-layer visible same-target application
window, after foreground ownership is verified. It refuses ties, unsupported displays,
foreign foreground, and intersecting system/foreign/unknown covering windows. Non-application
windows are never accepted as target modals merely because supplied metadata claims the
same package. Roots from such windows are not read or interpreted as target ownership.

Exact pre-action validation resolves that canonical window and still compares its full
permission to the planned permission. A planned underlying window now fails if the modal
has appeared; a freshly planned modal must match exactly. The CLICK executor is unchanged.
A candidate is not declared privacy/secure-safe by its package: existing canonical capture
privacy checks run before reading pixels, secure screenshot errors stop, stability must
confirm a fresh final frame, and only a completed new run can be planned.

Additional metadata-only agent log fields: topWindowSameTargetApp, coveringWindowCount,
sameTargetCoveringCount, foreignCoveringCount, unknownCoveringCount, canonicalWindowRebound,
newWindowSafetyPassed, secureWindowDetected, windowReason and captureRejection. Cover counts
are relative to the initially selected foreground window, so they include the higher target
modal even after it becomes canonical. The accepted target modal is no longer an unsafe cover.
newWindowSafetyPassed remains false until privacy evidence passes; transitionAccepted remains
false until stable fresh perception succeeds. Reasons are fixed enums, never platform text.

Retest the same initial screen/goal using the updated debug APK. Start Logcat, capture a stable
initial run, return to EchoFlow, start bounded agent and return once via Recents. Expect CLICK
COMPLETED then stability/perception of the modal and a newer run before a second plan. Inspect
captureRejection and all cover counts if it still stops; UNKNOWN_COVERING_WINDOW must not be
interpreted as a target modal without ownership evidence. A verified replacement can report
canonicalWindowRebound=true, SAME_TARGET_MODAL_ACCEPTED, newWindowSafetyPassed=true and
transitionAccepted=true. A Compose sheet inside the same window need not report a rebind.
Separately test a covering notification/foreign app and Stop agent; neither may lead to a new
planner request containing foreign content. Record versions/date/repetitions and sanitized logs.
This follow-up is physically NOT TESTED. No retries, new action types or changed quotas/models.
