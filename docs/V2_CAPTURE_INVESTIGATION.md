# V2 manual current-screen capture investigation

Current architecture update (2026-10-04): see [V2 privacy architecture](V2_PRIVACY_ARCHITECTURE.md).
The final architecture pass separates protected-package/platform screenshot permission from
post-OCR content permission. Earlier pre-capture credential/completeness statements below are
historical and superseded by that document. Optional truncated metadata now blocks projection,
not local OCR. Mask hidden-control checks use center/substantial intersection; summaries also
retain edge-only geometry. Original refusal reasons remain visible at the planner boundary.
V1, Firebase/model/prompt, OCR/spatial grouping and CLICK implementation are unchanged by the
architecture pass. Its device retest is pending; earlier physical successes refer to prior APKs.


Scope: perception/capture only. Agent state machine, planner/model/prompt/projection, OCR,
spatial grouping and CLICK executor are unchanged in this pass. No commit/push.

`NO_CURRENT_GRAPH` is produced by PlannerUiProjection when capture is processing or the
latest result is not Success. A new capture intentionally clears old graph state; a rejected
capture must not revive the old graph. Read the perception failure/stage report to find the
upstream cause rather than interpreting this planner status as an OCR error.

Live accessibility metadata while the user reported the customization popup visible showed
one full-screen application window and a non-active/non-focused higher TYPE_SYSTEM window
covering the top display strip. This is not evidence of a separate app-dialog window in that
observed stack. The old strict policy classified every intersecting non-application window
as unknown/unsafe; it also excluded system-root ownership from its canonical selector metadata.
Exact status-bar ownership/inset matching and popup canonical-node contents require the explicit
debug probe; visual shape alone does not grant permission or identify a window as a system bar.

The service now positively classifies only a platform-signed TYPE_SYSTEM root with matching
window ID, supported default display, inactive/unfocused state and bounds exactly equal to
Android WindowMetrics status/navigation-bar insets as a verified system bar. Failed or missing
evidence leaves it unverified and blocked. Notifications, unknown overlays, IME, permission
screens and foreign windows do not get an exemption based on their size or package alone.
API 34+ already uses takeScreenshotOfWindow on the selected app window, which excludes other
windows. API 30–33 still masks all higher intersecting window regions, including verified bars,
before stability/OCR. Secure screenshot errors and canonical credential/privacy gates remain.

Manual V2 Capture now arms the existing bounded runtime and asks the user to return through
Recents within eight seconds. It no longer relaunches the app launcher activity, which could
replace/dismiss the intended popup. Manual perception uses the same strict covering selector
as agent perception, selects a safe higher same-app modal when one exists, and checks privacy
and exact current binding again at final publication. No second capture/OCR/stability pipeline.

DEBUG tag EchoFlowV2Capture logs window ID/type/layer/display, active/focused/accessibility-
focused flags, bounds, root availability/window match/package/class/child count and verified
system-bar status. visibleBounds is only nonempty geometry, not proof of visibility. It logs
selected permission/rejection, screenshot outcome/error code, and final stage statuses. Titles
and content descriptions are not read/logged. rootInActiveWindow is identified by window ID.

The DEBUG-only Inspect windows (no screenshot) control selects one target and waits four seconds
for Recents return. It reuses the service's bounded canonical engine; no new tree walker. Node
text/resource IDs are emitted only for that target's privacy-approved, noneditable nonsensitive
canonical nodes, capped at forty. Service-connect/ordinary capture diagnostics do not emit node
text. No node text or images are written to repository files; release diagnostics are no-ops.
The diagnostic snapshot is not a perception result and never authorizes actions/capture.

Files changed in this pass: MainActivity.kt, EchoFlowAccessibilityService.kt, ServiceCaptureGate.kt,
ServiceVisualPerception.kt, TargetWindowSelector.kt, VisualPerceptionRuntime.kt,
PerceptionRunLifecycleTest.kt. Added: VerifiedSystemBar.kt, VerifiedSystemBarTest.kt,
debug/release V2CaptureDiagnostics.kt and this document.

Tests cover fresh graph replacement for both same-window content changes and new modal-window
IDs, newer run IDs and stale result rejection, secure/missing-root capture failure with no
reusable graph, exact positive bar evidence, foreign/unknown overlays, and display bar masking.
Existing selector, privacy, stability, planner/projection and CLICK tests remain required.

