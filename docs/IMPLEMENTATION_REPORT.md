# Implementation report — 2026-09-30

Historical report of the initial architecture pass. Its blocker and test-count statements
are superseded by PRE_DEVICE_REVIEW.md; this file is retained as implementation history.

## A. Executive summary

The repository now contains executable teaching/replay infrastructure rather than only
observation contracts: Flow v3, strict storage, credential gating, service actions,
physical overlay relay, deterministic compilation/review/save, speech, intent routing,
optional Firebase matching and a limited semantic goal runtime. The larger mission is
not fully realized: semantic enrichment, broad cross-app navigation, automatic ordinal
learning and source-flow insertion of new parameters remain limited/unavailable.
No physical success is claimed. No commit, push, merge or cherry-pick was performed.

## B. Architecture actually implemented

One Kotlin Android module, minSdk 26/SDK 35, platform widgets, serialization and plain
ports. AccessibilityService alone owns Android accessibility. The canonical engine is
unchanged; the service adds target-window policy, bounded descriptor reacquisition,
action adapter and teaching overlay. Domain runtime has separate concrete replay and
goal/skill coordinators. Their snapshots and callbacks remain transient and bounded.

## C. Exact file inventory

Modified (26 files):

```text
.gitignore
AGENTS.md
README.md
app/build.gradle.kts
app/src/main/AndroidManifest.xml
app/src/main/java/com/echoflow/MainActivity.kt
app/src/main/java/com/echoflow/accessibility/AndroidSnapshotNode.kt
app/src/main/java/com/echoflow/accessibility/EchoFlowAccessibilityService.kt
app/src/main/java/com/echoflow/accessibility/UiModels.kt
app/src/main/java/com/echoflow/ai/AiProvider.kt
app/src/main/java/com/echoflow/ai/GeminiAiProvider.kt
app/src/main/java/com/echoflow/flow/FlowModels.kt
app/src/main/java/com/echoflow/reporting/RunModels.kt
app/src/main/java/com/echoflow/safety/README.md
app/src/main/java/com/echoflow/speech/README.md
app/src/main/java/com/echoflow/storage/README.md
app/src/main/res/values/strings.xml
app/src/test/java/com/echoflow/ContractSerializationTest.kt
docs/ARCHITECTURE.md
docs/DECISIONS.md
docs/FLOW_SCHEMA.md
docs/KNOWN_LIMITATIONS.md
docs/PROJECT_STATUS.md
docs/TARGET_APP_EVALUATION.md
docs/TEST_MATRIX.md
gradle.properties
```

Added (16 files, deliberately untracked until reviewed):

```text
app/src/main/java/com/echoflow/EchoFlowRuntime.kt
app/src/main/java/com/echoflow/accessibility/ServiceActionExecutor.kt
app/src/main/java/com/echoflow/accessibility/TargetWindowOwner.kt
app/src/main/java/com/echoflow/accessibility/TeachingOverlay.kt
app/src/main/java/com/echoflow/ai/PrivacyProjection.kt
app/src/main/java/com/echoflow/flow/FlowValidator.kt
app/src/main/java/com/echoflow/intent/IntentRouter.kt
app/src/main/java/com/echoflow/recording/TeachingCoordinator.kt
app/src/main/java/com/echoflow/replay/ReplayCoordinator.kt
app/src/main/java/com/echoflow/replay/SelectorResolver.kt
app/src/main/java/com/echoflow/replay/SemanticCoordinator.kt
app/src/main/java/com/echoflow/safety/SafetyGate.kt
app/src/main/java/com/echoflow/speech/VoiceInput.kt
app/src/main/java/com/echoflow/storage/FlowRepository.kt
app/src/test/java/com/echoflow/SemanticEngineTest.kt
docs/IMPLEMENTATION_REPORT.md
```

Deleted files: none. Legacy structural recorder code/tests remain for regression coverage;
the production UI does not start it.

## D–E. Flow v3 and GoalGraph

Flow stores sourcePackage, canonical utterance, examples, slots, concreteSteps, semantic
TaskTemplate and terminalCondition. Typed goals carry parameters, dependencies, allowlisted
skills and clarification metadata. Validator enforces versions, bounds, unique IDs,
DAG/reachability, slot/step/goal references, binding consistency, resource-name shapes,
package scope, structural screen patterns and no sensitive demonstrated values or
persisted child paths. Imported old flows are rejected; no speculative migration.

Goal compilation preserves evidenced input/selection conditions, not a copied list of
source navigation actions. Semantic runtime grounds destination predicates independently
and never reads source selectors. Unknown prerequisites ask rather than invent a value.
No automatic realization cache is implemented.

