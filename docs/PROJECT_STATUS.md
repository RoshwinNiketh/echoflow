# Project status

Bootstrap date: 2026-09-26. Samsung PRISM Theme 3: teachable voice automation for Android.

Implemented: single app module, session controls and metrics UI, canonical bounded
accessibility snapshot engine with service integration, domain contracts, strict AI
JSON parsing, AiProvider interface, non-networking Gemini stub and JVM tests.

Not implemented: recorder, persistence, synthesis, intent matching,
replay, safety enforcement, speech, real AI calls, local model, cross-app automation.
No physical device or target app has been evaluated. T1–T14: NOT TESTED.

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

## First milestone: accessibility feasibility

Select one installed third-party app and a harmless multi-screen task on a physical
Android device. Explicit start/stop, exact package scoping, bounded traversal and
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
No instrumentation, emulator or physical-device testing was run. F1–F8, B1–B3 and
Samsung T1–T14 remain NOT TESTED. Follow TARGET_APP_EVALUATION.md before claiming
real-app feasibility. Time-budget and privacy limits are in KNOWN_LIMITATIONS.md.

Added: accessibility/AccessibilitySessionController.kt, AccessibilitySnapshotEngine.kt,
AndroidSnapshotNode.kt, SnapshotModels.kt, SnapshotPolicies.kt, plus
app/src/test/java/com/echoflow/accessibility/SnapshotEngineTest.kt.
Modified: MainActivity.kt, EchoFlowAccessibilityService.kt, strings.xml, AGENTS.md,
README.md and documentation (ARCHITECTURE, PROJECT_STATUS, DECISIONS,
KNOWN_LIMITATIONS, METRICS, TARGET_APP_EVALUATION, TEST_MATRIX, DEMO_SCRIPT and
the stale observation-implementation note in FLOW_SCHEMA). No commit/push performed.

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
detection, Gemini, recording or persistence added. No commit or push performed.