Manual procedure:
1. Enable the service, open the desired ordinary target state, then return to EchoFlow.
2. Inspect windows (no screenshot), select the target, return through Recents within four seconds.
3. Read EchoFlowV2Capture logs: activeRoot versus window IDs, root child/canonical node counts,
   ordinary labels/resource IDs, exact gate rejection and verifiedSystemBar evidence.
4. Capture app screen, select the target, return through Recents within eight seconds. Wait for
   completion, then return and Show last graph. Require screenshot/OCR/flat/spatial stages SUCCESS.
5. Execute the existing one-shot ADD action; with customization UI visible, repeat steps 1–4
   without relaunching the target. Require a newer run containing only the current visible controls.
6. Only then run the current-screen planner against that fresh graph. No loop success is claimed.
7. Test foreign/unknown covering UI and Stop/cancellation separately; safe refusals remain valid.

Logcat: adb logcat -v threadtime EchoFlowV2Capture:D '*:S'
No image/log redirect to a repository file. Record device/OS/app version, date, repetitions and
sanitized results separately; physical capture success remains unverified until the retest.

## Device metadata confirmation

The user-triggered popup probe confirmed that rootInActiveWindow matched the selected target
application window. The canonical snapshot was complete and privacy-approved, with 53 nodes,
8 text-bearing nodes and 32 resource-ID-bearing nodes. The popup subtree was populated,
including a standard bottom-sheet container and radio-button rows. Many option-row nodes had
resource IDs but no text, so OCR remains necessary for their visible labels. No device node
text is recorded in this document or other repository files.

The sole higher covering window had a SystemUI root, inactive/unfocused status and an exact
match to the platform status-bar inset. verifiedSystemBar=true; selection allowed=true;
capture rejection NONE; unknown/foreign covering counts zero. This confirms the previous
unknown-cover rejection matched system chrome rather than an empty popup accessibility tree.
Only one target application window was present while the popup was visible. A pre-open menu
window-ID baseline is still needed to determine whether opening it allocated/replaced that
window; no Activity/new-window inference is made from its visual appearance.

Manual arming initially had another source-level defect: crossing Recents could report foreign
foreground before the first target binding and terminate without a screenshot. The manual
initial TARGET_NOT_READY path now waits on metadata only, within the unchanged eight-second
launch bound. It cannot recover capture/privacy errors or wait after a prior target binding.
Agent post-action strict refusal is unchanged. No foreign pixels or text enter perception.

## Padded window-surface capture failure

The next user-reported manual capture failed with BITMAP_GEOMETRY_MISMATCH before OCR:
buffer 1496 x 3024, display 1272 x 2800, selected window (2,33)-(1244,2768),
coordinateSpace UNRESOLVED. A subsequent read-only default-display query confirmed physical
size 1272 x 2800. A subsequent target-window query reported frame (0,0)-(1272,2800)
and surfaceInsets (112,112,112,112). These later observations were not simultaneous with
the failing capture and do not authorize a capture-time coordinate transform.

The buffer dimensions equal the full display plus those surface insets on each axis:
1272 + 112 + 112 = 1496; 2800 + 112 + 112 = 3024. This strongly supports surface padding
as the buffer-size cause. The smaller, offset accessibility bounds also suggest a transition,
but no capture-time animation metadata confirms that part of the diagnosis.

Android 16 AOSP AccessibilityInteractionController.takeScreenshotOfWindowUiThread captures
the target ViewRootImpl surface with childrenOnly=false and no explicit source crop:
https://raw.githubusercontent.com/aosp-mirror/platform_frameworks_base/android-16.0.0_r1/core/java/android/view/AccessibilityInteractionController.java
The public ScreenshotResult provides a buffer, color space and timestamp; it does not provide
surface insets or a buffer-to-screen transform:
https://developer.android.com/reference/android/accessibilityservice/AccessibilityService.ScreenshotResult

No guessed symmetric crop, hard-coded 112-pixel offset, scaling tolerance, shell-based runtime
mapping, private target API or display-capture fallback was added. The existing strict geometry
classifier remains unchanged. A regression test rejects this padded buffer with both the observed
transition-sized bounds and settled full-display bounds. Waiting for Recents to settle alone
does not establish a mapping for the padded surface. Another identical attempt is not required
to confirm this size failure. Manual fresh-graph success remains unverified; a trustworthy
capture-time mapping or separately reviewed safe transport change is still needed.

## Phase 1 public API findings and transport proposal (historical)

This section records the original Phase 1 proposal. The user subsequently approved Phase 2
with amendments; the Phase 2 section below is authoritative for the implemented behavior.
The original investigation phase changed only this document.

