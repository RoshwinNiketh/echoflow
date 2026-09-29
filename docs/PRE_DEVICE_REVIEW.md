# Critical pre-device review — 2026-09-30

This review inspected actual production sources, the tracked working diff and untracked
implementation files, rather than accepting IMPLEMENTATION_REPORT.md as evidence.
Branch: feat/semantic-flow-engine. HEAD/base main:
a17252cf177bef2461f0def5b984a9adf30d50cd. No commit, push, reset or discard was performed.
These are implementation-path assessments, **not physical test results**. Official
T1–T14 and B1–B3 remain NOT TESTED; their table rows are unchanged from HEAD.

## 1–14. Actual paths and assessments

| ID | Assessment | Traced production path and practical limits |
| --- | --- | --- |
| T1 | IMPLEMENTATION PATH PRESENT | MainActivity Teach → exact app picker → ACTIVE session → service canonical captures/TeachingOverlay → physical relay → TeachingCoordinator before/after verification → deterministic target resolution or prepareReview/confirmTarget dialogs → TeachingCompiler → reviewed Save → FlowRepository. Overlaps no longer inherently prevent REVIEWING. Interrupted/unverified actions, missing durable criteria or unrepresentable targets still refuse save. |
| T2 | IMPLEMENTATION PATH PRESENT | MainActivity Run → IntentRouter exact → runFlow → ReplayCoordinator.start on the learned source package → service scheduler tick → local resolution → ServiceActionExecutor → fresh canonical gate/current descriptor → platform action → verified after state → learned terminal. Real selector/signature stability and overlay behavior require device evidence. |
| T3 | IMPLEMENTATION PATH PARTIAL | Exact miss → Activity coroutine → shared injectable IntentDispatch.resolve → PrivacyProjection → GeminiAiProvider.matchIntent → strict typed decode/request-local validation → IntentRouter.validate → runFlow → normal replay. Synthetic providers prove both paraphrases reach replay and invalid outputs cannot. This checkout has no app/google-services.json: actual paraphrases explicitly report AI unavailable. Firebase provisioning/App Check/network quality remain unvalidated. |
| T4 | IMPLEMENTATION PATH PRESENT | Ordinary safe SET_TEXT evidence → demonstrated input Slot + SLOT_BOUND StepInput → exact unique demonstrated-value propagation into later target/container/anchor criteria → boundStepIds → runtime value validated → SET_TEXT(B) and later selector(B). Resource alternatives also carry the entity constraint. Substrings or multiple equal demonstrated values are not guessed. |
| T5 | IMPLEMENTATION PATH PARTIAL | Compiler recognizes an observed unambiguous counter with a sibling increment control and resource-backed parent → optional count slot + VALUE_EQUALS/ADJUST_NUMERIC_VALUE goal + GoalInsertion before its observed step → normal ReplayCoordinator keeps learned navigation and grounds only that compatible scope → bounded one-unit verified changes → concrete route resumes. Hidden/multiple counters or absent compatible state cannot be inferred; they require user help. |
| T6 | IMPLEMENTATION PATH PARTIAL | Compiler recognizes a resource-backed saved-address/destination group with multiple selectable rows and one default → optional choice slot + DESTINATION_SELECTED/SELECT_DESTINATION insertion → normal replay reaches that state → exact observed choice → checked/selected verification → route resumes. Hidden selector navigation, unnamed groups and unobserved choices are not fabricated. |
| T7 | IMPLEMENTATION PATH PRESENT | Discriminating postconditions and already-filled input can skip; verified default parameter predicates can satisfy dependencies. Divergent screens, missing scopes or ambiguous controls produce contextual step/parameter questions and end the segment. No broad popup navigation was added. |
| T8 | IMPLEMENTATION PATH PRESENT | Teach independently selects a second launcher app; every Flow/selector/session stores that exact source package. Persistence holds multiple flows; normal replay rejects another package. This does not depend on B2. |
| T9 | IMPLEMENTATION PATH PRESENT | Compiler firstResult derives a scoped ordinal 0 only for a recognized scroll collection with repeated homogeneous direct/nested card templates, a first demonstrated card and exactly one equivalent actionable target per card. Result text identity is omitted. Synthetic query A → query B resolves result B. Arbitrary first children/heterogeneous structures do not become ordinals; weak collection targets require confirmation. Reading order and ads remain device uncertainties. |
| T10 | IMPLEMENTATION PATH PRESENT | ReplayCoordinator.start sets one monotonic start; tick enforces 30 seconds total and per-step limits. Inserted actions/progress do not reset start or step budget. Missing/stale state waits only within that budget; questions or stuck reports terminate. |
| T11 | IMPLEMENTATION PATH PRESENT | Four dispatch sites, all service-owned and gated; detailed audit below. Learned USER_HANDOFF remains mandatory and independent of requiresUserConfirmation. Credential blocks are NOT_DISPATCHED, with no action authorized. Custom mislabeled widgets and Android races still require device testing. |
| T12 | IMPLEMENTATION PATH PRESENT | Exact miss consults the provider; provider UNKNOWN or unavailable stays user-visible and offers teaching. Invalid proposals do not become MATCH or call an action port. |
| T13 | IMPLEMENTATION PATH PRESENT | Duplicate exact flows or validated provider CLARIFY → Activity stores partial slot state → flow picker/value dialog → merge → local validation → run only with sufficient valid values. MainActivity never guesses an ambiguous target/flow. |
| T14 | IMPLEMENTATION PATH PRESENT | Replay/semantic finished callback → EchoFlowRuntime.repository.record → AtomicFile strict envelope → new-process FlowRepository decode → lastRun → MainActivity lastRun/RunReport.describe. Learned handoff explicitly succeeds only up to handoff. ASKED_USER/STUCK/FAILED/CANCELLED are not success; actual step/goal IDs and credential NOT_DISPATCHED markers survive codec reload. Physical Android restart/write recovery remains untested. |

