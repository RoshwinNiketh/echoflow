# V2 visual perception — Milestone 1

V1 remains the accessibility-based teaching/replay fallback. Dynamic screens can expose
incomplete or unstable semantics; V2 explores pixel-based perception. This milestone
implements one requested benchmark: bounded visual sampling followed by final-frame OCR,
with no action planning or dispatch.
Formal screenshot quality, OCR accuracy and box accuracy evidence remain **NOT TESTED**;
user-reported observations below do not change prescribed test statuses.
No existing T1–T14, B1–B3 or F1–F8 evidence status changes.
The latest milestone request reports physically successful perception on YouTube,
Zomato cold/home and Zomato dynamic menu UI. The new post-OCR spatial layer is documented
in [V2_SPATIAL_UI_GRAPH.md](V2_SPATIAL_UI_GRAPH.md); its own physical retest remains pending.
It consumes only the completed flat graph, adds separately measured spatialGraphMs and
bounded groups/contexts to the existing benchmark, and adds no screenshot persistence,
LLM, network, icon recognition or action dispatch. V1 behavior remains unchanged.
The user reported an Android 16 physical attempt refused with TARGET_NOT_READY before
OCR. This establishes a readiness failure, not successful capture/OCR or performance.
The previous generic message did not identify which readiness clause failed. Device
model, app/version, repetitions and redacted evidence for that attempt were not supplied.
An earlier user-reported Android 16 / SDK 36 YouTube attempt reached window capture
with one active/focused matching application window, 1272×2800 window/display/payload,
no masks, and EMPTY_RESULT. Reported readiness was 1,039 ms; capture/preprocess/primary
OCR/graph/total were 12/11/91/0/197 ms. This exercises selection and invocation, but
without a pixel preview or raw OCR counts it does not establish screenshot content or
locate the OCR failure. These are user-reported scalar observations, not a reproducible
benchmark or prescribed evidence. Device model, app/version, date, repetitions, exact
worktree identity and redacted evidence are still missing. Official test statuses stay unchanged.
An earlier user report identifies transitional/loading frames when launching YouTube
cold and when reopening it. This motivates bounded visual stability instead of the first
ready-window screenshot.
An earlier user-reported Android 16 hot/already-open YouTube run showed a correct settled
preview, 1272×2800 capture, 818×1800 OCR and 35 accepted elements with zero rejections.
Reported capture/preprocess/OCR/graph/total were 8/10/287/4/2250 ms; stability reached
after three samples, 984 ms and two transitions (last diff .004). Raw counts were
515 text characters, 29 blocks, 35 lines and 87 word elements. This supports one
successful hot-path observation under the previous policy. In the cold/force-stopped
case the user reported hardware dimensions but zero stability samples and no OCR/graph.
The exact failure code, device model, app version, repetitions and worktree identity
were not supplied. Cold-start success with the new launch policy remains **NOT TESTED**.

An earlier user report supplies two further Android 16 / SDK 36 observations. A true
cold force-stop run returned SUCCESS with 27 accepted lines, 317 raw characters,
23 blocks, 27 raw lines and 51 words; capture/preprocess/OCR/graph/total were
9/11/226/8/8327 ms. Generation 2, one same-package rebind and one stale callback were
reported. Provisional stability started at 7338 ms, but the launch cutoff at 8021 ms
preceded its 750 ms confirmation endpoint (8088 ms). The result used
LATEST_ON_LAUNCH_TIMEOUT despite a last diff of .007. A subsequent hot run failed
BITMAP_GEOMETRY_MISMATCH: capture/display were exactly 1272×2800, while accessibility
window bounds were (3,6)–(1269,2793), or 1266×2787. These scalar reports motivate only
the bounded confirmation grace and exact coordinate-space classification below.
Both fixes still require physical cold/hot retesting. Device model, app version,
date, repetitions, exact worktree identity and redacted evidence remain unspecified;
these observations do not change formal test statuses.

The latest user-reported Zomato test of the committed V2 milestone on this branch
selected one correct active/focused application window on Android 16 / SDK 36,
1272×2800, with TARGET ownership. It then failed SAFETY_REJECTED / PRIVACY_SENSITIVE
at 786 ms, before any screenshot, stability sample, preview or OCR. Target binding
was generation 1 at 765 ms with no rebind. This establishes a local pre-capture policy
refusal; it is not an Android secure-window error or ML Kit failure. The previous
diagnostic did not distinguish which action-gate condition fired, so the exact
Zomato node/condition cannot be recovered from this report. No screenshot or UI text
was requested or retained to infer it. The capture-safety change below remains
physically unverified; device model, app version, date, repetitions and exact tested
artifact identity were not supplied. The current repository base is e945734.

## Architecture

MainActivity app picker → in-memory VisualPerceptionRuntime → service-owned
ServiceVisualPerception → package-owned LaunchReadinessMachine → current target-window generation →
takeScreenshotOfWindow(windowId) on API 34+, or takeScreenshot(DEFAULT_DISPLAY) on
API 30–33 → repeated software ARGB_8888 samples → luminance signatures/stability policy →
provisional stability + confirmation → latest current-generation stable/launch-timeout frame → aspect-preserving downscale →
bundled ML Kit Latin OCR → line-level VisualGraphBuilder → VisualUiGraph + timings.

The new code lives under `com.echoflow.v2.{model,perception,runtime}`. EchoFlowRuntime
exposes its independent port; service connection/disconnection attaches/detaches it.
V1 coordinators, selectors, compiler, AI provider and SafetyGate behavior are unchanged.
V2 neither requires nor starts AccessibilityObservation.sessions.