### Public API finding: no exposed surface mapping

- takeScreenshotOfWindow accepts a window ID, executor and callback; it does not accept or
  return a public source crop, surface insets or coordinate transform.
  https://developer.android.com/reference/android/accessibilityservice/AccessibilityService#takeScreenshotOfWindow(int,java.util.concurrent.Executor,android.accessibilityservice.AccessibilityService.TakeScreenshotCallback)
- ScreenshotResult exposes only HardwareBuffer, ColorSpace and timestamp. Buffer dimensions
  identify its extent, not its content origin or padding.
  https://developer.android.com/reference/android/accessibilityservice/AccessibilityService.ScreenshotResult
- AccessibilityWindowInfo exposes screen bounds/region, ID, display, layer and ownership-related
  metadata. API 34 getTransitionTimeMillis reports the last bounds transition; it is not a
  surface transform or proof that animation has finished.
  https://developer.android.com/reference/android/view/accessibility/AccessibilityWindowInfo
- Android 16 AOSP's window screenshot path checks FLAG_SECURE and captures the ViewRootImpl
  surface without an explicit source crop. The newer internal window-surface-info callback is
  hidden implementation detail, not an available production mapping API.
  https://raw.githubusercontent.com/aosp-mirror/platform_frameworks_base/android-16.0.0_r1/core/java/android/view/AccessibilityInteractionController.java

Conclusion: this padded per-window capture cannot be mapped trustworthily with these public
APIs. This does not invalidate existing exact-size captures; it prohibits inventing a transform
for the unresolved surface. The later ADB insets are diagnosis only. No hard-coded padding,
symmetric-padding inference, guessed scale, hidden API, shell authority or size tolerance.

### Proposed design: verified display capture, then exact local crop

Limit the initial change to V2 manual API 34+ capture on the default display. Keep API 30-33
behavior and unsupported API outcomes unchanged; do not expand to secondary displays. Select
the new transport before issuing requests, not as an automatic fallback after a failed capture.
Reuse the service-owned gate, canonical snapshot/privacy engine, existing bounded lifetime and
perception pipeline. Do not change agent state transitions, planner, OCR, spatial graph or CLICK.

1. Require the exact active capture token/run and generation, verified target package/root/window
   ID, foreground ownership and a fresh complete canonical credential-safe snapshot. Start a
   service-owned monotonically increasing window-event epoch before the secure probe. Platform
   objects remain synchronous/local to the service; store only immutable scalar metadata.
2. On the exact selected window ID, call takeScreenshotOfWindow once as a secure-window probe.
   On success immediately close its HardwareBuffer without wrapping it, sampling pixels, OCR,
   preview or logging content. A padded success buffer is acceptable only for this security probe;
   it supplies no geometry authority. Any error terminates the attempt.
3. Immediately before takeScreenshot(Display.DEFAULT_DISPLAY), freshly read the selected
   window, full window stack and display geometry. Recheck the canonical credential gate and
   exact ownership. Save bounds B, ID, display ID, layer, active/focused state, event epoch,
   transition timestamp, rotation and relevant stack metadata. Require B nonempty and wholly
   inside display D; reject partial bounds instead of clamping. Require a rectangular target
   region matching B, otherwise refuse an unsupported region. No guessed crop rectangle.
4. Use public real-display metrics for D. Corroborate with full-display WindowMetrics from the
   correct default-display context when available. EchoFlow's activity/current-window metrics
   alone are not target-display authority. Conflicting/unavailable metrics fail closed. Require
   identical display size and rotation in the post-read. Do not subtract system-bar insets from D.
5. Request one display screenshot. On callback, before pixel conversion/processing, immediately
   reread current target/window-stack/display metadata through the service. Require the same
   verified target ID/package/display, identical B, layer/foreground evidence and stack policy,
   unchanged display geometry/rotation and unchanged window-event epoch. Any
   TYPE_WINDOWS_CHANGED delivered from the initial read through the post-read refuses, even
   if the bounds returned to B. Also reject a changed transition timestamp. Recheck credential
   safety before permitting any image processing. No stale probe permission crosses a rebind.
6. Require HardwareBuffer width/height exactly equal D.width/D.height and the software copy
   exactly equal the buffer. No resizing to repair transport dimensions. Reject any mismatch.
   Crop using B exactly, in memory only. Mask approved system-bar intersections before OCR.
   Discard the full-display hardware/software buffers promptly; only the approved crop enters
   the existing local stability/OCR pipeline. Crop-local coordinates map by B.left/B.top to
   display coordinates; retain D as the graph's screen extent. Existing documented OCR
   preprocessing may still downsample after verified mapping; it cannot repair transport geometry.
