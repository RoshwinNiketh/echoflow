# Project status

Bootstrap date: 2026-09-26. Samsung PRISM Theme 3: teachable voice automation for Android.

Implemented: single app module, session controls and metrics UI, canonical bounded
accessibility snapshot engine with service integration, domain contracts, strict AI
JSON parsing, AiProvider interface, non-networking Gemini stub, memory-only teaching
recorder with safe developer summaries, memory-only diagnostics and correlation, and JVM tests.

Not implemented: persistence, synthesis, intent matching,
replay, safety enforcement, speech, real AI calls, local model, cross-app automation.
The project owner has supplied real-device snapshot feasibility samples (below).
Recorder fidelity is not yet device-tested. T1–T14 remain NOT TESTED.

Build validation (2026-09-26): `gradlew.bat :app:assembleDebug :app:lintDebug --offline`
completed successfully using JDK 21, Gradle 8.11.1, SDK 35 and Build Tools 35.0.0.
Android lint: no issues found. APK: `app/build/outputs/apk/debug/app-debug.apk`.
That bootstrap run was compile/static-analysis evidence only; it ran no unit,
instrumentation, or physical-device tests. T1–T14 remain NOT TESTED.

Local setup note: Java's Gradle distribution download failed with a connection error.
The official ZIP was downloaded separately, verified against its official SHA-256,
and placed in the ignored wrapper cache. The generated wrapper then built successfully.
SDK/tools and dependency caches are local and ignored, as is local.properties.

## Contract refinement

Contract refinement (2026-09-27): official Samsung T1–T14 and bonuses now map to the
supplied rubric; internal feasibility uses F IDs. Added Flow/RunLog v2 contracts for
slot synthesis, scoped/anchored/ordinal selectors, independent binding, compact flow
summaries, partial clarification, continuation and boundary reporting. Added node
metadata and gesture capability declaration. No runtime feature implementation.
Validation on 2026-09-27: `gradlew.bat :app:assembleDebug :app:testDebugUnitTest
:app:lintDebug` passed with JDK 21 and the pinned toolchain. JUnit: 16 tests,
0 failures, 0 errors, 0 skipped. Lint: no issues found. F9 is PASSED for JVM contracts
only. T1–T14, B1–B3 and F1–F8 remain NOT TESTED. No physical/runtime evidence added.

Changed files: AGENTS.md, app/build.gradle.kts, UiModels.kt, AiProvider.kt,
FlowModels.kt, IntentDecision.kt, RunModels.kt, accessibility_service_config.xml,
ARCHITECTURE.md, FLOW_SCHEMA.md, TEST_MATRIX.md, PROJECT_STATUS.md, DECISIONS.md,
KNOWN_LIMITATIONS.md and README.md. Added FlowSummary.kt and ContractSerializationTest.kt.
Flow/RunLog v2 requires explicit migration/review or rejection of v1 imports; no
persistence or migration implementation exists. See FLOW_SCHEMA.md for details.

## Snapshot feasibility follow-up

Initial app samples are now available, but repeated selector/signature stability still
needs physical evidence. Explicit start/stop, exact package scoping, bounded traversal and
password-classified redaction are now implemented, without persistence/network transfer.
Observe resource IDs, labels, descriptions, classes, bounds, action capabilities,
hierarchy paths, null roots, and dynamic content. Repeat the same navigation at least
five times and across app relaunches. Record observed stability, ambiguity, and gaps.
Advance only after evidence shows whether reliable selectors are feasible; a negative
finding is valid and must be recorded rather than hidden by building more machinery.

## Snapshot implementation — 2026-09-27

One engine now emits normalized immutable local snapshots with parent/sibling context,
deterministic IDs/pruning, candidate signatures, explicit outcomes and metrics. Service
alone owns the Android connection; capture-scoped handles never enter repository state.
Session invalidation rejects late results; Stop and service interruption clear data.
Diagnostics show safe metrics and a candidate fingerprint, not captured labels.
AiProvider and Flow/Slot/Selector/RunLog/IntentDecision contracts are unchanged.