## F–G. Teaching, text and IME

Explicit teaching captures a fresh before state and bounded touch candidates. Overlay
removal/absence precedes gesture injection. Injection completion means transport only;
a fresh changed target state is required for evidence. Tap/long press/vertical swipe
mapping exists. Ambiguous targets still relay but unresolved meaning blocks save.
Foreign context pauses interception; interrupted unverified evidence cannot compile.

Keyboard visibility suspends interception. Ordinary focused input is debounced into
SET_TEXT evidence with a reviewed demonstrated slot; password/data-sensitive text is
redacted before access. IME_ACTION requires settled text, exposed IME_ENTER, observed
keyboard dismissal and a discriminating submitted-query transition. Keyboard dismissal
alone does not invent a submission. Inference is physically unvalidated.

## H. Selectors

Compiler emits resource-ID, description and text alternatives, with parent/container
and a unique safe sibling anchor where available. Resolver implements unique/ambiguous/
unresolved outcomes, slot values and unique-container ordinals. Weak paths are rejected.
Automatic ordinal intent/result/ad classification and deeply nested card anchors remain
unimplemented; these cannot be claimed from the ordinal fixture test.

## I–K. Replay, executor and SafetyGate

Concrete replay validates the flow, exact session/package and required slots, then
checks current state and resolves deterministically. Fresh complete after state verifies
effects; equal structural patterns alone cannot prove a click. Satisfied discriminating
steps may skip. Per-step bounds and one global 30-second budget produce finite outcomes.
Cancellation/token checks reject stale callbacks.

The service-side executor requires active token/current snapshot membership, repeats
SafetyGate on a fresh canonical capture, reacquires the current node through a bounded
path and verifies descriptor/package/sensitivity before action. Supported semantic node
actions are preferred. Click/long-click fallback uses fresh bounds only. Unsupported
IME/scroll actions fail closed; no saved coordinates execute. Global BACK is also gated.

SafetyGate rejects stale, partial, unreadable and uncertain package/session evidence.
Password/input-type/API-34 data-sensitive and generic authentication/payment/OTP signals
stop dispatch. A learned handoff boundary produces COMPLETED_TO_BOUNDARY with an
undispatched boundary marker. An unrelated authentication prompt produces ASKED_USER.
Custom mislabeled credentials remain a device/runtime uncertainty.

## L–M. Parameter realization and changed screens

SkillLibrary can change one unique numeric +/- region toward a supplied 1–20 count,
verify one-unit progress each time and stop at 20 operations/30 seconds. It can select
an exact visible option/destination and verify selected/checked state. Bound synthesis
goals are required; unsupported context/navigation/off-screen controls ask. Changed
synthesized parameters route to semantic mode rather than being silently ignored.
Automatic insertion into a demonstrated source navigation sequence is not implemented.

Recovery currently skips verified satisfied steps or asks a specific question. There
is no destructive reset, autonomous popup dismissal or indefinite scroll search.

## N–S. Speech, storage, Firebase, privacy, reports and UX

Push-to-talk uses SpeechRecognizer, preferring on-device when available, with runtime
microphone permission, lifecycle destruction and generation guards. Transcript review
and explicit Run/Teach remain required; voice failures never authorize actions.

AtomicFile supplies small private transactional storage: strict version-1 envelope,
100 validated Flow v3 objects maximum, 20 finished RunLog v2s. Restart restores these
artifacts but never a live observation/run. Corrupted/unsupported storage is preserved
and reported; recovery requires a reviewed backup or explicit Android app-data reset.

Firebase BoM 33.16.0/firebase-ai 16.2.0 is pinned to the toolchain; only GeminiAiProvider
imports its SDK. Structured cloud intent matching has a 15-second deadline, strict schema
and request-local ID/slot validation plus full local intent validation. Missing config
returns AI unavailable. Synthesis enrichment and AI UI grounding explicitly remain
unavailable. Local setup: register com.echoflow, enable AI Logic/Google backend, supply
ignored app/google-services.json, configure App Check for your distribution/project,
confirm the centralized model availability, rebuild and test synthetic commands. See
KNOWN_LIMITATIONS.md and its official Firebase setup/schema references. Configured
networking, App Check and cloud quality were not physically tested.

PrivacyProjection bounds and filters model DTOs; raw bounds/paths, editable/password
values, raw snapshots and event history are excluded. Snapshots, candidate sets and touch
paths have no persistence route. No screenshot capture implementation exists; the visual
fallback policy only tests API/safety/semantic-mode eligibility. Raw prose/coordinates
cannot directly call the action port. Strings in RAM are not claimed securely erased.