7. Revalidate the same token/generation, target, privacy and event epoch at final publication.
   A late event/cancellation invalidates the candidate and releases all buffers. Do not revive
   an old graph, issue a replacement request after refusal, or queue a retry. Existing normal
   stability sampling is not permission to retry a rejected transport transaction; each accepted
   sample would need its own bounded secure-probe/display transaction.

### Handling a-d

a. Secure-window gate: the canonical credential gate does not independently expose a target
   FLAG_SECURE bit; its secureWindowDetected input is currently populated from window-screenshot
   failure. Therefore it cannot replace the probe. Refuse ERROR_TAKE_SCREENSHOT_SECURE_WINDOW
   as existing SCREENSHOT_SECURE_WINDOW; all other probe failures also refuse. Display success
   or dark pixels never proves non-secure content. Preserve canonical password/OTP/authentication/
   payment checks. A successful pre-probe proves only that that request was permitted at that
   instant; see the security race below. Do not implement until that limitation is reviewed.

b. EchoFlow overlay: propose refusal, not hiding, to avoid modifying V1 overlay lifecycles.
   Refuse any EchoFlow-owned overlay intersecting B in either read; a service-owned registry
   reporting a potentially intersecting visible overlay also refuses even if windows omit it.
   Unknown accessibility-overlay ownership fails closed. No overlays are allow-listed.

c. Rate limit: both probe and display ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT map to existing
   SCREENSHOT_INTERVAL_TOO_SHORT and terminate immediately. No retry, delay-and-reissue or
   fallback. Existing service spacing can avoid knowingly issuing too soon; vendor behavior
   still governs. Android 16 AOSP maintains separate per-window and display request timestamps,
   but this is not a public/vendor guarantee. Probe adds an extra request per sample.
   https://raw.githubusercontent.com/aosp-mirror/platform_frameworks_base/android-16.0.0_r1/services/accessibility/java/com/android/server/accessibility/AbstractAccessibilityServiceConnection.java

d. Occlusion: compare full before/after stacks. Refuse every intersecting higher-layer window,
   including foreign, unknown, IME, notification, permission, accessibility overlay or another
   same-package window. Select a verified current top target modal before the transaction; do
   not ignore a second window covering it. Conservatively refuse equal-layer ambiguity too.
   The only proposed explicit exception is the existing positively verified platform system-bar
   policy: platform signature, matching root/window ID, TYPE_SYSTEM, inactive/unfocused,
   default display and exact platform-inset bounds. Mask its exact intersection with B before
   OCR; never include its labels in the target graph. Missing evidence refuses. No generic
   SystemUI package exception or size heuristic. Transparent/partial target windows require
   extra caution about underlying foreign pixels; fail closed when ownership cannot be established.

### Proposed refusal codes (not added to enums yet)

New codes:
- DISPLAY_CAPTURE_GEOMETRY_UNAVAILABLE: real display/metrics evidence missing or conflicting.
- DISPLAY_CAPTURE_GEOMETRY_CHANGED: display size/rotation changed across the request.
- TARGET_CROP_OUT_OF_DISPLAY: empty, partial/off-screen or unsupported nonrectangular crop.
- CAPTURE_WINDOW_EVENT: any intervening TYPE_WINDOWS_CHANGED or changed transition timestamp.
- CAPTURE_OVERLAY_INTERSECTION: EchoFlow/another accessibility overlay intersects the crop.
- CAPTURE_OCCLUDED: non-allow-listed higher-layer intersection or equal-layer ambiguity.
- CAPTURE_SECURE_PROBE_FAILED: probe failed without a more specific existing SDK refusal.
- CAPTURE_TRANSACTION_EXPIRED: missing callback or transaction exceeding the existing bound.

Reuse existing BITMAP_GEOMETRY_MISMATCH, TARGET_WINDOW_CHANGED, TARGET_GEOMETRY_CHANGED,
TARGET_FOREGROUND_LOST, SCREENSHOT_SECURE_WINDOW, SCREENSHOT_INTERVAL_TOO_SHORT,
SCREENSHOT_NO_ACCESS, SCREENSHOT_INVALID_WINDOW, SCREENSHOT_INVALID_DISPLAY, CANCELLED,
and credential/privacy refusals where applicable. Codes are diagnostic reasons, not permission
to retry or bypass a gate. Final names/mapping would be reviewed during implementation.

