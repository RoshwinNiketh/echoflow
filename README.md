# EchoFlow

Samsung PRISM Theme 3 — teachable voice automation for Android.
Minimal Kotlin bootstrap; recording, replay, and real AI behavior are not implemented.

## Build

Use JDK 17 or 21, Android SDK Platform 35 and Build Tools 35.0.0. Set `ANDROID_HOME`
or create an ignored `local.properties` with `sdk.dir=<your SDK path>`.

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

On Windows use `gradlew.bat`. Output: `app/build/outputs/apk/debug/app-debug.apk`.
The initial build needs network access for pinned Gradle/Maven dependencies. No API key
is needed. Never put secrets in source, resources, BuildConfig, or committed properties.

First milestone: demonstrate useful, stable accessibility-node information from a real
third-party app on a physical Android device. See [project status](docs/PROJECT_STATUS.md),
[architecture](docs/ARCHITECTURE.md), [schemas](docs/FLOW_SCHEMA.md), and
[test matrix](docs/TEST_MATRIX.md). All T1–T14 are NOT TESTED.
