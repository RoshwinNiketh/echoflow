# Completed perception review lifecycle audit

Branch `exp/visual-semantic-agent`. No commit/push. Capture transport is not redesigned.

## Evidence and exact code defect

The user supplied physical evidence for run 9: target ownership/capture permission allowed,
OCR succeeded, and screenshot/OCR/flat/spatial stages completed SUCCESS with failure=NONE and
postCaptureFailure=NONE. This establishes that attempt's perception success, not success of
the updated APK's review fix or any action.

Before this fix VisualPerceptionRuntime used one `result` for both current planner/action
input and local review. Its `foregroundChanged` called `invalidatePrivacy(FRESH_PERCEPTION_REQUIRED)`
on an unprotected foreign package. That replaced the completed Success with a new Failure,
reset stage reporting for the same run and cleared its preview. MainActivity's Show last graph
rendered `describe()`, which read that overwritten slot. A later host transition returned
early and therefore could neither recover the Success nor undo the earlier invalidation.

The direct host check already existed and EchoFlowRuntime supplies `context.packageName`.
It is incorrect to claim that the direct com.echoflow event necessarily produced the failure.
The earlier code had only two FRESH producers: foreground transition and preference change.
An intermediate Recents/launcher foreground is a plausible trigger, but the supplied logs
cannot identify that actual package or exclude a preference-change trigger. The new lifecycle
source log closes that evidence gap. The exact confirmed static defect is destructive sharing
of the review/action slot, not failed OCR or display capture.

CAPTURE_WINDOW_EVENT is a separate pre-publication refusal: ManualDisplayPolicy.verify detects
changed best-effort event epoch or changed target transitionTime. It cannot erase a delivered
success after the capture operation is released. Later service window events return immediately
when `active` is null; terminal transaction callbacks cannot republish it. No event/geometry/
secure gate has been relaxed to recover failed attempts.

## Exhaustive V2 reference and ownership trace

| Reference/path | Role and retained behavior |
| --- | --- |
| VisualModels.PerceptionFailure | Enum declarations for FRESH, CAPTURE_WINDOW_EVENT and PROTECTED |
| VisualPerceptionRuntime.protectionChanged | PROTECTED or FRESH on preference change; clears review and action state |
| VisualPerceptionRuntime.foregroundChanged | Current service root ownership; PROTECTED clears both, completed foreign FRESH invalidates action while retaining review, returning from protected cannot restore old state |
| VisualPerceptionRuntime.invalidatePrivacy | Advances callback ticket, clears processing/pending capture, replaces actionable result, cancels port and pending planning/agent/CLICK work; logs source |
| VisualPerceptionRuntime.capture / receive | New attempt clears old review and candidate; accepted same-ticket/run completion alone publishes both; protected and late callbacks cannot publish |
| cancelCapture / cancelLaunch / close | Clear appropriate current/review state, previews and pending work; runtime close releases memory; no older review is resurrected after a newer failed attempt |
| clearPreview / preview slot | Releases thumbnail only; does not itself replace graph/result. Service disconnection can clear preview while completed diagnostic evidence remains local |
| lastResult / lastSpatialGraph / plannerProjection | Continue consuming only actionable candidate `result`; never consult lastCompleted |
| lastCompletedPerception / describeForReview / debugMaskSummary | Local review accessor and UI/mask rendering only; completed stage/run evidence is preserved |
| EchoFlowRuntime V2 wiring | CLICK current supplier remains lastResult; preview listeners invalidate offers; privacy callback cancels agent/planner work on main thread |
| EchoFlowAccessibilityService.onAccessibilityEvent | Window-state/list events ask service for current root ownership, then runtime foreground handler, capture window guard and agent environment check; no event text is read |
| ServiceCaptureGate.foregroundPackage | Active/focused TYPE_APPLICATION root package with matching window ID; unique verified ownership or null; host is not inferred from event text |
| ServiceVisualPerception.onWindowChanged | Event epoch, exact current target/manual state validation while operation active; after release does not change completed result |
| readManualState / verifyManualState | Same window/bounds/rotation/stack/security guard; adds scalar run/target/generation context solely for DEBUG diagnosis |
| ManualDisplayPolicy.verify | Only CAPTURE_WINDOW_EVENT producer; logs EVENT_EPOCH_CHANGED or TRANSITION_TIME_CHANGED before unchanged refusal |
| ManualDisplayTransaction.guarded / cancel | Transports refusal enum, discards crop/payload, terminal callbacks ignored; no retry or success salvage |
| ServiceVisualPerception.stop / complete / release | Publishes one failure or success with run diagnostics; buffers/candidates/previews released or transferred; stop logs actual run/generation/ownership |
| LaunchReadinessMachine / stability handling | Existing bounded capture generation binding and stale frame/callback discard; unchanged capture decisions |
| MainActivity.visualPreviewChanged | Action failure still cancels manual planner jobs/dismisses stale dialogs; no promotion from review cache |
| MainActivity.Show last graph | Now calls describeForReview and existing memory preview accessor; renders preserved success plus actionState separately |
| MainActivity.capture/protected dialogs | Continue to use actionable describe for immediate refusals; protection cannot be hidden by old review |
| PlannerUiProjection / CurrentScreenPlanner | Existing age/run/generation/privacy/consistency rules and original captureFailure reporting; no request from review cache |
| V2AgentRuntimePort / controller | Current screen/expected diagnostics from lastResult and projection only; privacy/foreign cancellation and finite limits retained |
| V2ClickExecutor / service adapter | Existing run/generation/window/current-target/safety/one-shot checks; no reads of the review cache, no implementation changes |
| DEBUG fingerprint history | Existing bounded RAM-only metadata comparison, not graph/action authority; unchanged |