### Planned tests (not implemented in Phase 1)

- Exact-display positive case with an inset rectangular target: crop dimensions and physical
  coordinate origin correct; no guessed padding or scaling. Existing padded-surface regression
  continues rejecting 1496 x 3024 as an image mapping.
- Reject one-pixel mismatch, padded/scaled/rotated buffer, inconsistent metrics, changed rotation,
  zero/negative size, partial/off-display and nonrectangular target geometry.
- Reject ID/package/display/root mismatch, lost foreground, changed B/layer/stack, same-package
  replacement modal, bounds A-B-A with equal endpoint bounds but changed epoch/timestamp.
- Reject any intervening window event, including an unrelated window; reject late events before
  publication, cancellation/service disconnect and late callbacks without publishing an old graph.
- Secure probe refusal prevents display request; successful probe buffer closed immediately
  without conversion/OCR; unknown errors and interval errors terminate with no additional request.
- Both reads refuse intersecting own/foreign/unknown overlays, IME, notifications, permission UI,
  same-package covering windows and ambiguous layers. Exact verified bars masked; unverified
  lookalikes refuse; outside-crop bars do not create target text.
- Fresh canonical credential failures before probe/before display/after callback prevent OCR;
  unsafe or incomplete state never authorizes capture processing. Transaction timeout releases
  buffers, including callbacks arriving after refusal. Exercise all hardware/software ownership paths.
- Existing V1, geometry, planner/projection, CLICK and agent tests remain green. Physical success
  requires user evidence: popup, accepted exact display geometry/stable bounds, then OCR runs.

### Risks and open questions

- Secure-probe/display race: no public atomic check-and-display-capture API exposes the current
  target FLAG_SECURE or a secure-content mask. A target may change secure flags between calls
  without a usable accessibility event. Equal bounds and epoch do not close that race. The probe
  is stronger than accepting display success alone, but is not equivalent to per-window secure
  refusal on the actual captured frame. This is an approval blocker if strict equivalent refusal
  for every flag change is required; no pixel-based security guess is proposed.
- Accessibility notifications and bounds reads are asynchronous, not an atomic compositor
  snapshot. Delayed events or an unchanged-bounds surface animation may escape the endpoint
  guard. Use getTransitionTimeMillis as an additional refusal signal, not proof of stability.
  Existing local visual stability remains required; OEM Recents behavior needs physical testing.
- Display capture temporarily contains non-target pixels in RAM, unlike per-window capture.
  Never OCR, preview, persist or upload those pixels. Immediate crop/mask and disposal reduce
  exposure but cannot establish privacy for transparent target holes or absent window metadata.
- Conservative event/occlusion checks may refuse frequently. No reliability improvement through
  weakening gates, ignoring events, automatic retries or extending deadlines is proposed.
- WindowMetrics context and device rotation behavior must be verified with public API tests.
  API 30-33 cannot use this new secure probe and is outside the initial proposed change.
- Probe requests add latency and rate-limit pressure. Any approved implementation must fit the
  existing deadline and use no error recovery. No physical success is claimed.

Phase 1 originally stopped for approval. Approval with amendments was then received; see below.


## Phase 2 implemented manual transport (2026-10-04)

User approval includes secure probes before AND after display capture, immediate full-buffer
release, strict system-bar masking, no transparency exceptions and best-effort event evidence.
This section supersedes conflicting parts of the historical Phase 1 proposal. No commit/push.

Scope is manual V2 capture on API 34+ only. ManualDisplayPolicy.enabledFor explicitly excludes
agent capture and API 30-33. The agent/controller, V1, planner/model/prompt, OCR engine, spatial
builder and CLICK executor are unchanged by this phase. Shared service plumbing routes the
new manual transport; it does not add another OCR, tree walker, executor or state machine for
an agent. Existing bounded local visual stability sampling continues; transport refusals are
terminal and are never retried. Manual API 34+ metadata safety retries are disabled too.

### Request and safety sequence

1. The existing service capture gate selects the current target and requires complete fresh
   canonical credential-safe metadata. Exact active operation/run/generation must remain current.
2. ManualDisplayTransaction reads verified scalar metadata and issues one pre-probe using
   takeScreenshotOfWindow on that exact window ID. Its buffer is closed immediately without
   wrapping, copying, OCR, preview, sampling or pixel logging. Any probe SDK failure, including
   secure/interval/no-access/invalid-window/unknown errors, terminates CAPTURE_SECURE_PROBE_FAILED.