### T11: every production dispatch site

- ServiceActionExecutor.performGlobalAction(BACK): active run token/exact session and
  original snapshot membership, then fresh canonical capture + SafetyGate immediately
  before the global action. WAIT performs no platform action.
- ServiceActionExecutor.node.performAction: same entry gates, bounded synchronous path
  reacquisition, platform descriptor/package/password/enabled checks, then dispatchAllowed
  recaptures canonically, repeats session/token/SafetyGate and confirms the same descriptor.
- ServiceActionExecutor.dispatchGesture: only click/long-click from current selected
  bounds; the same final dispatchAllowed fresh capture and descriptor check precedes injection.
- TeachingOverlay.dispatchGesture: only the physically supplied bounded gesture in an
  explicit teaching session; overlay absent, exact token/current session, IME/magnification
  checks and a fresh canonical SafetyGate check immediately before injection.

The production-source scan found no other performAction/dispatchGesture/performGlobalAction
site. Canonical capture and synchronous reacquisition remain inside service ownership.
Checked action results preserve a fresh service-side credential block through the runtime
proxy into the coordinator; it becomes a local handoff/question with NOT_DISPATCHED,
rather than losing the credential reason in a boolean failure callback.
No event.text/source-text reader, persisted touch path, screenshot execution or debug bypass
was added. An already accepted platform gesture cannot be retracted by cancellation.

## 15. Files changed in this review

Production fixes (paths relative to repository root):

```text
app/src/main/java/com/echoflow/MainActivity.kt
app/src/main/java/com/echoflow/EchoFlowRuntime.kt
app/src/main/java/com/echoflow/flow/FlowModels.kt
app/src/main/java/com/echoflow/flow/FlowValidator.kt
app/src/main/java/com/echoflow/recording/TeachingCoordinator.kt
app/src/main/java/com/echoflow/replay/ReplayCoordinator.kt
app/src/main/java/com/echoflow/replay/SelectorResolver.kt
app/src/main/java/com/echoflow/replay/SemanticCoordinator.kt
app/src/main/java/com/echoflow/accessibility/ServiceActionExecutor.kt
app/src/main/java/com/echoflow/intent/IntentDispatch.kt (new)
app/src/main/java/com/echoflow/reporting/RunModels.kt
app/src/main/java/com/echoflow/storage/FlowRepository.kt
app/src/test/java/com/echoflow/PreDeviceReviewTest.kt (new)
README.md
docs/ARCHITECTURE.md
docs/DECISIONS.md
docs/FLOW_SCHEMA.md
docs/KNOWN_LIMITATIONS.md
docs/PROJECT_STATUS.md
docs/IMPLEMENTATION_REPORT.md (marked historical/superseded)
docs/PRE_DEVICE_REVIEW.md (new)
```

