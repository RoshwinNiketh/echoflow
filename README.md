# EchoFlow

Samsung PRISM Theme 3: teachable voice automation for Android. One Kotlin Android
module with platform views, canonical package-scoped accessibility snapshots, physical
teaching relay, reviewed Flow v3 storage, deterministic replay, push-to-talk and a
limited semantic goal runtime. This implementation is **not physically validated**.
Samsung T1–T14 and bonuses B1–B3 remain NOT TESTED.

## Build

Use JDK 17 or 21, Android SDK 35 and the checked-in wrapper:

```powershell
gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
```

No Firebase configuration is required for compilation or deterministic modes. APK:
`app/build/outputs/apk/debug/app-debug.apk`. Never commit local configuration/secrets.
Restricted environments may need an ignored workspace GRADLE_USER_HOME and
ANDROID_USER_HOME and `-Pkotlin.compiler.execution.strategy=in-process`.

## Use and validate on a device

1. Install the APK on an explicitly chosen physical device. Enable EchoFlow in Android
   accessibility settings (allow restricted settings for a trusted sideloaded build if required).
2. Type a harmless command, or grant microphone permission and use push-to-talk.
   Check the transcript; voice recognition never starts an action by itself.
3. Tap Teach and explicitly select a launcher app. Demonstrate a tap, long press,
   ordinary input or vertical swipe. Only the exact selected package is intercepted.
4. The overlay disappears before forwarding each physical gesture and waits for a
   changed complete target snapshot. The keyboard is never covered; interception is
   suspended while the IME is visible. Let text settle for at least 600 ms.
5. Stop at a harmless completion screen or a payment/authentication boundary. Return
   to EchoFlow, Stop Teaching, choose terminal type, and inspect command, app, values,
   actions and goals. Confirm any overlapping semantic target in the review dialog,
   then save or discard. Unverified or unrepresentable evidence cannot be saved.
6. Repeat the exact command with Run. Actions require fresh complete state, current
   node reacquisition and SafetyGate. Cancel at any time. A learned boundary stops
   dispatch; unrelated authentication is reported as a pause, not successful completion.
7. Inspect Last run. Restart EchoFlow to verify flow/report retention and IDLE automation.
   Long-press a learned flow to delete it.
8. Try semantic transfer only with an explicitly selected destination. This limited
   runtime asks whenever navigation, prerequisites or verification are unsupported.
   It never substitutes source-app selectors into the destination.

Do not enter real credentials, OTPs, card details or personal data for this validation.
Record device/OS, app/version, commit, date, repetitions and redacted observations;
see [device protocol](docs/TARGET_APP_EVALUATION.md) and [test matrix](docs/TEST_MATRIX.md).
Compilation and JVM tests do not prove service, overlay, keyboard, gesture or replay behavior.

## Optional Firebase

[Firebase setup and limitations](docs/KNOWN_LIMITATIONS.md) describe the optional cloud
intent adapter. An ignored `app/google-services.json` conditionally enables the Google
Services plugin. Without it the adapter explicitly reports AI unavailable. Exact
commands do not require an AI call. Synthesis enrichment and AI UI grounding remain
unavailable. Verified overlapping demonstrations support explicit target review.

Same-app replay keeps the learned navigation route. Exact demonstrated input values
bind later entity criteria/anchors. Repeated homogeneous result cards can produce a
scoped first-result selector. Observed count and saved-destination groups can produce
optional goals with explicit insertion points; hidden or ambiguous controls require
user help. See [critical pre-device review](docs/PRE_DEVICE_REVIEW.md) for coverage and limits.

See [architecture](docs/ARCHITECTURE.md), [Flow v3](docs/FLOW_SCHEMA.md),
[current status](docs/PROJECT_STATUS.md) and [implementation report](docs/IMPLEMENTATION_REPORT.md).