3. Immediately before takeScreenshot(DEFAULT_DISPLAY), the service rechecks privacy, matching
   root/package/window ID, selected bounds, display and occlusion. The public default-display
   real size is corroborated against maximumWindowMetrics. No activity-sized metrics or inset
   subtraction is used. Target bounds must be nonempty, fully inside the display and rectangular.
4. On the display callback, before conversion, fresh metadata must match the pre-read: window
   ID, target/root ownership, bounds, display size, rotation, layer and window inventory. Changed
   bounds/ID refuse TARGET_CHANGED; changed rotation/display refuse DISPLAY_CAPTURE_GEOMETRY_CHANGED.
   Every higher/equal-layer intersecting window is occluding, irrespective of assumed transparency.
5. Require the returned HardwareBuffer's size to equal the real display exactly, and the full
   software copy to equal the buffer. Any mismatch refuses BITMAP_GEOMETRY_MISMATCH. Copy to a
   distinct exact-bounds crop (including for a full-screen target), fill approved mask regions
   solid WHITE, then recycle the full software bitmap and wrapped hardware bitmap in finally.
   The transaction closes the HardwareBuffer in finally before initiating the second probe.
   Full-display pixels cannot reach OCR/preview/stability. Only the cropped, masked RAM bitmap
   is retained while waiting for the post-probe. A crop allocation/mask failure recycles its crop.
6. Issue one post-probe on the same target window ID. It is scheduled once at the ordinary
   350ms request-spacing boundary to avoid knowingly violating same-window probe spacing;
   this is first-request scheduling, not retry-after-error. Any error refuses
   CAPTURE_SECURE_PROBE_FAILED and releases the crop. Recheck exact metadata and privacy afterward.
   Only then hand the approved crop to the existing worker/stability/OCR pipeline.
7. Revalidate manual scalar evidence at worker completion, window events and final publication.
   Cancellation, service loss or existing launch deadline ends the transaction; the deadline
   reports CAPTURE_TRANSACTION_EXPIRED. Late display callbacks close their hardware buffers
   without conversion; late probes close their buffers and cannot authorize another request.

Both probes bracket display capture. For this ordinary unprivileged screenshot path, Android's
compositor excludes FLAG_SECURE layers from display capture (secure areas are blacked out).
A secure-flag race therefore fails safe as black pixels rather than leaking secure content.
The two probes additionally refuse a secure state observed at either endpoint. No permission
or privileged secure-capture capability is requested, and no target FLAG_SECURE is changed.
Black pixels are not treated as positive proof of safety or synthesized into UI content.
Android may still return an empty OCR result. OEM compositor correctness is a platform dependency.
Public FLAG_SECURE contract:
https://developer.android.com/reference/android/view/WindowManager.LayoutParams#FLAG_SECURE

The accessibility event epoch/transition timestamp guard is best-effort corroboration. Changed
observed epochs/timestamps refuse CAPTURE_WINDOW_EVENT, including bounds that change and return.
Absence of an event is not proof of no animation. Before/after verified ID+bounds+display+rotation
(and ownership/privacy/occlusion) equality is the authoritative acceptance guard. Reads and event
callbacks cannot atomically sample the compositor; unchanged-bounds animation remains a physical
verification concern, with the existing local visual stability checks preserved.

### System bars and overlays

An exception requires ALL: TYPE_SYSTEM, known SystemUI owning package, and bounds touching a
real display edge. Production additionally requires matching root/window ID, platform signature,
inactive/unfocused state and the existing exact platform status/navigation-inset classification.
The known OS SystemUI package is com.android.systemui, not a target-app-specific selector.
Other/OEM package names get no guessed exemption. The exact intersection with the target bounds
is filled solid WHITE before stability/OCR. maskedRegions in CaptureDiagnostics records only
these display-coordinate rectangles. Unknown system ownership, non-edge system UI, IME,
notifications, foreign/same-app covering windows and accessibility overlays refuse CAPTURE_OCCLUDED.
EchoFlow overlays are refused when intersecting; no V1 overlay hiding/lifecycle change is added.
No assumption about transparent windows can exempt an intersecting higher layer.

### Diagnostics and implementation files

CaptureDiagnostics retains captureMode WINDOW_API_34_PLUS as the existing crop-to-screen
mapping contract and separately reports transport=DISPLAY_CROP_API_34_PLUS. The verified crop
maps to that window's exact screen origin using the unchanged CaptureImageGeometry classifier.
It also reports displayBufferWidth/Height and maskedRegions. Graph dimensions describe the crop;
its screen extent remains the real display. These scalar diagnostics have no pixel/text codec.
No new on-screen text/pixel logs, files, cache, persistence, uploads, shell/private APIs or taps.