Validation: `gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug --offline`
passed using JDK 21 and the pinned toolchain. After production-correctness corrections,
68 JVM tests pass: 43 snapshot tests, 9 coalescer tests and all 16 unchanged contract
tests; 0 failures/errors/skips. Lint: no issues found. The required non-offline command
`gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug` also passed.
Evidence: app/build/test-results/testDebugUnitTest/TEST-*.xml and
app/build/reports/lint-results-debug.txt. APK: app/build/outputs/apk/debug/app-debug.apk.
No instrumentation, emulator or physical-device testing was run by the agent during
that implementation. The project owner subsequently supplied the snapshot samples
below. They do not validate recording, selectors or credential safety. Time-budget
and privacy limits are in KNOWN_LIMITATIONS.md.

Added: accessibility/AccessibilitySessionController.kt, AccessibilitySnapshotEngine.kt,
AndroidSnapshotNode.kt, SnapshotModels.kt, SnapshotPolicies.kt, plus
app/src/test/java/com/echoflow/accessibility/SnapshotEngineTest.kt.
Modified: MainActivity.kt, EchoFlowAccessibilityService.kt, strings.xml, AGENTS.md,
README.md and documentation (ARCHITECTURE, PROJECT_STATUS, DECISIONS,
KNOWN_LIMITATIONS, METRICS, TARGET_APP_EVALUATION, TEST_MATRIX, DEMO_SCRIPT and
the stale observation-implementation note in FLOW_SCHEMA).

## Production-correctness corrections

Defaults now allow 2,000 nodes and 4,000 child requests, retaining depth 24 and a
provisional 500 ms deadline. All remain configurable. A synthetic 1,200-node fixture
is complete under count limits and prunes to 61 nodes; its frozen clock provides no
physical timing evidence. Protective limits are not a substitute for post-walk pruning.

Foreign-package events publish sanitized PACKAGE_MISMATCH safety metadata, never node
contents. currentSnapshot becomes null; the last complete snapshot is historical and
the UI labels it not-current. Context revisions reject concurrent stale publication.
Returning target events can capture fresh snapshots. This is distinct from null root.

CaptureCoalescer holds one metadata request/timer: prompt first capture, one trailing
capture after a content burst, immediate window-state preemption. Stop/restart and
foreign events cancel pending work; session/revision/ticket guards reject stale callbacks.
Added CaptureCoalescer.kt and CaptureCoalescerTest.kt. No replay, actions, credential
detection, Gemini, recording or persistence was added in that correction milestone.

## Physical snapshot evidence supplied for the teaching milestone

Source: project owner's task brief; the agent did not run these measurements. Device,
Android/app versions, screen names, measurement dates and repetition counts were not
provided. No broader pass claim is inferred from these samples.

| App | Reported nodes (visited / normalized / pruned where supplied) | Capture duration | Incomplete reasons | IDs / visible text / descriptions / actionable | Max depth |
| --- | --- | --- | --- | --- | --- |
| YouTube | 31–45 nodes (other counts unspecified) | 47–51 ms | NONE | Not supplied | Not supplied |
| Chrome | 13 nodes (other counts unspecified) | 160 ms | NONE | Not supplied | Not supplied |
| Zomato | 162 / 162 / 118 | 277 ms | NONE | 6 / 37 / 3 / 25 | 14 |
| Amazon | 36 / 36 / 33 | 18 ms | NONE | 21 / 8 / 11 / 12 | 6 |

These support initial snapshot feasibility on actual target apps. F3 selector stability,
F6 recorder event fidelity and F8 credential detection remain NOT TESTED. Samsung
T1–T14 and B1–B3 remain NOT TESTED. No snapshot-engine redesign was necessary.

## Teaching recorder

Implemented: explicit in-memory teaching states bound to the observation session,
structural source resolution, CLICK/SET_TEXT/SCROLL_UNKNOWN evidence, bounded burst
coalescing, strict current before/after evidence, immutable trace views, 200-action
limit, and safe state/action summaries. The unchanged snapshot coalescer still owns
capture scheduling; source nodes are copied/released synchronously by the service.
Observation stop/restart completes and stops the bound trace; new teaching resets it.

RecordedTrace v2 deliberately records unknown scroll direction. Existing action fields
are unchanged; text/description/sibling content and signature labels are omitted from
emitted traces. SET_TEXT retains only [REDACTED]. No AI, replay, storage, voice or
network feature was added. T1's command/confirmation/save experience is still absent.