**Only screenshot pixels generate visual elements.** The existing canonical snapshot
engine is reused for the V2 CaptureSafetyGate, in a separate
short-lived private observation context that is cleared immediately. No second tree
walker exists; no accessibility labels, paths, IDs or selectors populate OCR elements.
A current target-package application window must be established before capture, before
bitmap conversion and before publication. Window selection reads only root package
and window ID for ownership; each root is released immediately. It prefers active
application windows, then focused windows, then the current top application layer.
Among equally preferred target windows, focus/layer/unique largest area resolves the
choice; unresolved ties fail closed. A foreground or higher-layer unrelated/unknown
application prevents capture. System UI, IME and accessibility overlay windows never
become targets. The explicitly selected package must be an installed launcher app and
cannot be EchoFlow. Target window bounds do not have to fill the display.

The old blanket rejection of any IME/intersecting window and requirement for both
active AND focused are removed. API 34+ captures only the chosen application window,
without applying a display-space mask to its local pixels. Ordinary system/IME/overlay
coexistence does not reject that path. On API 30–33, foreground ownership is established
by the same application-window evidence; display pixels outside that window or covered
by higher/equal-layer foreign windows are masked before OCR. Masks use window metadata,
never an incomplete accessibility root's geometry. Changing the fallback mask scope
invalidates the current generation and resets launch evidence. This protects foreign
content while retaining visible app content.

Credential permission remains a mandatory V2 capture check through the existing canonical
engine using the CHOSEN window root, not rootInActiveWindow. Missing/incomplete credential
inspection metadata or affirmative credential/payment/authentication evidence returns
SAFETY_REJECTED with a specific reason. General potentially private content and unknown
screen semantics alone no longer refuse RAM-only local perception.
V1 behavior is unchanged. Window events trigger metadata re-resolution during launch.
Same-package window/geometry/mask replacement creates a fresh generation; foreign
foreground fails TARGET_FOREGROUND_LOST. Unknown or missing ownership authorizes no
capture and clears obsolete evidence while waiting within the launch bound. EchoFlow's
initial foreground may be observed while the requested launch is pending, but EchoFlow
is never captured; returning to it after target binding is foreground loss. Once OCR
starts, the exact selected permission is locked through final privacy validation.
Further changes then refuse publication rather than running OCR repeatedly.
An invalid/secure window screenshot error never falls back to capturing another app.
Visual boxes and IDs authorize no actions. There is no candidate grounding or gesture
adapter in this milestone; any future action must separately establish current safety.

## Capture safety, outbound privacy and action safety

The former path was ServiceCaptureGate.check → canonical engine capture →
SafetyGate.evaluate → any non-ALLOW verdict mapped to PRIVACY_SENSITIVE. That reused
an action-authorization policy for permission to look locally. V1 SafetyGate hands off
on any visible password/redaction flag or broad label/identifier words including
"pay", "payment", "place order", "login" and "code" in qualified credential phrases;
it also blocks a screen with no visible readable label/resource identifier. Separately,
AndroidSnapshotNode deliberately sets the canonical password/redaction flag for both
actual platform passwords and general Android accessibilityDataSensitive nodes. The
capture path formerly treated that general redaction as an actual credential blocker.
Any of these applicable conditions could produce the reported opaque refusal. The
report does not identify which one was present. V1 SafetyGate, its redaction behavior
and its existing tests are unchanged.

The architecture now separates four responsibilities:

1. **Capture Safety Gate:** permit local RAM-only perception of a confidently owned
   current target, while refusing affirmative credential/payment/authentication
   boundaries and unavailable safety inspection metadata. Implemented in this pass.
2. **Local Visual Perception:** screenshot → stability → bundled on-device OCR →
   VisualUiGraph. Content still comes exclusively from pixels; icons remain future work.
3. **Outbound Privacy Projection:** a future minimized/redacted visual graph before
   any JSON-to-LLM/network transmission. No V2 projection or network path is implemented
   or authorized by local capture permission. V1's existing projection is unchanged.
4. **Action Safety Gate:** independently authorize any future physical action against
   current session/target/safety evidence. Local perception grants no action authority.

CaptureSafetyGate consumes one complete, fresh, session/ownership-matched canonical
snapshot from the existing walker. It does not walk platform nodes again. Ordinary
editable search boxes, multiple generic editors, delivery/location/account/navigation
labels, restaurant/item names, prices and unlabeled unknown app semantics can be
perceived locally. Android's general data-sensitive flag contributes a diagnostic
count and still suppresses accessibility text/description/hint reads; by itself it
does not establish a password. A null root, incomplete structural inspection, empty
snapshot, wrong session, stale snapshot (>1500 ms or future timestamp), or foreign
ownership still fails closed. Unknown semantics and unavailable safety metadata are
different conditions.

Actual platform password flags and all existing password InputType variations remain
hard blockers (PASSWORD_FIELD_PRESENT). The adapter adds transient CredentialEvidence
flags to the canonical descriptor, separately from V1's conservative password/redaction
flag. These flags have no serialization codec and contain no strings/values. For
editors, generic bounded resource metadata and non-sensitive hint metadata identify
explicit OTP/verification-code, password/passcode, UPI PIN/CVV/CVC/card-number fields.
Hints are skipped for password/data-sensitive nodes; their text and description getters
also stay unread. Canonical field text is never used as credential evidence.