Added ManualDisplayTransaction.kt (pure transaction/policy and tested resource boundary),
ServiceManualDisplayPort.kt (public SDK adapter), and ManualDisplayCaptureTest.kt.
Updated ServiceCaptureGate.kt, ServiceVisualPerception.kt, CaptureDiagnostics.kt, VisualModels.kt,
and the service's existing V2 event forwarding to pass the TYPE_WINDOWS_CHANGED indication.
No execution/agent/planner changes are made. The old geometry regression remains unchanged.

### Verification and physical retest

Tests cover scope restriction; exact display and crop origin; padded/one-pixel/rotated/invalid
buffer rejection; metadata equality; bounds changing and returning; stack/layer changes;
off-display/empty/nonrectangular crops; all higher/equal window types; every bar condition;
exact mask intersections; both failed probes; all display errors; credential failures at every
read; resource release on success/refusal/cancellation/timeout/service loss/late and duplicate
callbacks; already-cropped image disposal after a failed post-check. The production Android
payload uses the same ReleasingDisplayPayload ownership boundary exercised by these tests.
Android graphics/compositor behavior and actual OCR success still require physical evidence.

Required checks: testDebugUnitTest, assembleDebug, lintDebug, git diff --check (including new files).
Validation: 981 tests, zero failures/errors; assembleDebug, lintDebug and compileReleaseKotlin
passed. Lint retains the existing dependency-update warnings; no new graphics/KTX dependency.
The checked debug APK was installed using adb install -r --no-streaming; ADB returned Success.
Existing app data was retained. No app was launched and no controls were tapped by the assistant.
Physical success is NOT CONFIRMED. After installing the debug APK without clearing app data:
1. Reconnect EchoFlow accessibility if the update does not reconnect it automatically.
2. Manually open the customization popup in the target app. Do not relaunch the app afterward.
3. Return to EchoFlow, tap V2 - Capture app screen, choose the target, immediately return through
   Recents within eight seconds and leave the popup undisturbed for at least ten seconds.
4. Return to EchoFlow and Show last graph. Confirm transport DISPLAY_CROP_API_34_PLUS,
   displayBufferWidth/Height equal the real display, screenshot SUCCESS and OCR SUCCESS.
   Report any refusal exactly; there is no automatic retry. Only the user can confirm success.
Logcat: adb logcat -v threadtime EchoFlowV2Capture:D '*:S'
Do not redirect image or on-screen-text diagnostics into repository files.

## User-provided physical confirmation

The user supplied a 12-page PDF report after the Phase 2 install. Its screenshots show one
successful manual customization-popup perception run (runId=1) on Android API 36. The previously
connected device was a OnePlus CPH2767; the PDF itself does not independently show the device
model or target app version. Report reviewed on 2026-10-04; the exact test date is not printed.
Repository HEAD remains a7b2c99 with this implementation uncommitted, so HEAD alone does not
identify the tested changes. No source PDF, screenshot, OCR labels or node text is copied into
the repository. This is one user-provided run, not repetition/reliability evidence or T1-T14,
B1-B3 or other official matrix evidence.

Sanitized scalar evidence:
- V2 Perception, screenshot, OCR, flat graph and spatial graph: SUCCESS, matching runId=1.
- transport DISPLAY_CROP_API_34_PLUS; display buffer, target bounds and capture extent all
  1272 x 2800; DISPLAY_SPACE; zero origin; CAPTURE_MATCHES_DISPLAY.
- Complete credential-safe canonical snapshot: 53 nodes, ALLOW_LOCAL_PERCEPTION, no blocker.
- Final frame STABLE; stabilityReached=true; four samples; generation=1; zero rebinds,
  stale callbacks, invalid-window recoveries and metadata safety retries; no launch timeout.
- OCR processed extent 818 x 1800; primary OCR accepted 25 lines/elements; no truncation,
  original-image OCR fallback or rejected bounds. Spatial graph: 9 groups, 360 relations,
  25 contexts. Total 7850ms; final capture 445ms; OCR 272ms.
- maskedRegions contains one exact top-edge strip. The displayed maskedWindowCount=0 disagrees
  with that one rectangle. This is a diagnostic counter inconsistency; the report alone cannot
  independently verify masking pixels. No runtime counter repair is made in this review.

