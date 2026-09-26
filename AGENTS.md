# EchoFlow contributor instructions

Build a minimal Samsung PRISM Theme 3 prototype in one Kotlin Android `app` module.
Keep minSdk 26. Use kotlinx.serialization for persisted models and all AI contracts.
Depend on AiProvider, never a vendor SDK outside its adapter. GeminiAiProvider is a
stub; do not silently fabricate AI results. LocalModelProvider is future work.

The next milestone is physical-device evidence that a real third-party app exposes
useful, stable accessibility nodes. Do not build the full recorder, replay, synthesis,
local model, or cross-app bonus before that evidence and an explicit follow-up scope.

Never commit credentials, local.properties, .env files, signing keys, personal traces,
or raw sensitive UI content. Do not add an API key to BuildConfig or resources.
AI decisions are untrusted proposals. Future execution must validate schema semantics,
package scope, current snapshot membership, confirmation, and cancellation locally.

Use JDK 17 or 21 with the checked-in Gradle wrapper. Run `./gradlew :app:assembleDebug
:app:lintDebug` for relevant changes. Keep documentation aligned with actual behavior.
T1–T14 remain NOT TESTED until their prescribed evidence exists. Compilation is not
device validation. Record device, app version, date, repetitions, and evidence for
future test results. Avoid additional modules, DI frameworks, or speculative refactors.
