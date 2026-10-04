# V2 visual CLICK authority

The user subsequently reported this single-action path physically passed with a visible
ADD reaction. The first bounded loop reuses it unchanged; see
[V2_BOUNDED_AGENT.md](V2_BOUNDED_AGENT.md) for scope, evidence limits and retesting.

This supersedes the mandatory canonical grounding/overlap path described in the older
V2 execution investigation documents. The latest physical log shows a unique geometric
winner but three distinct overlapping accessibility owners (two ancestors, one other).
The user explicitly requested the architectural correction: the validated visual bbox
owns target location; AccessibilityService provides gesture transport and safety evidence.
The new visual path is physically NOT TESTED. Historical refusals are not success evidence.

## Authorization

An explicit Execute proposed CLICK consumes one locally validated real CLICK proposal.
The private active ticket remains the exact one-shot authority through service completion.
ASK_USER, SCROLL, failed proposals, invented IDs and the fixture cannot authorize a tap.
No automatic execution follows planning. Cancellation/replanning/preview invalidation
revokes the ticket, and an accepted gesture cannot be undone by later revocation.

V2ClickGuard.resolve still requires the current completed perception/projection, exact
runId/generation, identical request projection, full graph (including geometry), capture
diagnostics and selected element ID. The existing projection stage/privacy/structural
validation and two-minute capture age are unchanged. The coordinator revalidates before
arming and repeatedly in the service's synchronous pre-dispatch checks.

V2VisualClickAuthority.locate looks up that selected element in the exact frozen graph.
It verifies the existing CaptureImageGeometry display/window mapping, scale and capture
region against the graph. VisualGraphBuilder already reversed OCR preprocessing scale
and added the verified window origin; these bbox values are physical display pixels.
No second transform is applied. The selected bbox must be nonempty and wholly inside
the captured region, expected target window and physical display. Its deterministic
center must lie inside both bbox and display. No accessibility node supplies coordinates.

The service still requires connection, no conflicting V1/capture session, exact active
target session and epoch, same foreground package/window ID/bounds/display, no masking,
no covering higher window (including IME/foreign overlays), and the unchanged deadline.
It performs the same two fresh canonical captures through the existing engine solely
for SafetyGate/CaptureSafetyGate checks. Missing, stale, incomplete, wrong-session,
foreign-package, editable, sensitive, authentication/payment or data-sensitive evidence
fails closed. These gates are unchanged. Final fresh privacy, window/occlusion, authority
and deadline checks precede the one dispatchGesture call.

The path is selected visual bbox -> validated local center -> Path.moveTo -> one 80 ms
stroke -> dispatchGesture. The five-second manual-return delay, ten-second attempt
deadline and one-second callback lifetime remain. No retries, second gestures, recapture,
OCR, replanning, app launch or agent loop are added. COMPLETED proves input transport
only; every user report retains App effect NOT VERIFIED.

## Removed target semantics

Mandatory label/descendant matching, accessibility row anchors, clickable owner selection,
cross-modal candidate/overlap thresholds, canonical action-overlap refusal, two-capture
node descriptor equivalence, and selected-node path reacquisition/refresh/click capability
checks no longer authorize V2 CLICK. Fresh canonical privacy evidence remains mandatory.
This follows the user's explicit visual execution request, which overrides the historical
contributor requirement for canonical target grounding at this V2 action boundary.

V2TargetGrounding, V2GeometricGrounding and V2ActionOverlap remain isolated diagnostic/
fixture helpers with their regression tests. Production service execution does not call
them or V2ClickGuard.ground/grounding. They are not run opportunistically during a tap.
If their diagnostic output is emitted separately, it is marked diagnosticOnly=true.
The visual path uses diagnosticOnly=false and emits no misleading semantic counts.

The retained screen/window checks are identity and freshness checks, not an independent
visual comparison. Without new perception, same-window content changes that preserve
run/window metadata can remain undetected. Keep the captured target screen unchanged
for this explicit one-shot milestone. No automatic app-effect or whole-screen semantic
equivalence is claimed. V1 provider, action resolution and safety implementations are unchanged.

## Privacy and DEBUG metadata

Screenshots, projection, canonical snapshots and geometry remain transient RAM-only.
No image/cache/file writes, projection or coordinate persistence, uploads, API keys,
Firebase/App Check changes or billing changes are introduced. Gemini still chooses an
elementId; no bbox/x/y field enters its request/response/projection.

EchoFlowV2Click visual lines contain fixed stage/failure, elementId/runId/generation,
elapsedMs, authorityMode=VISUAL, diagnosticOnly=false, visualBboxValid, visualCenterValid,
runCurrent, generationCurrent, windowSafe, privacySafe, serviceReady,
gestureDispatchAttempted, gestureCallbackOutcome and windowReason. UNKNOWN means a
check has not yet completed, not approval. No coordinates, bbox values, labels, paths,
resource IDs, screenshots, requests/responses, session tokens or secrets are logged.
Release logging remains a no-op.

A successful transport attempt should show:

```text
stage=GESTURE_DISPATCH failure=NONE ... authorityMode=VISUAL diagnosticOnly=false visualBboxValid=true visualCenterValid=true runCurrent=true generationCurrent=true windowSafe=true privacySafe=true serviceReady=true gestureDispatchAttempted=true gestureCallbackOutcome=NONE
stage=DISPATCHED failure=NONE ... gestureDispatchAttempted=true
stage=TERMINAL failure=NONE ... gestureDispatchAttempted=true gestureCallbackOutcome=COMPLETED
```

Cancellation/dispatch rejection may give CANCELLED/FAILED; neither claims app effect.
A pre-dispatch refusal logs its actual stage/failure and gestureDispatchAttempted=false.
An exception/rejection after calling transport may have gestureDispatchAttempted=true.
Inspect the failure and known/UNKNOWN check flags, not optional semantic refusal codes.

## Physical retest

```powershell
adb logcat -v threadtime 'EchoFlowV2Click:D' '*:S'
```

1. Install the new debug APK without clearing data. Enable accessibility, stop V1
   sessions, and start the filter.
2. Capture an ordinary target screen, keeping it foreground until capture completes.
   Do not scroll/navigate/change that screen afterward.
3. Return to EchoFlow and plan within two minutes. Require the correct current CLICK
   element ID, matching run/generation and NOT EXECUTED. IDs are run-local.
4. Press Execute once. Return through Recents within five seconds and leave the target
   unchanged while the scheduled attempt runs.
5. Record GESTURE_DISPATCH/DISPATCHED/TERMINAL or refusal lines. Verify at most one tap
   and inspect the app manually; COMPLETED does not establish item added.
6. Confirm the consumed proposal cannot execute again. Record device/OS, app/version,
   date, repetitions, revision/uncommitted build state and sanitized logs. Official
   TEST_MATRIX definitions/statuses remain unchanged.