Already-sanitized non-editable canonical labels may identify direct "Enter verification
code", "Enter UPI PIN", "Confirm payment" or biometric authentication prompts. A strong
field label may also identify an adjacent editor in the same observed parent (at most
two sibling positions away). An adjacent sign-in title plus an explicit email/phone
identifier field establishes authentication context. Unrelated navigation labels or
words such as account/order/code/login/pay alone do not. OTP/auth/payment evidence
reports OTP_FIELD_PRESENT, AUTHENTICATION_BOUNDARY or PAYMENT_BOUNDARY. These finite,
bounded generic heuristics are not a comprehensive multilingual credential recognizer;
missing app semantics are not invented, and actual platform password/protection evidence
still wins. No package-specific safe list or executable app rule is introduced.

Android secure/protected capture refusal remains SCREENSHOT_SECURE_WINDOW / SECURE_WINDOW
and immediately stops capture without retries or fallback. Public accessibility metadata
does not expose another app's FLAG_SECURE, so secureWindowDetected means an affirmative
platform refusal was observed, not a pre-capture guarantee of an unprotected window.
System credential surfaces cannot become screenshot targets: selection still requires
the exact foreground launcher application; the system window itself is never targeted.

Capture diagnostics now show ALLOW_LOCAL_PERCEPTION/BLOCK/NOT_CHECKED, a specific reason,
inspectedNodeCount, passwordNodeCount, editableNodeCount, focusedEditableCount,
sensitiveNodeCount, dataSensitiveNodeCount, OTP/authentication/payment/secure flags and
metadataComplete. legacyActionDecision shows the unchanged old SafetyGate verdict for
comparison only and never authorizes or vetoes V2 capture. Metadata-only polling preserves
the last actual capture-safety check; every screenshot and publication still requires a
fresh check. Counts/flags/enums only survive the private observation context; no passwords,
OTP values, entered text, labels, resource IDs or full nodes appear in these diagnostics.
Capture failures now say to inspect credential/boundary/metadata diagnostics instead of
declaring all sensitive or unknown screens uncapturable. PRIVACY_SENSITIVE is retained
as a legacy enum value but is no longer emitted by the capture gate.

There are still no screenshot files, PNG/JPEG encoding, cache/temp image writes, database
or SharedPreferences images, MediaStore writes, uploads or V2 networking. Preview and
all image variants remain RAM-only and recycle through the existing lifecycle. Manual
Android screenshots of the V2 diagnostics dialog remain possible; target secure-window
handling is unchanged.

## Resources, threading and bounds

Android 11 / API 30+ is required for screenshots; API 26–29 returns UNSUPPORTED_API.
All known Android screenshot failures have explicit diagnostic categories, including
secure/invalid window and interval-too-short. INVALID_WINDOW has bounded launch recovery
as described below; secure, interval, access and other errors do not trigger retries.

HardwareBuffer is wrapped temporarily, copied to a mutable software ARGB_8888 bitmap,
then closed in a finally block; the hardware wrapper is recycled. Window captures have
no app-window mask. Display fallback hides non-target pixels as described above.
CaptureImageGeometry explicitly classifies the returned image, independently of the
API 34+ window transport. Invalid capture/display/window geometry fails closed first.
An exact width AND height match to the physical display selects DISPLAY_SPACE with
offset (0,0), including when the selected accessibility window has a small inset. If
both fullscreen window and display match, DISPLAY_SPACE wins deterministically.
Otherwise an exact match to the target window selects WINDOW_LOCAL_SPACE with offset
(window.left, window.top), only for the per-window transport. API 30–33 display fallback
still requires an exact display match and retains all existing privacy masks.
Neither-match dimensions produce UNRESOLVED / BITMAP_GEOMETRY_MISMATCH. There is no
pixel tolerance, guessed scale, guessed origin or capture-mode fallback.

OCR processed rectangles first scale back to captured-image pixels using the actual
rounded processed/original width and height ratios: floor left/top, ceil right/bottom,
clamp to the captured extent, then add the classified origin and clamp to the display.
DISPLAY_SPACE captured coordinates already are physical screen coordinates;
WINDOW_LOCAL_SPACE adds the verified window origin. Normalized bounds divide final
physical coordinates by full display width/height, never by local window dimensions.
The existing original-size diagnostic OCR pass retains the same classified origin
with processing scale 1. Graph captureBounds now describes the actual image extent:
the display for DISPLAY_SPACE, the window extent for WINDOW_LOCAL_SPACE, independent
of which screenshot API transported the pixels. Geometry diagnostics expose captured
and display dimensions, all target-window edges/dimensions, coordinateSpace,
coordinateOffsetX/Y and geometryReason (CAPTURE_MATCHES_DISPLAY, CAPTURE_MATCHES_WINDOW
or an unresolved reason). No window IDs enter the graph JSON.
Hardware wrapper recycling and
buffer closure happen only after the software copy finishes; its non-null ARGB_8888
configuration and dimensions are checked against the buffer payload. The supplied
screenshot color space is passed to wrapHardwareBuffer; alpha/premultiplication are
observed, not guessed or modified. This audit identified no concrete conversion/resize
lifecycle defect; the hot-path user observation supports one valid capture but does
not establish general pixel validity or new cold-start behavior.

The preprocessor uses Bitmap.createScaledBitmap with filtering, rounded positive
aspect-preserving dimensions and no upscale. No Canvas operation runs for API 34+
window capture. Only API 30–33 uses white privacy masks, on the original software
bitmap before scaling. The source remains alive through the optional original-size
diagnostic OCR pass; original and any distinct scaled bitmap recycle after the final
Task callback, including failure/cancellation. No full screenshot survives OCR.
No image is written to disk, logged or uploaded.

