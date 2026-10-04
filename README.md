# EchoFlow

**Teachable Voice Automation Agentic AI for Android** — built for the Samsung PRISM Generative AI Hackathon.

A teachable, privacy-aware Android voice automation agent that combines on-device visual perception with Gemini reasoning and deterministic local execution.

## Problem

Traditional Android automation is brittle:

- Hard-coded coordinates and selectors break when interfaces change.
- Accessibility trees can be incomplete in modern Compose and React Native apps.
- Repeated controls, such as multiple **ADD** buttons, are ambiguous without context.
- Conventional assistants struggle to learn and reliably execute multi-step UI tasks.

## Solution

EchoFlow connects a user goal to a locally verified UI action:

**Voice/User Goal → RAM-only Android screenshot → on-device ML Kit OCR → Visual UI Graph → Spatial UI Graph → privacy-filtered text/ID projection → Gemini → structured `CLICK(elementId)` → local bbox-center AccessibilityService gesture → fresh perception.**

Gemini selects semantic element IDs; Android execution remains local. Screenshots never go to Gemini, and coordinates and bounding boxes remain on the device. User-selectable Protected Apps block capture, and platform-secure windows remain blocked.

The bounded multi-step loop is implemented as an experimental integration; its complete physical execution is not yet validated.

## V1 + V2

**V1** provides semantic/accessibility-selector automation and the teach/replay foundation: demonstrations, reusable workflows, local target resolution and effect verification.

**V2** adds visual-semantic reasoning for screens where accessibility semantics are incomplete or ambiguous. OCR and spatial context complement the existing foundation rather than replacing it.

## Key Technical Innovations

- Narrated, teachable automation direction built on a demonstration/replay foundation.
- OCR-derived visual elements organized into a spatial UI graph.
- Spatial grouping that distinguishes duplicate controls by their surrounding context.
- LLM-selected element IDs instead of model-generated screen coordinates.
- Deterministic local execution with current-target safety checks.
- Fresh-perception and bounded state-machine design after UI transitions.
- User-selectable Protected Apps privacy model.
- Separate review evidence and actionable evidence: a completed graph can remain reviewable without authorizing execution.

## Architecture

```mermaid
flowchart LR
    A[User Goal / Voice] --> B[Android Screen]
    B --> C[RAM-only Screenshot]
    C --> D[On-device ML Kit OCR]
    D --> E[Visual UI Graph]
    E --> F[Spatial UI Graph]
    F --> G[Privacy-filtered Text / IDs]
    G --> H[Gemini]
    H --> I[Structured CLICK elementId]
    I --> J[Local Accessibility Gesture]
    J --> K[Fresh Perception]
    K --> F
    E --> L[Local Bounding Boxes]
    L --> J
```

Only the filtered text/ID projection crosses the Gemini boundary. Images, screenshots, bounding boxes and coordinates do not. The cycle depicts the intended bounded-agent flow, not a claim of complete physical validation.

## Current Physical Validation

User-reported physical evidence on Zomato, including its McDonald's menu, establishes:

- Android screenshot acquisition and display/window geometry handling on Android 16 / SDK 36.
- Successful ML Kit OCR, Visual UI Graph and Spatial UI Graph construction.
- Separation of duplicate **ADD** controls in the captured graph.
- Real graph → Gemini planning: Gemini selected the correct **ADD** for **McAloo Tikki Burger Combo** in an earlier build.
- The local bbox-center AccessibilityService CLICK opened the customization UI.
- Separate capture, OCR and spatial graph construction for the customization popup.
- Local review retention after returning to EchoFlow.
- Bounded-agent arming, target acquisition and fresh perception.

Protected Apps infrastructure is implemented; this does not imply exhaustive physical coverage of every privacy refusal.

**Current integration limitation:** the latest reported bounded multi-step physical run stopped after successful perception at the post-capture privacy/actionability boundary with `PROJECTION_PRIVACY_BLOCKED`; `plannerCalls=0`. A subsequent metadata-incompleteness-only gate correction passed focused tests and a debug build, but has not yet been physically confirmed. The complete multi-step loop remains experimental.

## Privacy