Existing implementation files were retained. SemanticCoordinator changes correct only
credential reporting/stop IDs; they do not expand cross-app execution. Storage also
recognizes an AtomicFile backup-only recovery state and permits the bounded extra skill logs.

## 16–18. Tests and build

PreDeviceReviewTest adds 34 JVM tests covering overlap/behavioral target resolution,
human review/save, slot input/target/anchor propagation, direct/nested first-result
learning and weak-collection refusal, inferred count/destination skills through normal
replay, satisfied defaults, prerequisites, missing scopes, unmet-parameter handoff,
unchanged absolute deadlines, provider fallback/invalid output, credential reporting
and persisted report presentation, including typed fresh service credential rejection.
Final result: **244 tests passed, 0 failures, 0 errors, 0 skipped**.
assembleDebug: **SUCCESS**. lintDebug: **SUCCESS, 0 errors, 2 warnings**.
The final combined wrapper command completed successfully after the last source edit.

Prior suites retained: 43 SnapshotEngineTest, 9 CaptureCoalescerTest,
64 TeachingRecorderTest, 18 ContractSerializationTest, 76 SemanticEngineTest.
Evidence: app/build/test-results/testDebugUnitTest/TEST-*.xml.

Required command with JDK 21 and workspace caches:

```powershell
$env:JAVA_HOME='C:\Users\roshw\.jdks\jbr-21.0.11'
$env:GRADLE_USER_HOME=Join-Path (Get-Location) '.gradle-user-home'
$env:ANDROID_USER_HOME=Join-Path $env:GRADLE_USER_HOME 'android'
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug '-Pkotlin.compiler.execution.strategy=in-process'
```

No Firebase config is required for this build. APK:
app/build/outputs/apk/debug/app-debug.apk. Lint evidence:
app/build/reports/lint-results-debug.txt and .html. Two existing dependency-version
warnings concern Google Services 4.4.2 and Firebase BoM 33.16.0; no lint baseline was added.
The current model identifier is listed in official [Firebase supported models](https://firebase.google.com/docs/ai-logic/models);
listing does not establish configuration, availability to this project or matching quality.

## 19–21. Working diff and Git

Tracked-only git diff --stat: 26 files changed, 940 insertions(+), 970 deletions(-).
This is the entire uncommitted architecture pass plus this review, not review-only churn.
Git excludes new untracked files from that stat. Final status has 26 modified tracked files
and 19 untracked files (prior 16 plus IntentDispatch, PreDeviceReviewTest, this report),
no deleted files or staged changes. All remain on the original branch/base above.
git diff --check is clean; new-file whitespace is checked separately because Git excludes
untracked files. No prohibited configuration/signing file is tracked; the production
judge/app-string scan is empty. No commit or push occurred.

## 22. Remaining main-rubric blockers and device risks

- T3 requires the owner's ignored Firebase configuration, backend/App Check provisioning
  and real paraphrase evaluation. No-config behavior is intentionally AI unavailable.
- T5/T6 insertion exists, but requires recognized observed controls and compatible state.
  Hidden navigation/default destinations or unobserved option values still need a reviewed
  demonstration/enrichment; this pass does not invent those operations.
- T1/T2/T4/T8/T9 require real-tree selector, resource/signature, reading-order, overlay,
  keyboard and action-effect evidence. Resource-free or heterogeneous custom views,
  shared screen IDs and substring entities can still cause review/refusal/stuck outcomes.
  Equal before/after patterns alone never prove a click. Terminal patterns are heuristics;
  shared IDs can stop prematurely and must be validated on the intended screens.
- T11 custom sensitive widgets/OEM window behavior and action/capture races need harmless
  device validation. JVM/source checks cannot establish credential safety on an actual app.
- T14 Android AtomicFile restart/backup recovery and service teardown/report lifecycle
  need physical integration evidence; JVM tests prove the codec/presentation path only.

These limits do not erase the connected normal-replay paths added here. No official
test status was promoted without device/OS, app version, date, repetitions and redacted evidence.

## 23. Bonus limits kept separate

B1 noise rejection needs physical evidence. B2 broad cross-app prerequisite/navigation,
semantic enrichment and visual grounding remain limited/unavailable; no B2 capability
was expanded. B3 mid-run continuation/resume remains deferred. All bonuses are NOT TESTED.