Prior teaching validation: `gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug`
passed. All 113 JVM tests pass: 43 teaching, 18 contract, 43 snapshot and 9 capture-
coalescer tests, with 0 failures/errors/skips. Android lint reports no issues found.
Results: app/build/test-results/testDebugUnitTest/TEST-*.xml and
app/build/reports/lint-results-debug.txt. No recorder instrumentation/device tests were
run by the agent. F6 remains NOT TESTED; use the developer protocol in README.md.

## Prior teaching event diagnostics milestone (2026-09-27)

The following describes the diagnostics-only baseline; the correlation milestone below supersedes its event/context policy.

The project owner reports physical teaching trials on `com.application.zomato` and
`com.android.chrome`: scrolling produced SCROLL_UNKNOWN, while obvious taps and
ordinary text entry were absent from the trace. Whether those notifications were
not delivered or rejected by recorder gates remains unresolved. No device/app
versions, repetitions or diagnostic counter readings were provided. F6 is not
passed; its prescribed validation remains outstanding. T1–T14 remain NOT TESTED.

Added fixed, saturating Long counters for received click/text/scroll/focus/selection/
window-state/window-content events. Each action type has an independent pipeline:
target/foreign, source presence/package match/skipped inspection/read failure,
current-before availability, resolution, accepted, duplicate/coalesced and omitted,
with first-rejecting-gate counters. Unreached gates remain zero. Source-missing means
an inspected null source, not a privacy skip or a failed getter. ACCEPTED counts new
actions; duplicate/coalesced events form a separate outcome, not another omission.
Context counts distinguish target, own and other/unknown packages. CONTEXT_LOSSES
counts episodes of published unavailable/incomplete/mismatched canonical evidence;
repeated failures count once until a complete target snapshot rearms the counter.

The service now subscribes to VIEW_FOCUSED and VIEW_SELECTED for diagnostics only;
they create no actions and do not schedule target snapshots. Foreign events still
invalidate package context without reading foreign source contents or trees.
The existing resolver, recording gates, SCROLL_UNKNOWN and snapshot schedule for
previously supported event types are unchanged. The developer summary exposes only
fixed labels and counts for these diagnostics, never event/source text or package
names. No event history is kept. New teaching Start resets counters, Stop preserves
a frozen inspectable view, and process death loses all diagnostics.

Validation: `gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug`
passed. All **134 JVM tests** passed (64 teaching including 21 new diagnostics tests,
18 contract, 43 snapshot, 9 coalescer); zero failures/errors/skips. Debug APK assembled;
Android lint reports no issues found. No new device testing was performed by the
agent. Next: repeat target-app tap/text/scroll trials and compare raw delivery with
per-type omission gates before considering any policy or fallback changes.


## Teaching event correlation (2026-09-27)

New owner-reported Chrome evidence (not measurements run by the agent): target
VIEW_CLICKED events arrived with SOURCE_PRESENT=0, SOURCE_MISSING>0, before sometimes
available, RESOLVED=0 and ACCEPTED=0. In the reported omnibox typing/navigation trial,
VIEW_TEXT_CHANGED=0, VIEW_FOCUSED=7, VIEW_SELECTED=5, WINDOW_CONTENT_CHANGED=138,
VIEW_CLICKED=3 and VIEW_SCROLLED=28. Context counts were target=108, own=37, foreign=47,
context-loss episodes=8. Scroll pipeline: target=17, source present=17, before available=4,
before unavailable=13, resolved=4, accepted=4. This establishes missing click sources and
no usable text-change stream for that trial, not for all Chrome interactions. Device,
OS/app versions and repeatability remain unspecified. Earlier Zomato/Chrome trials
recorded SCROLL_UNKNOWN but omitted obvious taps/text. F6 is unresolved, not passed.

Implemented a pure bounded TeachingInteractionCorrelator: one pending null-source
click, two nearby structural focus/selection candidates, one editable fingerprint
episode, no raw event history. Click correlation uses a configurable 400 ms event-time
window and fails closed on competition or context/session loss. Text fallback requires
unique editable focus plus changed content state across complete target snapshots.
Fingerprints use a fresh per-teaching-session HMAC-SHA-256 key and never leave internal
memory. Both paths share direct recorder bounds/coalescing and output only structural
CLICK or redacted SET_TEXT evidence. SCROLL_UNKNOWN semantics remain unchanged.