The report meets the agreed capture acceptance criterion for this run: the manual popup was
captured with exact display geometry and selected as stable, and OCR ran successfully. It does
not establish CLICK execution, planner success, an agent loop, secure/occlusion physical refusal
coverage or repeated success. No further capture repeat is required merely to confirm this
single success; any next runtime/planner/execution work needs its own explicit scope.


## Accepted capture follow-up: mask provenance and read-only summary

Source inspection on 2026-10-04 identifies the wrong field in the accepted report:
`maskedWindowCount=0`. The display-crop callback originally set the count, but
`ServiceVisualPerception.updateDiagnostics` subsequently merged a fresh target-selector
inventory whose window-capture count was zero, while retaining the previous `maskedRegions`.
This explains the contradictory metadata. The physical report does not independently prove
pixel masking; the source path does require positive verification before producing a mask.

`ServiceCaptureGate.manualDisplayState` verifies the system window's type, matching root/window
ID, known SystemUI package, platform signature, inactivity/unfocused state, default display and
exact platform system-bar inset bounds. `ManualDisplayPolicy` additionally requires a display
edge and intersection with the target. Unknown or other occluders still refuse. No package,
layer transparency or buffer-padding inference replaces this gate.

The correction carries immutable, local-only `CaptureMaskContributor(windowId, region)` evidence
from that verified policy through diagnostics updates. Count is the number of distinct verified
contributing window IDs, while regions are distinct rectangles: two verified windows can contribute
one identical rectangle. Non-intersecting/lower windows contribute neither count nor regions.
Fresh selector inventories preserve this evidence together. Inconsistent count/region/provenance
is a terminal `CAPTURE_MASK_EVIDENCE_INVALID`, never silently repaired for publication.

The DEBUG button **V2 - Last capture mask summary (read only)** renders retained geometry only:
mask rectangles, intersecting flat-graph element IDs, and overlapping canonical clickable bounds.
It performs no capture, tree traversal, planner call or action. OCR elements have no clickability
field; clickability comes from the existing complete privacy-approved canonical snapshot's visible
nodes with clickable capability or ACTION_CLICK. It is not inferred from OCR labels. Intersections
require positive area; boundary-only contact is not overlap. Neither text nor resource IDs, pixels,
node IDs or other content appear in this summary or any new log. UI state saving/autofill is disabled.

A visible canonical clickable rectangle intersecting a verified mask causes terminal
`CAPTURE_MASKED_CLICKABLE`, including before backend capture and during post-probe/final validation.
The retained summary explicitly says `clickableOverlap=true`, `refusalRequired=true` and WARNING;
no successful graph/preview is published. For a refusal before OCR, graph IDs are UNAVAILABLE,
not an empty successful match list. Failed captures can show the verified proposed mask plan;
this is not evidence that masking was applied to pixels. This conservative check can refuse a
large clickable ancestor extending into a bar even if its actual interactive area is smaller.
The summary is diagnostic geometry, not grounding or execution authority.

Tests cover the inventory-overwrite regression, distinct contributing windows versus deduplicated
rectangles, duplicate/no-contribution windows, rejection of unverified/type/edge violations,
inconsistent evidence, text-free graph-ID rendering, edge contact, pre-capture clickable refusal,
post-probe crop disposal, and read-only runtime rendering for success/failure/in-progress states.
These follow-up changes have no new physical evidence and do not change the acceptance of the
user's single earlier capture. The mask-only follow-up performed no planner/CLICK work or APK install; the later fingerprint
follow-up tracks its installation separately in V2_CAPTURE_FINGERPRINT.md.

## Revised fingerprint: DEBUG diagnostic implementation

The earlier resource-ID/class proposal and fixed 0.95 threshold are superseded. See
[V2_CAPTURE_FINGERPRINT.md](V2_CAPTURE_FINGERPRINT.md) for populated-field evidence, the
explicit volatile/stable-anchor classifier, actual score formula, distribution-based pilot
calibration, tests, RAM-only history and seven-capture device protocol. This implementation
has no planner, CLICK or state-machine consumer and does not authorize state equivalence.

Prior mask-fix validation:
Follow-up validation on 2026-10-04: `:app:testDebugUnitTest` passed 991 tests (zero
failures/errors/skips, ten additional mask/summary regressions); `:app:assembleDebug`,
`:app:lintDebug` and `:app:compileReleaseKotlin` passed. Lint retains two existing
GradleDependency warnings, no errors. Tracked and untracked whitespace checks passed.
Branch remains exp/visual-semantic-agent; no commit, push, installation or physical action.
