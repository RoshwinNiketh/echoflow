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

## Touch-boundary diagnostics after target-app trials

Latest owner-reported physical evidence (not agent-run validation): Chrome's
conservative null-source CLICK correlation succeeded; SET_TEXT remains unavailable.
This supersedes the earlier unsuccessful Chrome click trial described above.

Zomato: start observation/teaching, switch to Zomato, wait, tap search, wait, type,
wait, return to EchoFlow and stop, with **no deliberate scrolling**. The trace had
three SCROLL_UNKNOWN actions and no CLICK/SET_TEXT. Raw events: click=2, text=0,
scroll=32, focus=6, selection=0. Target CLICK=0 (foreign=2); target TEXT=0; usable
target focus/selection evidence=0; editable episodes/fingerprint changes/fallback
text=0. Target scroll pipeline: events/source-present/before-available/resolved=5,
accepted=3, duplicate-or-coalesced=2. Context: active-target-root accepted=735,
uncertainty suspended=2, grace expired=0, benign foreign retained=61, confirmed
departure=3, uncertain=4. Target-window handling is substantially better, but target
semantic events are insufficient for this interaction. Programmatic-looking scroll
notifications were recorded despite no deliberate scroll; their cause is not proven.
Device/OS/app versions, date of each physical trial and repetitions remain unspecified.

Added observe-only TYPE_TOUCH_INTERACTION_START/END subscriptions and explicit
triggers. No source lookup or package-specific source expectation applies to these
system boundaries. A pure tracker retains at most one active/awaiting-after episode,
one compact completed summary and fixed saturating counters. Start/End use copied
event times and local monotonic receipt times; nested starts abort the prior active
episode, malformed ends reset safely. Active episodes expire at 5 seconds. Stop
freezes diagnostics, new teaching Start resets them, process death loses everything.

Before evidence must be canonical, current, complete, same session and exact target.
End in verified target context requests the existing coalescer with a 150 ms minimum
settle delay, still respecting its 300 ms capture interval. One pending timer/request
is retained, with no busy-wait or polling loop. After association requires a new
complete current target snapshot after End and settling, within 1 second of End and
the original 5-second bound. Context loss cancels after association; foreign roots
are never traversed. Captures requested only by touch diagnostics bypass action
creation/finalization. Existing semantic-event recording and SCROLL_UNKNOWN rules
remain unchanged.

Diffs compare bounded structural projections: input focus/selection transitions,
editable appearance/disappearance, actionable/resource-ID sets and structural tree
identity. Signature comparisons exclude labels. Snapshot-local node IDs are ignored;
duplicate identities/multiple focus or selection candidates are ambiguous. Sensitive
nodes are excluded, and text/description/sibling labels are never retained. Input
focus (`isFocused`) is newly copied into the canonical normalized node model.
These observations do not establish causation, intent or an action to replay.

Scroll totals distinguish events inside/outside active touch episodes, with separate
target-only totals. Completed episodes count the five semantic event categories.
After Stop, the developer UI shows only fixed counters and structural booleans/counts;
no coordinates, labels, package names, identities, raw trees or literal input.

F6 remains **NOT PASSED**. Samsung T1-T14 remain **NOT TESTED**. Next: repeat the
no-deliberate-scroll Zomato and Chrome trials on a physical device and compare touch
delivery, target scroll-inside/outside counts and structural changes. Do not infer
CLICK/SET_TEXT from touch boundaries or change scroll recording based on them yet.

Validation: `gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug`
passed with **297 JVM tests**, zero failures/errors/skips. All existing 238 tests
remain passing. Added 41 pure touch/diff tests, 13 recorder integration tests and 5
coalescer tests (59 new tests total). Coverage includes malformed/expired episodes,
session/context/completeness gates, privacy/immutability, diff ambiguity, separate
scroll totals, Start reset/Stop freeze, no touch-derived actions, and preserving
ordinary pending captures when diagnostic requests merge. Debug assembly succeeded;
lint reports no issues found. Searches of app/src/main found no performAction(,
dispatchGesture( or onMotionEvent( implementation. No physical validation, commit or
push was performed by the agent for this change.

## Delegating touch controller experiment

Branch: `exp/delegating-touch-probe`, from `fix/teaching-event-correlation`.
Owner-reported physical device API level: **36**. Chrome records a conservative
null-source CLICK on `chrome:id/url_bar`; VIEW_TEXT_CHANGED remains absent and SET_TEXT
fallback still did not fire. Zomato supplies zero target CLICK/TEXT and usable target
focus/selection sources, no editable episode, and noisy VIEW_SCROLLED despite no
physical scroll. The previous AccessibilityEvent touch experiment delivered
TOUCH_START_EVENTS=0, TOUCH_END_EVENTS=0, TOUCH_EPISODES_STARTED=0. These are owner
reports; model, app versions, exact trial dates and repetitions remain unspecified.

Added a default-off, debug-only/API-33+ controller probe. Check its experimental opt-in
before Start Teaching. An explicit service-owned listener handles arming and immediate
Stop/observation replacement cleanup. Unbind/destruction, failures and a non-renewable
120-second watchdog also disarm. Metadata declares touch-exploration capability, but
the request flag is never on by default. Dynamic changes preserve other flags. Cleanup
failure is surfaced and requests emergency service disable. Flag read-back does not
prove successful physical input routing.

Each ACTION_DOWN requests delegation before diagnostic work regardless of package.
Then verified current target context allows transient point resolution against the
complete canonical snapshot, without a second tree walk. Coordinates are discarded;
the structural candidate is diagnostic only. STATE_DELEGATING then STATE_CLEAR supplies
End for the existing bounded episode/150 ms capture/diff path. A missing delegation
confirmation is diagnosed and bounded to 1 second. No replacement click, action
inference, persistence, network, AI or replay was added.

Removed the old TYPE_TOUCH_INTERACTION_START/END subscription/mapping. Internal
boundary categories remain. One old test feeding boundaries through RecordingEvent
was renamed/refactored to assert that this removed path cannot start/complete episodes;
controller integration tests cover the replacement. Other existing tests are retained.

The UI labels the probe EXPERIMENTAL and shows armed state, fixed counters, stop/failure
reason and optional structural candidate metadata without bounds or coordinates.
Disarm clears structural evidence; fixed counters remain. Chrome correlation, context
recovery, uncertainty grace, snapshot privacy and strict schemas are preserved.
minSdk remains 26. No dependency or module was added. F6 remains **NOT PASSED**;
Samsung T1-T14 remain **NOT TESTED**.

Next physical task: on the API 36 phone, confirm ACTION_DOWN delivery, STATE_DELEGATING,
an unchanged real Zomato tap, useful point-resolution results, and Stop/watchdog cleanup.
Record device/app versions, dates and repetitions. No controller-derived action
synthesis until that evidence exists.

Validation: `gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug`
passed with **374 JVM tests**, zero failures/errors/skips. Added 77 tests: 36 controller
coordination, 22 point resolver, 17 lifecycle/recorder integration and 2 diagnostic
capture cancellation tests. The prior 297 remain covered; only the obsolete event-path
test described above changed expectation. All 81 Chrome/teaching correlation tests pass.
Debug assembly succeeded; lint reports no issues found. Production-source searches
found zero uses of performAction, dispatchGesture, performClick, performLongClickAndStartDrag,
requestDragging, requestTouchExploration or setMotionEventSources. The sole motion
callback is nested TouchInteractionController.Callback.onMotionEvent; there is no
AccessibilityService.onMotionEvent override. requestDelegating is the only controller
control request. No physical test, commit or push was performed by the agent.