The service now structurally inspects target-only focus/selection sources and requests
coalesced target snapshots for them. They remain non-actions. Safe window metadata
classifies foreign notifications before teaching evidence is considered. Unique target
application context survives benign noise; confirmed app departure publishes sanitized
PACKAGE_MISMATCH; uncertainty publishes WINDOW_UNAVAILABLE. The service can recover
one focused target application root behind IME/accessibility overlays. Foreign roots
are package/ID-probed only, never traversed/read for UI contents; all handles remain
synchronous/capture-scoped. No app-package whitelist, replay or dispatch was added.

Final validation: `gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug`
passed with **206 JVM tests**, zero failures/errors/skips. All original 134 tests pass
unchanged. Added TeachingCorrelationTest (55) and TargetWindowPolicyTest (17): 72 new
tests covering direct paths, timing/competition, session/context invalidation, redacted
text evidence and overlap, password guards, bounded coalescing, privacy, source gates,
window selection and an action-limit regression. assembleDebug succeeded; lint reports
no issues found. Searches of app/src/main for performAction( and dispatchGesture(
found no matches. No commit or push was performed. No new physical-device validation
was performed. Next: repeat the Chrome and Zomato scenarios, recording safe
new source/correlation/fingerprint-change/context counters plus device/OS/app versions.
Do not mark F6 or any Samsung test passed from JVM/build evidence.


## First correlation trial: targeted runtime corrections

Owner-reported Chrome trial: start observation/teaching, switch to Chrome, wait, tap
omnibox once, wait, type, wait, return to EchoFlow and stop; NO deliberate scrolling.
The trace had two SCROLL_UNKNOWN actions and no CLICK/SET_TEXT. Raw counts were click=2,
text=0, scroll=17, focus=7, selection=2. The one target click had no source and a valid
before snapshot; it entered pending correlation but was cancelled (no timeout,
ambiguity or acceptance). Focus sources: present=4, resolved=1, unresolved=3. Selection:
present=2, resolved=1, unresolved=1. One editable focus episode started, with zero
fingerprint changes/fallback text actions. Context: benign foreign=45, confirmed
departure=74, uncertain=9, target recovery=0. The reported continued Chrome interaction
makes those departure classifications erroneous; automatic scroll notifications also
cannot be assumed to represent physical scrolling. These are owner findings, not
agent-run measurements. Device/OS/app versions and repetitions are still unspecified.

Corrected active-root authority and added a session-bound one-entry verified target
window cache. Recovery opens only that known target root behind IME/accessibility
overlays and rechecks its ID/package. Broad probing of application roots was removed.
Active target ownership cannot be overridden by background window flags. Confirmed
foreign APPLICATION foreground is departure; contradictory metadata is uncertainty.
Repeated confirmed foreign notifications no longer inflate the departure counter.

A non-extending 400 ms uncertainty grace blocks action acceptance while preserving
bounded correlation and pending text bursts. Fresh complete target evidence within
grace resumes processing; expiry/confirmed departure/Stop invalidates it. During valid
editable episodes, scroll notifications are counted and suppressed without cancelling
the click. A later demonstrated action can finalize a uniquely correlated click first.
Text fallback still requires the same HMAC state-change proof; null text is diagnosed,
not guessed. No recorder redesign, package-specific rules, persistence, networking,
AI calls, event.text reads, replay or action dispatch was added.

Validation: `gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug`
passed with **238 JVM tests**, zero failures/errors/skips. Added 26 recorder regression
tests (TeachingCorrelationTest now 81). The window-policy suite was revised from 17
to 23 tests: old expectations that background/other application metadata could override
an active target root were incorrect, and IME recovery fixtures now require a verified
cache and rechecked root. Other existing tests remain unchanged. Debug APK assembled;
lint reports no issues found. Source searches found no performAction( or dispatchGesture(
implementation. No physical-device validation, commit or push was performed by the
agent. F6 remains unresolved; T1-T14 and B1 are not marked passed. Next: repeat this exact no-scroll Chrome trial on-device and
inspect the new fixed counters before broadening the implementation.

## EXPERIMENT: accessibility-overlay one-shot tap proxy

Owner-reported follow-up evidence: Chrome conservative null-source correlation can
record CLICK; SET_TEXT remains unavailable. Zomato exposed no target CLICK/TEXT or
usable focus/selection evidence in the reported search trial, no editable episode,
and VIEW_SCROLLED notifications despite no deliberate scrolling. These notifications
are not proof of physical scrolling. The separate TouchInteractionController trial
observed DOWN and successful delegation/point resolution, but changed Zomato's visible
UI state. That approach was rejected because physical UI fidelity was not proven.

This branch (`exp/teaching-overlay-proxy`, base d9ebce8) implements a separate debug,
explicitly opted-in, one-shot accessibility-overlay experiment. It imports neither
prior touch experiment. The overlay consumes one physical tap, resolves it against an
existing complete current target snapshot, removes itself and forwards once through
dispatchGesture. It retains only structural diagnostics, not coordinates or content,
and synthesizes no RecordedAction. Teaching must be stopped; a reservation blocks
restarting teaching during the experiment so the stopped trace stays unchanged.

To try on a device: use a debug build on API 30+, start target observation, stop
teaching, check the experimental opt-in and press Arm one tap. Switch to the target;
the overlay appears only after current complete target evidence. Tap one central
control with the keyboard hidden, within 30 seconds. Inspect forwarded/failed status,
resolution counters, and before/after structural booleans back in EchoFlow. Manually
opt in and arm again for another attempt. Cancel and observation/service stop clean
up pending work. This is an evaluation procedure, not a recorded device result.

Validation: `gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug`
passes with **320 JVM tests**, zero failures/errors/skips: the original **238** tests
remain passing, plus **82** new tests (57 coordinator/lifecycle/order/privacy tests,
25 resolver/structural-evidence tests). Debug assembly passes; lint reports no issues.
Tests include recorder mutual exclusion and unchanged serialized stopped traces.
Android window/input behavior is not proven by these pure tests. No device test,
commit or push was performed. F6 remains **NOT PASSED**. T1-T14 remain **NOT TESTED**.

Next: compare normal versus proxy taps on the same Zomato control, checking visible
UI fidelity, exactly one response, overlay removal, callback outcome and fresh after
evidence. Record device/OS/app versions, date and repetitions. Do not infer teaching
actions or broaden dispatch until this physical experiment is evaluated.


## Overlay lifecycle correction after API-36 Zomato trial

Owner-reported physical evidence on an Android API-36 device: arm attempts=1,
overlay armed=1, add failures=0, then status=CONTEXT_LOST before the first physical
touch. TOUCH_DOWN=0, TOUCH_UP=0, POINT_UNIQUE=0, removal-before-dispatch=0,
gesture dispatch attempts=0 and gesture completed=0. The subsequent ordinary tap
opened Zomato Search with its keyboard because the proxy had already removed its
overlay. This does not demonstrate forwarding or behavioral equivalence: both remain
UNTESTED. Device model, OS build, Zomato version, test date and repetitions were not
provided with this report. No agent-run physical test is claimed.

The experimental lifecycle now requires 400 ms of available complete CURRENT target
evidence before installation, with another session/package/context/completeness and
deadline check at expiry. Capture/context notifications cancel the gate on uncertainty;
there is no polling. A pre-DOWN transient loss immediately removes the intercepting
window and returns to WAITING_FOR_TARGET, retaining the recorder reservation and the
original absolute 30-second deadline. Recovery must pass a fresh stability interval.
At most three installations are permitted; a fourth ends TARGET_UNSTABLE. Confirmed
departure and observation stop/replacement terminate. After DOWN, context loss ends
CONTEXT_LOST_DURING_TAP without recovery or dispatch retry.

Developer diagnostics include stability started/cancelled/confirmed, re-arm wait,
transient removal, install count, TARGET_UNSTABLE and CONTEXT_LOST_DURING_TAP. Waiting
states have no overlay. Existing snapshot validation, teaching exclusion, one-shot
dispatch, coordinate privacy and zero RecordedAction behavior remain unchanged.
F6 remains NOT PASSED; Samsung T1-T14 remain NOT TESTED. Repeat the physical trial to
check stable installation and first-touch delivery before judging tap equivalence.

Initial activation is deliberately distinct from departure after acquisition: while
EchoFlow is foreground and no valid target snapshot has yet been acquired, the attempt
waits without an overlay so the user can switch apps. This initial wait shares the
same absolute deadline and reservation. After the first valid target snapshot, any
confirmed DEPARTED result is terminal, including during stability/recovery waiting.
The user explicitly selected this initial-switch behavior; target validation for
installation and forwarding is unchanged.

Validation after the lifecycle correction: all **346 JVM tests** pass with zero
failures/errors/skips, including 26 new lifecycle regressions and all original 320
tests. Existing proxy timing fixtures now account for the 400 ms gate; the Chrome
correlation suite is unchanged. `gradlew.bat :app:testDebugUnitTest :app:assembleDebug
:app:lintDebug --offline --console=plain` succeeds using cached dependencies. Debug
assembly passes and lint reports no issues. Source checks find one experimental
dispatchGesture call and none of the prohibited node-action, controller, raw-motion
or application-overlay APIs. No commit, push or new physical test was performed.


## Post-removal dispatch settling: physical evidence and correction

The owner reports two further Zomato attempts on the physical API-36 device:

- Attempt 1 was an isolated proxy-forwarded tap: status=COMPLETED, TOUCH_DOWN=1,
  TOUCH_UP=1, POINT_AMBIGUOUS=1, OVERLAY_REMOVED_BEFORE_DISPATCH=1,
  GESTURE_DISPATCH_ATTEMPTED=1, GESTURE_DISPATCH_ACCEPTED=1, GESTURE_COMPLETED=1,
  GESTURE_CANCELLED=0, AFTER_CAPTURE_REQUESTED=1, AFTER_CAPTURE_AVAILABLE=1,
  SCREEN_CHANGED=0 and treeChanged=false. The user observed that Zomato Search
  DID NOT OPEN. The only isolated proxy-forwarded tap so far failed behavioral
  equivalence despite Android reporting injection completion.
- Attempt 2 ended status=CONTEXT_LOST with OVERLAY_ARMED=3, TOUCH_DOWN=0 and
  GESTURE_DISPATCH_ATTEMPTED=0. Search opened through a normal physical tap after
  the proxy disappeared. This is not evidence of successful proxy forwarding.

The suspected removal/input-routing race is a hypothesis, not an established cause.
The experiment now removes and verifies the overlay, enters
WAITING_FOR_DISPATCH_SETTLE for a default 80 ms (configurable 50-120 ms), then
revalidates the session, exact target, CURRENT context, complete current snapshot,
foreground package, absence of an overlay and original deadline before constructing
one gesture. Failed validation ends CONTEXT_LOST_BEFORE_DISPATCH. No touch/dispatch
retry is introduced. Scheduler callbacks replace waiting; coordinates remain only in
one transient pending point and are cleared immediately after gesture construction or
cancellation. The existing two-second callback/after timeout includes this delay;
the absolute 30-second deadline and all pre-touch stability logic are unchanged.

New counters distinguish DISPATCH_SETTLE_STARTED/COMPLETED and
CONTEXT_LOST_BEFORE_DISPATCH, plus GESTURE_COMPLETED_NO_OBSERVED_CHANGE versus
GESTURE_COMPLETED_WITH_OBSERVED_CHANGE. An observed effect is any structural tree,
coarse signature, newly unique focused/editable-focused, or new editable-node change.
Unchanged existing focus does not count. These observations are diagnostic only:
COMPLETED means the observation sequence finished, not that the intended app behavior
succeeded. Gesture completion proves injection completion only, not application-level
behavioral equivalence. Missing structural change does not prove transport failure.

Behavioral equivalence remains NOT VALIDATED. F6 remains NOT PASSED; T1-T14 remain
NOT TESTED. No new device result is claimed for the settle correction. Repeat the
isolated proxy trial and compare visible Search behavior with transport/effect counters;
record device/OS/app versions, date and repetitions.

Validation: `gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
--offline --console=plain` passed with **368 JVM tests**, zero failures/errors/skips.
Added 22 tests (18 coordinator and four structural-effect tests); all original 346
remain passing with proxy timing expectations adjusted for the settle interval. Debug
assembly passes; lint reports no issues. Source checks show exactly one experimental
dispatchGesture call and zero prohibited API matches. No commit or push was performed.


## Single-control physical success and ambiguity diagnostics

The owner reports one clean behavioral success on a physical Android API-36 device:
a single Zomato Search tap was consumed by the overlay, forwarded once, and Search
opened correctly. TOUCH_DOWN=1, TOUCH_UP=1, OVERLAY_REMOVED_BEFORE_DISPATCH=1,
DISPATCH_SETTLE_STARTED=1, DISPATCH_SETTLE_COMPLETED=1,
CONTEXT_LOST_BEFORE_DISPATCH=0, GESTURE_DISPATCH_ATTEMPTED=1,
GESTURE_DISPATCH_ACCEPTED=1, GESTURE_COMPLETED=1, GESTURE_CANCELLED=0,
AFTER_CAPTURE_REQUESTED=1, AFTER_CAPTURE_AVAILABLE=1, SCREEN_CHANGED=1,
GESTURE_COMPLETED_WITH_OBSERVED_CHANGE=1, treeChanged=true and observedEffect=true.
POINT_UNIQUE=0 and POINT_AMBIGUOUS=1: structural identification did not succeed.

Overlay forwarding: PHYSICALLY VALIDATED FOR THIS SINGLE TESTED ZOMATO SEARCH
INTERACTION, based on the owner's observed Search response and accompanying counters.
Structural target identification: NOT YET VALIDATED. This supersedes the earlier lack
of successful forwarding evidence only for this control/trial, not for other controls,
apps or repeatability. Device model, OS build, Zomato version, test date and repeated
success rate were not provided. F6 remains NOT PASSED; T1-T14 remain NOT TESTED.

The diagnostic-only branch exp/overlay-ambiguity-diagnostics starts at parent commit
8fda335b5b3d707accd600220337a624273579b4. An AMBIGUOUS resolver result now carries the
full competing candidate count (within the existing 5,000-node input bound), truncation
flag and at most five immutable structural projections. Ordering is depth, numeric
lexicographic child path, nullable resource ID, class, structural flags and copied
focus; exact ties retain canonical traversal order. Relations among retained entries
are expressed by diagnostic ordinal and structural path, not geometry or semantics.

The existing debug proxy section displays resource ID/class, clickable/editable/
scrollable/focusable/focused flags, path/depth, action category and relations. Unknown
focus metadata stays unknown. No coordinates, bounds, labels, descriptions, input,
package names or snapshot-local node IDs are exported. Sensitive containing nodes
still return SENSITIVE with no ambiguity payload. Paths, candidates and relation lists
are immutable copies; the latest payload is memory-only and cleared with the existing
candidate lifecycle. No event history or serialized schema is added.

Resolution policy is unchanged: properly containing ancestor/descendant candidates
may still yield UNIQUE; structurally related candidates that fail the existing bounds/
uniqueness rules stay AMBIGUOUS and now expose their relationship. No first-candidate
selection or semantic-equivalence inference is added. Overlay lifecycle, 400 ms gate,
80 ms settle, three-install cap, target-context rules, gesture timing/construction,
recorder reservation and after capture are unchanged. Ambiguous taps still forward
once and generate zero RecordedAction. Next: inspect a fresh physical Search tap's
candidate diagnostics before considering any resolver policy change.

Validation: `gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
--offline --console=plain` passes with **385 JVM tests**, zero failures/errors/skips.
All existing 368 tests remain unchanged and pass; 17 new ambiguity tests cover
relations, ordering/truncation, privacy, immutability and unchanged one-shot forwarding
with an unchanged serialized trace. Debug assembly passes; lint reports no issues.
Source checks show exactly the existing experimental dispatchGesture path and zero
prohibited API matches. No commit, push or agent-run device test was performed.


## Geometric specificity diagnostics

Owner-reported successful Search forwarding still produced POINT_AMBIGUOUS=1 with
four structural candidates: an anonymous clickable ViewGroup, the resource-bearing
clickable Search LinearLayout, a clickable GridView and a nested anonymous FrameLayout.
The collection/container branch and Search control were structurally unrelated; the
forwarded tap nevertheless opened Search. No target is selected from this evidence.

The ambiguity payload now adds geometryAreaRank, centerProximityRank, structuralRole
and hasResourceId. Ranking is independent of display ordering and uses the full bounded
candidate set, with shared dense ranks for ties. Only relative ranks are exported;
all raw geometry remains local. Generic platform class semantics classify collections
and containers without resource-ID keyword matching, app-specific rules or content.
Existing resolver decisions, forwarding lifecycle/timing, recorded schemas and zero
RecordedAction behavior remain unchanged. Next: inspect the four candidates' relative
ranks on-device before considering any resolution-policy proposal. F6 remains NOT
PASSED and T1-T14 remain NOT TESTED.

Validation: **402 JVM tests passed**, zero failures/errors/skips, including all prior
385 tests and 17 new geometry/role regressions. The existing privacy field allowlist
was extended only for the four approved diagnostic fields. `:app:testDebugUnitTest
:app:assembleDebug :app:lintDebug` succeeded offline; lint reports no issues. The local
build required an ignored workspace Android user directory and Kotlin's non-daemon
fallback under sandbox restrictions; no project build settings were changed. No
commit, push or additional physical validation was performed.


## Overlay context reasons after two pre-touch Zomato failures

The owner reports two consecutive physical Zomato attempts that failed before input.
Trial A ended CONTEXT_LOST after OVERLAY_ARMED=2, OVERLAY_REARM_WAIT=2,
OVERLAY_REMOVED_FOR_TRANSIENT_CONTEXT=2 and OVERLAY_INSTALL_COUNT=2; TOUCH_DOWN=0
and GESTURE_DISPATCH_ATTEMPTED=0. Trial B ended CONTEXT_LOST after
OVERLAY_ARMED=3, OVERLAY_REARM_WAIT=2, OVERLAY_REMOVED_FOR_TRANSIENT_CONTEXT=2
and OVERLAY_INSTALL_COUNT=3; TOUCH_DOWN=0 and GESTURE_DISPATCH_ATTEMPTED=0.
Neither proxy forwarding nor ambiguous-point resolution was reached in these trials.
They do not reverse the earlier isolated successful Search forwarding observation,
but they show that overlay stability/repeatability remains unresolved. The cause of
CONTEXT_LOST is not established by those aggregate counters.

TargetWindowDecision now carries a generic reason and safe active-root ownership/
matched-window-kind category. The unchanged policy branches distinguish active target
root, verified cached recovery, no/invalid/unknown active root, unmatched active
window, missing cache/window/recovered root, wrong recovered ownership, inactive
application metadata, excessive window enumeration, sanitized platform exception,
session mismatch and confirmed foreign application. None stores a foreign package,
window ID, UI content or exception message in the proxy diagnostic projection.

The existing debug proxy section shows the last context phase, CURRENT/UNCERTAIN/
DEPARTED, reason, TARGET/OTHER/UNKNOWN owner, APPLICATION/INPUT_METHOD/
ACCESSIBILITY_OVERLAY/OTHER/NOT_FOUND window kind, and fixed trigger category.
Fixed saturated counters aggregate broad reason groups and context-loss evaluations
by WAITING_FOR_TARGET, WAITING_FOR_TARGET_STABILITY, ARMED,
WAITING_FOR_DISPATCH_SETTLE, DISPATCHING and WAITING_AFTER. Diagnostics reset on a
new arm, retain only the last observation and have no event history or persistence.
They are observational: target policy, 400 ms stability, 80 ms dispatch settle,
three-install bound, gesture path, resolver, recorder and zero RecordedAction behavior
are unchanged.

Next physical run: capture the Last context line immediately after a pre-touch
failure, including phase/reason/owner/window kind/trigger, with device/OS/app version,
date and repetitions. Do not change lifecycle rules from the current evidence alone.
F6 remains NOT PASSED; Samsung T1-T14 remain NOT TESTED.

Validation: `gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug`
completed successfully using cached dependencies and the in-process Kotlin compiler.
**423 JVM tests** passed with zero failures/errors/skips: all existing 402 plus
21 new context-reason/phase/trigger/privacy tests. Two existing decision-equality
fixtures were updated to include the new safe metadata fields; their context
expectations remain unchanged. Debug assembly passed and lint found no issues.
No device run, commit or push was performed for this diagnostic change.