Reports distinguish verified completion, learned handoff, user questions, stuck, failure
and cancellation, with stopped step/goal and redacted action/skill outcomes. Numeric
operations log individually; transport accepted with unknown effect is not success.
Recent reports omit continuations/parameter answers. Finished runs and reviewed teaching
clear the observation repository. Mid-run resumable continuation is not implemented.

UI includes microphone/text/transcript, Run/Teach and exact app picker, teaching status,
Stop/Discard, terminal choice, reviewed Save/Cancel, flow selection/deletion, clarification
and partial slot answers, run cancellation, handoff/last report, accessibility settings
and an advanced metrics view. English-only localization is intentional for this pass.

## T–W. Tests and build results

New SemanticEngineTest: 76 JVM tests. Total: **210 tests passed, 0 failures, 0 errors,
0 skipped** (76 new + prior 134). Breakdown: 43 snapshot, 9 coalescer, 64 legacy teaching,
18 serialization and 76 semantic architecture tests.

Coverage includes strict version/storage imports, DAG/references/bindings, selector
unique/ambiguous/unresolved/anchor/slot/ordinal behavior, gesture classification/removal
ordering/ambiguity, text/IME/privacy, exact and uncertain intents, current action
membership, safety/boundaries, effect verification, changed state, cancellation/stale
callbacks, numeric/option realization and cross-app isolation. Android platform delivery,
window/overlay lifecycle and configured cloud behavior remain device/integration tests.

Required wrapper targets passed with JDK 21:

```powershell
$env:JAVA_HOME='C:\Users\roshw\.jdks\jbr-21.0.11'
$env:GRADLE_USER_HOME=Join-Path (Get-Location) '.gradle-user-home'
$env:ANDROID_USER_HOME=Join-Path $env:GRADLE_USER_HOME 'android'
gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug '-Pkotlin.compiler.execution.strategy=in-process'
```

assembleDebug: SUCCESS. lintDebug: SUCCESS, **0 errors, 2 dependency-update warnings**
for the intentionally pinned Google Services plugin/BoM. API-guard lint errors found
during iteration were fixed; no lint baseline or suppressed NewApi checks were added.
Build succeeds with **no google-services.json**. No device validation performed.

Evidence: app/build/test-results/testDebugUnitTest/TEST-*.xml;
app/build/reports/lint-results-debug.txt and .html;
app/build/outputs/apk/debug/app-debug.apk.

## X–Z. Diff, whitespace and Git state

`git diff --stat` (tracked modifications only; excludes the 16 new untracked files):
**26 files changed, 853 insertions(+), 971 deletions(-)**. Exact path inventory is above.
`git diff --check`: PASS. All changes remain unstaged/uncommitted; 26 modified files
and 16 new files, no deletions. Branch feat/semantic-flow-engine; HEAD and main remain
**a17252cf177bef2461f0def5b984a9adf30d50cd**. No commit/push/merge/cherry-pick.

## AA–AB. Runtime uncertainties and deliberate limits

Every real device action path, overlay removal, IME inference, OEM magnification/window
behavior, sensitive custom widgets, selector/signature stability, process restart and
cloud matching needs physical evidence. An accepted in-flight platform gesture may
finish after cancellation; later actions/stale results cannot be authorized.

Full semantic interpretation of demonstrations, new navigation prerequisites, automatic
ordinal learning, general source-flow parameter insertion, broad cross-app skill planning,
AI candidate grounding, App Check adapter and mid-run resume are deliberately incomplete.
The bounded implementations ask or return unavailable at those boundaries because no
locally validated grounding/provenance is available; no judge-specific fallback was added.
Screenshot capture remains eligibility architecture only to preserve tree-grounded,
credential-safe execution without arbitrary coordinate proposals.

Explicit invariant audit:

- Build with no Firebase configuration: YES, validated.
- API key present in tracked files: NONE found; no key added. No prohibited local config
  or signing file is tracked (filename and common key-pattern scans).
- App/judge-specific executable production rules: NONE found in Kotlin production sources.
- Every automation node/gesture/global action path passes SafetyGate: YES, source audit.
- Raw snapshot/screenshot/touch path can reach repository persistence: NO implementation path.
- AI proposal can directly dispatch without local validation: NO.
- Source-package selectors can execute in semantic/cross-app mode: NO; coordinator/port
  package checks and isolation tests enforce the separate mode.
- T1–T14 remain NOT TESTED: YES; official T1–T14 table rows are byte-for-byte unchanged.
  B1–B3 remain NOT TESTED. JVM checks do not promote F1–F8 runtime results.