- Screenshot pixels stay in RAM: no image files, cache writes, persistence or uploads.
- Gemini receives compact, privacy-filtered text and element IDs, never screenshots.
- Geometry, bounding boxes and execution coordinates remain local.
- Protected Apps block capture and planning.
- `FLAG_SECURE`, secure probes and platform screenshot refusals are respected.
- Positive password, OTP, authentication, payment and sensitive-content evidence continues to block planning; the existing OCR privacy/credential classifier remains active.
- Incomplete canonical metadata remains visible in diagnostics and does not, by itself, block planning for an unprotected app. This is a deadline policy change, not proof that unseen content is safe.
- Target/window/geometry, covering-window and freshness checks remain separate safety requirements.
- No notification-listener or `QUERY_ALL_PACKAGES` permission is required by the current app manifest.

## Tech Stack

- Kotlin, coroutines and kotlinx.serialization.
- Android SDK: minSdk 26, compile/target SDK 35; physical capture testing reported on Android 16 / SDK 36.
- Android AccessibilityService for snapshots, windows and local actions.
- On-device ML Kit Text Recognition.
- Firebase AI Logic with Gemini; current V2 model configuration: `gemini-3.5-flash-lite`.
- Firebase App Check debug-provider support for local debug builds.
- Gradle wrapper and JUnit unit testing.

## Testing

The project contains **1,000+ automated tests** covering teaching/replay, canonical snapshots, safety, capture geometry, privacy projections, structured planner output and V2 execution/state transitions.

Before the final privacy-gate correction, the full unit suite passed **1,052 tests**. After that correction, **8 focused deadline regressions** passed and `assembleDebug` succeeded; `git diff --check` was clean. The full suite and lint were not rerun for that final deadline change.

Automated tests are not physical evidence. Official Samsung T1–T14 and B1–B3 remain NOT TESTED until the prescribed evidence is recorded; JVM tests do not establish F1–F8 runtime success. See [the test matrix](docs/TEST_MATRIX.md).

## Demo / Use Cases

Example directions include food-ordering navigation, media/navigation flows, repetitive Android workflows, accessibility/personal assistance, and interfaces with unstable traditional selectors. The demonstrated V2 slice is menu perception → correct ADD selection → customization popup opening.

These examples do not claim autonomous purchasing, payment or fully validated multi-step completion.

## Current Limitations

- The latest physical bounded-agent run stopped at the post-capture privacy/actionability boundary; the subsequent correction awaits device retest.
- V2 `SCROLL` currently stops with `NEEDS_SCROLL` rather than executing scrolling.
- OCR quality depends on the rendered UI, text visibility and capture quality.
- Dynamic app states, changing layouts and incomplete accessibility semantics remain challenging.
- Gemini availability and quota can limit live reasoning.

## Roadmap

- Finish and physically validate the bounded multi-step loop.
- Extend narrated teaching and slot extraction.
- Explore UI-change repair with Gemini under local safety validation.
- Improve scroll handling.
- Develop confidence/evaluation benchmarks.
- Broaden application and device testing.

## Repository / Branch

The active hackathon implementation is on **`exp/visual-semantic-agent`**. Current validation statements include uncommitted working-tree changes; they should not be read as claims about every repository branch or a released build.

## Setup / Build

Use JDK 17 or 21 and the checked-in Gradle wrapper. Example Windows setup:

```powershell
$env:JAVA_HOME='C:\Users\<user>\.jdks\jbr-21'
.\gradlew.bat :app:testDebugUnitTest
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:lintDebug
```

Install the debug APK:

```powershell
$adb="$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb install -r ".\app\build\outputs\apk\debug\app-debug.apk"
& $adb shell am start -n com.echoflow/.MainActivity
```

Manually enable the EchoFlow Accessibility Service before automation. For fresh bounded-agent perception, enter a goal, choose **Run bounded agent**, select the exact target app and return to it through Recents within the displayed arming interval.

### Firebase setup

The project can build without local Firebase configuration; AI features then report unavailable instead of fabricating results. For Gemini features, provide your local Firebase Android configuration at `app/google-services.json`. It is ignored by Git.

Never commit Firebase configuration, App Check debug tokens, signing keys or other credentials. Local debug builds support the App Check debug provider; production attestation configuration requires separate validation.
