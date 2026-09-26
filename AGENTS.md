# EchoFlow contributor instructions

Build a minimal Samsung PRISM Theme 3 prototype in one Kotlin Android `app` module.
Keep minSdk 26. Use kotlinx.serialization for persisted models and all AI contracts.
Depend on AiProvider, never a vendor SDK outside its adapter. GeminiAiProvider is a
stub; do not silently fabricate AI results. LocalModelProvider is future work.

Initial physical snapshot feasibility is user-reported for YouTube, Chrome, Zomato
and Amazon; selector stability is not established. Teaching recording is memory-only
and observe-only. Do not add replay, synthesis, local model or cross-app behavior
without explicit follow-up scope. Credential gating must precede any future dispatch.

Never commit credentials, local.properties, .env files, signing keys, personal traces,
or raw sensitive UI content. Do not add an API key to BuildConfig or resources.
AI decisions are untrusted proposals. Future execution must validate schema semantics,
package scope, current snapshot membership, confirmation, and cancellation locally.

Use JDK 17 or 21 with the checked-in Gradle wrapper. Run `./gradlew :app:assembleDebug
:app:testDebugUnitTest :app:lintDebug` for relevant changes. Keep documentation aligned with actual behavior.
T1–T14 remain NOT TESTED until their prescribed evidence exists. Compilation is not
device validation. Record device, app version, date, repetitions, and evidence for
future test results. Avoid additional modules, DI frameworks, or speculative refactors.

Official Samsung T1–T14 definitions in docs/TEST_MATRIX.md must never be renumbered,
reinterpreted, or replaced. Internal engineering/feasibility tests use F1/F2/etc.
Optimize for a real-user-capable architecture, not a demo-only script. Never hard-code
judge examples or package-specific flows; example fixtures are not executable policy.
Future accessibility capture/actions must be package-scoped, state-gated, bounded,
and protected by a local credential gate before every action. Fail closed on unknown
state. Prefer deterministic UI resolution before AI fallback. Never execute raw LLM
text or loosen strict schema parsing to tolerate poor model output. AI proposals
must pass local semantic validation. Inspectable flows do not mean every replay
action requires confirmation; credential safety is independent of that flag.

AccessibilityService is the only owner of the platform accessibility connection.
Other EchoFlow subsystems consume immutable normalized snapshots. Use the canonical
AccessibilitySnapshotEngine; never add independent rootInActiveWindow walkers or retain
AccessibilityNodeInfo/AccessibilityEvent in domain state, repositories or async queues.
Observation requires an explicit ACTIVE session with one exact package. Preserve
node/depth/time/text/context bounds, capture-time password redaction and stop/restart
invalidation. Raw snapshots are local/transient; no logs, disk persistence or network
serialization. AI must use a separate minimized/redacted representation. Snapshot-local
IDs and candidate signatures are not durable selectors or proven screen identities.
JVM evidence cannot mark runtime F1–F7 or Samsung T1–T14 passed. Current implementation
dispatches zero UI actions/gestures; capability declarations are not authorization.

The teaching recorder consumes only canonical current snapshots and copied structural
event evidence. Never read event.text or source text/contentDescription for teaching.
Keep literal input, screen labels and sibling labels out of traces; use structural
projections of observed signatures. No historical/partial snapshot may authorize a
demonstrated action. Preserve bounded coalescing, exact session binding, immutable
trace copies, and ambiguity/unknown-direction diagnostics. F6 requires recorder device
validation; snapshot counts do not prove F3, F8, B1 or Samsung T1–T14.
