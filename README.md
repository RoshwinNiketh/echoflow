# EchoFlow

Samsung PRISM Theme 3 — teachable voice automation for Android.
Kotlin prototype with explicitly activated, package-scoped accessibility snapshots.
An explicit memory-only teaching recorder is available for developer validation.
Replay, credential enforcement, persistence and real AI behavior are not implemented.

## Build

Use JDK 17 or 21, Android SDK Platform 35 and Build Tools 35.0.0. Set `ANDROID_HOME`
or create an ignored `local.properties` with `sdk.dir=<your SDK path>`.

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

On Windows use `gradlew.bat`. Output: `app/build/outputs/apk/debug/app-debug.apk`.
The initial build needs network access for pinned Gradle/Maven dependencies. No API key
is needed. Never put secrets in source, resources, BuildConfig, or committed properties.

## Physical-device observation

1. Build and install the debug APK: `adb -s DEVICE_SERIAL install -r app/build/outputs/apk/debug/app-debug.apk`.
2. Open EchoFlow → **Open accessibility settings** → enable **EchoFlow**.
3. Android 13+ may block accessibility for sideloaded APKs. If required, open Android
   Settings → Apps → EchoFlow → app info overflow menu → **Allow restricted settings**,
   then enable the service. See [Android guidance](https://support.google.com/android/answer/12623953?hl=en).
4. Return to EchoFlow, enter one exact target package, and tap **Start observation session**.
5. Switch to that app and navigate harmless screens. Return to EchoFlow to inspect
   metrics and the candidate signature fingerprint; no raw labels are displayed.
6. Tap **Stop observation and clear snapshots** when done. This clears transient state.

Observation is IDLE after process restart. Foreign-package contents are never captured;
their events publish sanitized context transitions and mark prior target data historical.
Passwords identified by flag/input type are omitted, but ordinary private text remains
locally in memory while active. No raw tree persistence, Logcat dumps or network exists.
There are no taps, gestures or other UI actions. No full automation is available.
Do not enter credentials, OTPs or sensitive data for evaluation.

Follow the [exact repeated-device protocol and app comparison template](docs/TARGET_APP_EVALUATION.md).
The project owner reports initial snapshot samples from YouTube, Chrome, Zomato and
Amazon. Selector stability and recording fidelity still need validation. See [project status](docs/PROJECT_STATUS.md),
[architecture](docs/ARCHITECTURE.md), [schemas](docs/FLOW_SCHEMA.md), and
[test matrix](docs/TEST_MATRIX.md). All T1–T14 are NOT TESTED.

## Teaching recorder validation (F6: NOT TESTED)

1. Enable the service and start observation for one exact target package as above.
2. While in EchoFlow press **START TEACHING RECORDING**. It waits for a target snapshot.
3. Switch to the target and allow the screen to settle before demonstrating a harmless
   tap, ordinary non-sensitive text edit and scroll. Never enter credentials or personal data.
4. Return to EchoFlow and press **STOP TEACHING RECORDING**. Inspect recorder state,
   trace ID, logical action count, structural target metadata and before/after presence.
   Text bursts should be grouped; scrolling is explicitly SCROLL_UNKNOWN, not replayable.
5. Compare the safe summary against the demonstrated actions. Record omissions and
   diagnostics, including missing/ambiguous targets and absent after states. Do not dump
   traces or UI text to logs/files. Repeat to evaluate coalescing on the actual app.
6. Start teaching again to verify old actions are replaced. Stop/restart observation to
   verify the old recording cannot append; a new teaching Start is required.

Traces remain only in memory; process death loses them. Stop observation clears raw
snapshots and finalizes teaching, but the structural completed trace remains reviewable
until a new teaching Start or process death. This is not the final PRISM teaching UX.