The service owns one worker and a main-thread transport handler. Conversion, signatures,
OCR invocation and completion processing run off the UI thread. The normal absolute
eight-second deadline FROM ARMING includes target-window waiting, startup sampling
and confirmation. Only a pre-deadline provisional confirmation whose endpoint plus
scheduler allowance crosses this bound can earn the single bounded grace described
below. There is no mandatory eight-second
delay, fixed sleep or extension after rebind. Metadata is checked immediately, every
200 ms and on relevant events.
Privacy failures remain hard refusals. Final OCR (including the existing diagnostic
fallback) retains its separate 15-second deadline. Normal selection is bounded at eight
seconds; earned grace is bounded below 8.95 seconds. The hard watchdog allows the maximum
possible grace plus fifteen seconds to bound pending transport/conversion, while the
launch policy still enforces eight seconds when no grace was earned. Requests are exclusive.
On disconnect, cancellation or timeout, late results cannot replace diagnostics. If
ML Kit is still reading a bitmap, its bitmap/busy slot remain until the real completion
callback; the recognizer and executor close afterward. Android/ML Kit cannot be forcibly
cancelled safely; a hung OCR task requires service reconnection to create a fresh bridge.

## Bounded visual stability

A valid application window can still show a splash/loading/redraw frame. A fixed delay
and one capture did not distinguish that frame from a settled screen. The benchmark
now waits for ownership, samples on screenshot completion/timer callbacks and reacts
to target-window events. It does not relaunch or OCR each sample.

## Launch readiness and generations

Android launch is asynchronous: a startup presentation/application shell can be replaced
while the requested package stays the same. TYPE_APPLICATION does not establish final
UI readiness and the first window ID is not durable package identity. The previous
service pinned its first permission: onWindowChanged and screenshot callbacks rejected
same-package replacement outright. That is a concrete launch race consistent with the
cold report; the precise failing Android event sequence has not been physically
established. Its worker also read op.permission instead of a request-frozen permission;
freezing now protects the new rebinding path, rather than establishing a separate cause
of the earlier physical failure.

The V2-only state sequence is LAUNCH_REQUESTED → WAIT_TARGET_PACKAGE_WINDOW (if absent)
→ STARTUP_SETTLING → WATCHING_STABILITY → PROVISIONAL_STABLE → FINAL_STABLE → FINALIZING
(OCR) → COMPLETED. Failure/cancellation are terminal. No semantic marker, OCR text,
element-count rule or app-specific readiness rule is used.

Every eligible cycle resolves deterministic current windows for the REQUESTED PACKAGE.
Same-package permission replacement increments targetWindowGeneration/rebind count,
records previous/current IDs, clears the candidate, drops the previous signature,
resets stable transitions/confirmation and continues. A disappearance similarly clears
evidence and waits for a new positive binding. Bounds/display-mask changes also reset
the generation. Foreground ownership comes from window/root package metadata, never
event text or source labels. Foreign foreground cannot become a new target, even when
no window of the requested package remains. New TYPE_WINDOWS_CHANGED subscriptions
wake V2 only; these events return before V1 event routing. Polling remains necessary.

Each asynchronous request freezes run token, target-window generation, selected ID,
capture sequence, capture-start time and CapturePermission. Hardware callbacks and
post-conversion callbacks check relevance and re-resolve current metadata. A stale
result closes its HardwareBuffer, wrapper and any software bitmap; it increments
staleCaptureCallbackCount without contributing to stability or aborting an otherwise
live launch. Repeated/out-of-sequence callbacks cannot manufacture transitions. Workers
use frozen geometry/masks, not mutable launch permission. Final OCR also uses the
selected frame's frozen permission and requires its generation to be current.

A CURRENT-generation INVALID_WINDOW error increments invalidWindowRecoveryCount,
clears the obsolete binding and immediately re-resolves the same package. A new
window rebinds; otherwise the 200 ms metadata polling continues to the original bound.
A stale invalid-window callback is discarded, not used to invalidate the new binding.
A relevant SECURE_WINDOW error remains fatal, including a pending current-generation
capture reporting secure refusal while timeout-frame OCR is already active.

Two stable transitions now establish provisional stability. Continue sampling for
STABLE_CONFIRMATION_MS=750; final stability requires another sufficiently similar
sample at or beyond that elapsed interval. Meaningful change resets to watching;
window replacement resets the entire generation. No initial visual change is required
and no additional arbitrary dwell/sleep is added. Hot paths can complete immediately
after confirmation rather than waiting for the maximum deadline. This adds at least
750 ms after provisional stability. Confirmation samples align to the completion
time when it lies between one and two 350 ms intervals away; the minimum screenshot
request spacing stays 350 ms. Metadata/event wakes cannot preempt this planned sample.
Physical hot-path latency must be remeasured.
A stationary splash lasting through confirmation can still qualify: this remains
generic visual readiness, not proof that asynchronous app content has finished loading.

FrameSignature directly reads deterministic center pixels into an ephemeral luminance
byte grid. STABILITY_SAMPLE_WIDTH=64, with no upscale and a 256-pixel height cap for
unusually narrow/tall windows. A 1272×2800 frame produces 64×141 luminance values.
Luminance is rounded .2126R + .7152G + .0722B. No additional full-size pixel array,
sample bitmap, file, OCR or neural dependency is used. Two same-size signatures compare
by mean absolute unsigned luminance difference divided by 255, in 0..1. Geometry
mismatch resets the comparison; changed window geometry resets the launch generation.