There is no V2 `clearGraph` function. V1 teaching/replay/semantic snapshots and their foreground
handling are separate consumers and unchanged. FRESH is a candidate lifecycle invalidation;
CAPTURE_WINDOW_EVENT is a capture transaction refusal. Neither is an OCR error.

## Review versus authority

One bounded `lastCompleted` Success reference and its existing small preview are held in RAM.
A completed unprotected foreign transition can invalidate the candidate without deleting this
evidence. Host return renders it as LOCAL REVIEW with the candidate actionState separately.
There is no persistence, image upload, duplicate full screenshot or automatic restoration.
New capture, protected transition/preference change, cancellation of an active capture and
runtime close clear review as appropriate. A newer refused attempt cannot display older success.

The direct idle host exemption remains. A still-current snapshot may supply the existing
minimized planner proposal from the host control plane, subject to existing freshness/privacy
checks. It does not authorize dispatch to the host: the unmodified service action adapter must
verify the exact actual target window and local safety before injection. `hasActionableGraph`
means an input candidate passes PlannerUiProjection, not that a gesture is authorized now.
An intermediate foreign event invalidates that candidate permanently until fresh perception;
returning to host or target never promotes the review cache into planner/CLICK state.

An active capture that has observed its requested target is still cancelled on a subsequent
foreign foreground, including host return before completion. Strict agent capture refuses
foreign foreground immediately. Initial unprotected Recents/startup handling stays under the
existing service readiness guard; there is no old graph during that arm.

## DEBUG diagnostics and retest

Tag: `EchoFlowV2Lifecycle`. Release logger is a no-op; extra diagnostic computation/platform
reads are guarded by BuildConfig.DEBUG. Every line includes event, source, runId, targetPackage,
foregroundPackage, windowGeneration, hasCompletedGraph, hasActionableGraph, invalidationReason,
uiReason. Package strings are bounded/validated. No text, goals, pixels, coordinates or JSON.

Sources include PROTECTION_CHANGED, PROTECTED_FOREGROUND, COMPLETED_FOREIGN_FOREGROUND,
ACTIVE_FOREIGN_FOREGROUND, RETURN_FROM_PROTECTED, projection/capture protection checks,
MAIN_ACTIVITY_SHOW_LAST_GRAPH and ManualDisplayPolicy.verify's two window-event sources.
Capture start/completion/stop, discarded callbacks, preview clears and explicit result clears
are also observable. A retained review should show hasCompletedGraph=true, uiReason=SUCCESS,
even when hasActionableGraph=false and invalidationReason=FRESH_PERCEPTION_REQUIRED.

```text
adb logcat -v threadtime EchoFlowV2Lifecycle:D EchoFlowV2Capture:D *:S
```

For lifecycle-only output:

```text
adb logcat -v threadtime EchoFlowV2Lifecycle:D *:S
```

On the new APK manually capture the target, wait until completion, then return through Recents
and open Show last graph. Expect the same successful run/stages for review, plus separate
actionState if a foreign intermediate window invalidated the candidate. Supply the lifecycle
lines to establish the actual package/source. Repeat protected transition and a foreign switch
before completion; these must refuse and must not promote late callback results. Physical
review behavior of this APK remains pending user confirmation.

## Regression coverage

PerceptionReviewLifecycleTest covers direct target→host exact evidence retention; intermediate
launcher→host retention with unavailable projection and stale CLICK guard; host/foreign window
rejection through the existing selector; protected foreground/toggle clearing both states;
active bound capture foreign/host cancellation and late success suppression; new failed attempt
not showing older success; stale run/generation/age refusal; sanitized lifecycle fields.
Existing capture/secure/geometry/buffer ownership, OCR/spatial, planner and CLICK tests are run
alongside all project unit tests. Unchanged implementation hashes are audited against this
pass's starting worktree, rather than HEAD, because earlier V2 work is already uncommitted.

Validation: 1,047 project unit tests passed (0 failures/errors), including all V2 tests.
assembleDebug, lintDebug, compileReleaseKotlin and git diff --check passed. Lint retains
only the 2 existing GradleDependency warnings. The 53-file implementation hash audit found
no V1/planner/model/CLICK/spatial/preprocessor changes. New APK physical review retest pending.
