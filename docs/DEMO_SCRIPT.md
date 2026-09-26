# Demo script

## Observation demo (implemented; not yet device-tested)

1. Build with `./gradlew :app:assembleDebug` and install the debug APK on a consenting
   physical device using `adb install -r app/build/outputs/apk/debug/app-debug.apk`.
2. Launch EchoFlow. Show the observation/privacy notice and IDLE state.
3. Open accessibility settings; explain screen-content access and manually enable
   EchoFlow only for evaluation. Enablement alone does not activate capture.
4. Show Flow/Slot/Step, AiProvider, and the explicit JSON outcome schemas in source.
5. Enter an exact target package and start observation. Navigate harmless screens in
   that app, then return to EchoFlow to inspect counts, timing and candidate fingerprint.
6. Optionally follow the teaching-recorder protocol in README.md; recording is structural
   and memory-only. Stop teaching and observation, verify snapshots clear, and disable
   the service. AI, credential enforcement and replay are not implemented.

## Follow-up evidence (recording fidelity not yet collected)

Use the implemented bounded inspector with several candidate apps and a physical
device. Follow TARGET_APP_EVALUATION.md for five repetitions and relaunch measurements.
Compare metrics/fingerprints; deeper semantic evidence still needs careful local review.
Initial user-reported snapshot samples are in PROJECT_STATUS.md; they are not recorder
or selector validation. Teaching summaries must be compared against actual actions.
Present redacted evidence and measured coverage/stability; update test statuses only
for cases actually executed. Do not claim an end-to-end automation demo yet.
