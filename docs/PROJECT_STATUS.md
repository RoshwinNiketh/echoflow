# Project status

Bootstrap date: 2026-09-26. Samsung PRISM Theme 3: teachable voice automation for Android.

Implemented: single app module, launcher activity, accessibility service declaration
and lifecycle shell, serializable domain contracts, strict AI JSON parsing, AiProvider
interface, non-networking Gemini adapter stub, and initial project documentation.

Not implemented: node extraction, recorder, persistence, synthesis, intent matching,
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
Android device. Add explicit start/stop inspection with a package allowlist, bounded
node traversal, password redaction, and no background persistence or network transfer.
Observe resource IDs, labels, descriptions, classes, bounds, action capabilities,
hierarchy paths, null roots, and dynamic content. Repeat the same navigation at least
five times and across app relaunches. Record observed stability, ambiguity, and gaps.
Advance only after evidence shows whether reliable selectors are feasible; a negative
finding is valid and must be recorded rather than hidden by building more machinery.