The benchmark uses SAMPLE_INTERVAL_MS=350, MAX_LAUNCH_READY_MS=8000,
WINDOW_POLL_INTERVAL_MS=200, STABLE_CONFIRMATION_MS=750, REQUIRED_STABLE_TRANSITIONS=2 and
STABLE_DIFF_THRESHOLD=0.03 (strictly below, equality is changing). The first frame is
only a baseline. Each small difference increments the consecutive count; a large or
incomparable difference resets it. Two transitions enter provisional confirmation. Small
localized animation can contribute below the threshold; there is no semantic masking.
No large initial change is required. A stationary loading screen can still qualify:
visual similarity is not proof of semantic readiness. Thresholds need physical testing.

The 350 ms interval deliberately exceeds the Android platform's 333 ms screenshot
request restriction, which applies to both display and per-window capture. See
[platform rate checks](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/services/accessibility/java/com/android/server/accessibility/AbstractAccessibilityServiceConnection.java)
and the [interval constant](https://android.googlesource.com/platform/frameworks/base/+/master/core/java/android/accessibilityservice/AccessibilityService.java).
Sample callbacks schedule another sample; metadata/events may wake evaluation sooner.
A service-level guard always preserves at least 350 ms request spacing, including manual
reentry without retrying failed calls. OEM rate-limit failures remain explicit.

Normal launch cutoff remains 8000 ms. Grace is earned only when a current-generation
PROVISIONAL_STABLE state is observed before 8000 ms AND its start plus 750 ms plus
the 200 ms scheduler allowance exceeds 8000 ms. Its effective deadline is exactly
provisionalStableAtMs + 750 + 200 ms.
The extra 200 ms is solely scheduler/capture completion tolerance; it does not shorten
the required 750 ms confirmation. For the reported 7338 ms start, confirmation is due
at 8088 ms and the final grace cutoff is 8288 ms. At the normal eight-second timer,
an active earned grace reschedules only to that fixed cutoff. Successful confirmation
before that cutoff selects STABLE, launchTimeout=false and
confirmationCompletedDuringGrace=true if completion was at/after 8000 ms.

Grace is one-shot for the entire run. Meaningful change revokes it immediately; a new
provisional state cannot earn another extension, even before 8000 ms. Rebind or missing
target resets generation/stability and revokes grace; old frames/callbacks cannot
authorize final OCR. Historical confirmationGraceApplied/deadline diagnostics remain
visible after revocation, but the effective cutoff reverts to the original 8000 ms.
No provisional state, or one first observed at/after 8000 ms, earns no grace. Early
confirmation completes normally without a mandatory wait or a grace allocation.
Cancellation still rejects callbacks and OCR authorization.

At the effective cutoff (8000 ms without active grace), launchTimeout=true, stabilityTimeout=true,
stabilityReached=false and finalFrameReason=LATEST_ON_LAUNCH_TIMEOUT select the latest
safe CURRENT-GENERATION candidate. Fresh ownership/privacy checks still precede OCR.
If no authorized current-generation candidate exists (including when only an in-flight
conversion exists at the cutoff), TARGET_WINDOW_TIMEOUT fails; old-generation frames
are never reused. If a screenshot is pending while an idle candidate exists, OCR uses
that candidate and a late payload is closed without feeding stability. This successful
launch-timeout policy is distinct from final OCR operation TIMEOUT. Secure/foreign
failures are explicit and no alternate package or capture mode is substituted.

One previous signature survives between samples; only previous and new signatures
coexist during comparison. One full SOFTWARE candidate/local conversion bitmap exists
during watching. The old idle candidate recycles before a new payload is copied.
Conversion temporarily also has a hardware Bitmap wrapper and HardwareBuffer, closed
after copying. Final OCR can own the original plus a distinct <=1800-edge processed
bitmap, as before, and the independent <=600-edge preview. No sampled history is retained.
Cancellation/failure/disconnect closes the candidate slot and clears signatures/timers.
A racing worker's late candidate recycles immediately; an input actively read by ML Kit
recycles only on its real callback. Process destruction releases all remaining RAM.

The preview always derives from the SAME chosen software frame used for OCR, including
LATEST_ON_LAUNCH_TIMEOUT. On API 30–33, the existing display masks apply before signatures,
OCR and preview; API 34+ window pixels are not masked. All samples, signatures and
previews remain RAM-only, with no disk/database/preferences/network codec or logging.

Diagnostics add stabilitySampleCount, stabilityWaitMs, stabilityReached, stabilityTimeout,
stableTransitionCount, requiredStableTransitions, stableDiffThreshold, lastFrameDiff,
minFrameDiff, maxFrameDiff, sampleIntervalMs, finalFrameReason, sampleCaptureTotalMs
and signatureTotalMs. A sample means a successfully converted/compared signature;
diff extrema omit the baseline. Only scalar aggregates survive final selection.
Stability sample/diff/transition metrics reset on rebind; capture/signature totals and
launch counters span the run. Startup diagnostics add launchMode/launchWaitMs,
firstTargetWindowAtMs, targetWindowGeneration/rebind count, previous/current IDs,
binding reason, stale callback/invalid-window recovery counts, startupState,
provisional count/time, confirmation interval, normalLaunchDeadlineMs,
confirmationGraceApplied, confirmationGraceDeadlineMs, confirmationCompletedDuringGrace,
launchTimeout and final-frame generation/ID.
Times are monotonic offsets from arming; final stability wait is relative to the current
binding. Startup/generation IDs are excluded from compact graph JSON and have no codec.
The independent policy may later support action → change/stability → perception after
click/scroll/type. This task adds no such action integration.

## EMPTY_RESULT instrumentation

The explicit benchmark retains an independent preview with longest edge at most 600 px,
without upscaling or aliasing an OCR bitmap. The original window image supplies the
preview; display fallback supplies its privacy-masked original. A final ownership and
credential check approves publication even for EMPTY_RESULT/OCR_FAILED/PREPROCESS_FAILED.
No preview is published on safety refusal, cancellation, operation timeout, changed target or
transport/geometry failure. Late arrivals enter a terminal ownership slot and recycle.
New benchmarks replace/recycle the previous preview. Runtime close and service teardown
clear it. **V2 — Show last graph** displays an unannotated preview above diagnostics.
The dialog uses a separate small copy, recycled on dismissal/activity destruction or
preview invalidation. Saved view state is disabled. The benchmark dialog permits a
user-initiated Android system screenshot for debugging. EchoFlow itself still never
writes, caches, persists or uploads captured images. Target applications' secure-window
refusals remain enforced independently of the benchmark dialog.

Both software capture and processed bitmap receive a bounded, evenly spaced grid
sample (up to 32×32 = 1,024 pixels). Diagnostics show dimensions/config/alpha, color
space/premultiplication, transparent/opaque fractions, mean RGB/luminance, luminance
min/max/population variance and up to 512 coarse RGB buckets. Labels are
ALL_TRANSPARENT, NEAR_BLACK, NEAR_WHITE, LOW_VARIANCE or NORMAL_VARIANCE. These are
diagnostic observations only and do not approve or refuse an image. Sampling retains
no pixel arrays; only numeric aggregates survive. Failures to sample are explicit.

Processed dimensions, actual scaleX/scaleY and rotationDegrees=0 are shown. Screenshots
already use the current display orientation; no camera rotation is applied. Primary
raw counts include text character length, blocks, lines and word elements before any
graph filtering. Separate graph counters report accepted, blank, missing bounds,
invalid bounds and other rejected lines. Other includes off-screen/clamped-empty boxes
and the 200-element limit; all counters sum to the input line count. Raw OCR text is
never logged. The existing dialog still displays accepted text elements.

Only a successful primary Task returning rawLineCount=0 triggers one serial OCR Task
on the original software bitmap (privacy-masked on display fallback). Non-empty primary
output, primary failure, cancellation or a previously attempted fallback never retries.
Primary OCR timing stays in ocrMs; originalFallbackOcrMs is separate. Both passes share
the original 15-second deadline. If original OCR finds lines, originalComparison reports
PREPROCESSING_LOST_TEXT and the benchmark graph uses original-size coordinates with
the same verified window origin. That label records the observed comparison, not proof
of a resize lifecycle bug. If both return zero, OCR_ZERO_ON_PROCESSED_AND_ORIGINAL
is explicit. Raw lines with zero accepted elements report
GRAPH_FILTERING_DISCARDED_ALL_LINES; originalComparison stays available separately.

`MAX_OCR_LONG_EDGE = 1800` is tunable. Smaller images are never upscaled. Actual rounded
dimensions define scaleX/scaleY (processed/original), recorded in the graph. Original
bounds use floor for left/top, ceil for right/bottom, then clamp; normalized bounds
are within 0..1. Elements contain trimmed nonblank lines with valid boxes, at most
160 Unicode code points each. Top/left reading order has deterministic bounds/text
tie breakers. The graph retains at most 200 elements and counts dropped useful lines;
the dialog displays the first 40. IDs are sequential and valid only for that graph.

Graphs and results are synchronized process-memory state, replaced on a new request
and lost on process exit. `VisualUiGraph.compactJson()` provides the separate V2 JSON
schema; no network or storage consumer is implemented. Do not add graphs to reports,
logs or saved instance state. V2 calls no Firebase/Gemini APIs, HTTP or cloud OCR.
The app still contains V1's existing Firebase initialization and network permission.
Bundled Latin recognition uses `com.google.mlkit:text-recognition:16.0.1` and
`TextRecognizerOptions.DEFAULT_OPTIONS`; there is no first-run model download.

## Physical benchmark

1. Build/install the debug APK without clearing data. Stop V1 runs/teaching.
2. If screenshot capability was newly added, disable/re-enable EchoFlow accessibility
   once in Android settings so the service reloads its capabilities.
3. Open EchoFlow, tap **V2 — Capture app screen**, and pick an installed launcher app.
   This explicitly requests one bounded benchmark and launches that exact app. No AI is invoked.
4. Leave the ordinary, non-credential target screen visible while capture/OCR finishes
   (allow 25 seconds for a first run to cover launch plus bounded grace and fifteen-second
   processing bounds). Do not type, open notifications or switch
   windows during processing. Returning too early invalidates the operation.
5. Return to EchoFlow and tap **V2 — Show last graph**. First inspect the preview:
   does it contain the ordinary target screen? Then inspect both pixel-health sections,
   startup generation/rebind/stale/recovery/confirmation/final-generation diagnostics,
   stability count/wait/reached/timeout, transitions, diff extrema, final-frame reason,
   sample capture/signature totals, processed dimensions/scales/rotation, primary raw counts, fallback attempted/counts/
   duration, graph rejection counts, diagnosticReason, originalComparison, accepted
   text/boxes, timings and window diagnostics.
   On Android 16 expect **Capture mode: WINDOW_API_34_PLUS**. Retry manually for
   another sample. No tap, scrolling, typing or V1 teaching is performed by V2.
6. Repeat with the target initially closed and initially open; inspect whether the
   preview still contains a loading frame. Also try an ordinary animated screen and
   check STABLE versus LATEST_ON_LAUNCH_TIMEOUT. During a separate run, switch to a different
   foreground app and confirm explicit failure without a preview. Disable accessibility
   during another watch and confirm service-disconnection cleanup. Do not clear app data.

For a true cold YouTube attempt, run `adb shell am force-stop com.google.android.youtube`,
then use EchoFlow's **V2 — Capture app screen** picker to launch YouTube. Keep its ordinary
non-sensitive screen visible for up to 25 seconds, return to EchoFlow, and open
**V2 — Show last graph**. Cold success criteria: SUCCESS, launchTimeout=false,
finalFrameReason=STABLE, rawLineCount>0 and acceptedLineCount>0. If grace was earned,
check its fixed deadline and confirmationCompletedDuringGrace; an early confirmation
legitimately has confirmationGraceApplied=false.

For hot testing, open YouTube manually, let its UI settle, return to EchoFlow and select
it through the same V2 picker without force-stopping. Leave it visible, then inspect
the same diagnostics dialog. For the reported 1272×2800 payload/display expect SUCCESS,
coordinateSpace=DISPLAY_SPACE, offset=(0,0), geometryReason=CAPTURE_MATCHES_DISPLAY,
rawLineCount>0 and acceptedLineCount>0, even with the small window inset. Hot completion
should follow confirmation promptly, with no mandatory eight-second wait. Repeat both
cases and record device/OS, app/version, date, repetitions and exact worktree identity.
The user may manually take an Android system screenshot of the V2 dialog; redact
accepted text before sharing. EchoFlow still never saves target images. Only after both
physical cases pass should further YouTube changes stop and Zomato perception be tested.
For Zomato, first discover the installed package with
`adb shell pm list packages | Select-String -Pattern 'zomato'` in PowerShell. If that yields
no match, inspect `adb shell pm list packages -3` and verify the installed app identity;
do not guess a package. Run `adb shell am force-stop <verified-package>` and launch that
app through EchoFlow. These are manual physical test commands, not executable app policy.
Do not use pm clear, uninstall, data reset or logout. Cold success remains unverified.

For this capture-policy retest, first reproduce the SAME ordinary Zomato screen that
was refused. Install the updated debug APK with `adb install -r` without clearing data;
stop V1 runs/teaching and keep EchoFlow accessibility enabled. Open that ordinary app
screen, return to EchoFlow, choose **V2 — Capture app screen** → Zomato, and leave it
visible for up to 25 seconds without opening login/payment flows or switching apps.
Return to EchoFlow and open **V2 — Show last graph**. Expected first change:
captureSafetyDecision=ALLOW_LOCAL_PERCEPTION and no PRIVACY_SENSITIVE refusal, with
hardware dimensions and positive stability samples, followed by OCR and graph stages.
If the screen has readable text, check rawLineCount/acceptedLineCount and SUCCESS;
another explicit capture/OCR failure must be diagnosed independently. Inspect both
the new capture-safety reason/counts and legacyActionDecision. If the same screen is
still refused, report only the safe counts/flags/reason; no private field values are
needed. A genuine credential/payment/auth screen must still return a specific blocker
with no preview. Do not enter real credentials/payments just to test a boundary. Repeat
ordinary hot/cold attempts separately, recording device/OS, app/version, date, repetitions,
base commit e945734 plus worktree diff identity and manually redacted evidence.

Diagnostics include requested package/SDK, window/application/target counts, chosen
window ID/type/active/focused/bounds, display bounds, selection/rejection reason, readiness
checks/wait and returned image size. These are memory-only safe metadata, with no node
text or window titles. Window IDs stay outside the compact graph JSON and are never
durable identities. Reasons distinguish no windows, no target package, ambiguous targets,
unrelated foreground, target disappearance/change and separate privacy refusal.

captureMs measures only the chosen final frame's screenshot callback interval;
sampleCaptureTotalMs sums accepted transport callbacks (including an observed failure).
signatureTotalMs sums accepted display redaction/grid construction; per-frame health
sampling and software conversion additionally contribute to total. stabilityWaitMs runs
from the CURRENT generation's binding until final selection; launchWaitMs covers
arming through final authorization. Preprocess covers final-frame scaling
and fallback masking; OCR covers recognizer initialization/input processing through completion;
graph covers filtering, coordinate mapping and ordering. totalMs now covers the whole
user-visible operation FROM ARMING, including readiness polling, stability wait, privacy checks, software
conversion, both grid samples, preview allocation, optional original-size OCR and scheduling overhead,
so it need not equal the stage sum. Durations use elapsedRealtimeNanos; the separate
epoch timestamp is for human diagnostics. Failure timings contain only observed stages;
zero indicates an uncompleted stage. There are no fabricated benchmark values.

Record device/OS, target app/version, local date, repetitions, base commit plus worktree
diff identity, and manually redacted evidence. Do not commit personal OCR text/images.
JVM tests verify target selection/readiness bounds/window offsets plus the existing
geometry/filtering/serialization/failure mapping/runtime state, not
Android capture, actual OCR accuracy, resource behavior on a device or runtime speed.
New pure tests cover pixel labels/alpha/bounded grids, the one-fallback decision,
filter accounting/caps, aggregate formatting and ownership replacement/transfer/late
arrival/close. They do not simulate ScreenshotResult or actual ML Kit recognition.
Stability tests cover deterministic dimensions/luminance/difference, consecutive
transitions and resets, boundary/animation/timeout policies, diagnostics and cancellation.
They are not physical stability or screenshot API evidence.
Launch race tests cover first/replacement/missing bindings, baseline reset, provisional
confirmation/change, token/sequence/generation staleness, secure/invalid error policy,
foreground loss, current-generation timeout, cancellation and hot-path completion.
They do not validate Android startup events, screenshot cleanup on a device or cold success.
Additional pure tests cover pre-deadline grace, successful confirmation, normal/late
provisional cutoff, change/rebind revocation, one-shot limits, cancellation, stale
callbacks, scheduling alignment and expiry. Geometry tests cover exact display/window
classification, display priority, neither-match rejection, outward scaling/offset,
clamping, physical normalization, invalid dimensions, API 30–33 constraints and diagnostics.
None establish physical success for these two fixes.
Capture-safety unit tests additionally verify ordinary/no/multiple editors, unknown
semantics, redaction-vs-password separation, password input types, strong OTP/auth/payment
evidence, unrelated navigation, session/ownership/freshness/incomplete metadata, platform
secure refusal, no private diagnostic values, transient flags and unchanged V1 handoff
outcomes. Existing V1 safety tests remain unchanged. These are policy tests, not evidence
that the reported Zomato screen now captures or that all credential UIs are recognized.

Spatial grouping is implemented as the bounded geometric enrichment described in
[V2_SPATIAL_UI_GRAPH.md](V2_SPATIAL_UI_GRAPH.md), with physical validation pending.
Planned later milestones: icon recognition, minimized JSON → local
laptop LLM, element-ID action planning, visual teaching and visual verification. None
are implemented here; no icon/VLM model, server, network client or autonomous loop exists.

## Metadata retry and diagnostic run lifecycle (physical retest pending)

`PRIVACY_STATE_UNAVAILABLE` currently means the canonical snapshot is absent, empty,
or structurally incomplete. It is not proof that a credential field was found. A final
publication safety check can fail after stable-frame OCR has already produced lines;
the reported combination can therefore come from one run. The supplied evidence does
not identify whether Android returned no root or which traversal limit/failure occurred.
New scalar diagnostics expose `metadataCaptureStatus` and enum-only
`metadataIncompleteReasons` to distinguish these cases without field values.

V2 retries only this unavailable/incomplete condition at 125 ms intervals, with a
maximum **1,000 ms cumulative metadata wait per run**. Recovery pauses wait accounting;
later unavailable episodes consume the remaining budget. New generations and stages
never replenish it. In an uninterrupted episode the deadline is absolute, not a sliding
timeout. A complete check at the deadline may recover; a late check cannot. Existing
launch, confirmation, sampling and OCR deadlines/constants remain unchanged and can
terminate earlier. Timeout fails closed. The six `safetyMetadata*` retry scalars report
actual retry count, cumulative wait, constants, recovery and final completeness.
Wait reports elapsed time including scheduler lateness; the budget cannot guarantee
Android callback punctuality, and a late complete callback cannot authorize publication.

Retries re-resolve ownership and synchronously recapture metadata through the existing
canonical walker; they take no screenshots and run no OCR. A screenshot returned while
metadata is unavailable is closed before retrying; only after recovery may normal
sampling obtain a replacement. A held software candidate cannot enter OCR until a
fresh safety check succeeds. During launch, existing same-package rebind rules clear
old-generation frame/stage evidence; during OCR/publication the binding remains exact.
Foreign/unknown ownership, stale/session mismatch, password, OTP, authentication,
payment and secure-window rejection retain fail-closed behavior. Affirmative evidence
in a partial snapshot blocks immediately rather than being hidden by incompleteness.
Final publication retries retain only current-run RAM state and never repeat OCR or
spatial construction. Cancellation, service disconnect and existing deadlines remove
the pending metadata continuation and release owned resources.

Every accepted explicit capture request receives a process-wide monotonic in-memory
`perceptionRunId`; a disconnected request also has an ID. A request refused while another
capture is active does not start a new run. The service's screenshot token is that ID.
Selection, startup, stability, safety, OCR, both graphs and timing payloads belong to
the terminal result's `PerceptionRunDiagnostics` parent; the preview also carries its
own ID. The formatter prints matching `*RunId` fields for every stage. At request start,
the synchronized runtime replaces the result, clears/recycles preview and all old
stage/timing data, and displays CURRENT RUN IN PROGRESS with the new ID.

Screenshot conversion checks generation/token. OCR callbacks check invalidation;
spatial construction is synchronous on that same worker. Their final main-thread
publication checks exact operation identity and a fresh locked safety capture. The
runtime additionally checks its cancellation ticket, processing state and callback run
ID, rejects duplicate/stale completions, and closes any mismatched preview. Stage data
from run N cannot overwrite run N+1. The legacy port adapter assigns the request parent
to untagged legacy results only; the production service sends explicitly tagged results.

The benchmark always shows screenshot/OCR/flat/spatial SUCCESS, FAILED or NOT_RUN,
with reasons, run IDs and flat/spatial counts. Early safety rejection has current-run
OCR/spatial NOT_RUN / SAFETY_REJECTED. A flat construction failure has a distinct
FLAT_GRAPH_FAILED outcome; empty OCR output has NO_VISUAL_ELEMENTS. Spatial enrichment
failure preserves flat perception SUCCESS and reports spatial FAILED separately.
If final privacy validation refuses publication after construction, current-run stage
counts honestly show performed work but no graph or preview is published. No stale
groups are shown. No screenshot persistence, image codec, file/cache write or upload
was added; target screenshots and benchmark preview remain RAM-only. V1 is unchanged.

Pure regression tests cover retry recovery/timeout/hard blockers/cumulative budget,
generation invalidation, incomplete password/OTP precedence, process IDs, per-run
clearing, stale OCR/spatial/duplicate/closed completions, preview ID acceptance,
explicit statuses/degradation and bounded safe formatting. These do not establish
physical recovery, Android timing, callback cleanup or accuracy on the reported menu.
