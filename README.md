# EchoFlow

**Teach your phone once. Ask it again later.**

EchoFlow is an Android voice automation prototype built for the **Samsung PRISM Generative AI Hackathon – Teachable Voice Automation** theme.

The idea is simple:

> Instead of programming an automation, you demonstrate it once.

You tell EchoFlow what you want to do, perform the task normally on your phone, and EchoFlow observes the interaction through Android's Accessibility framework. It then turns that demonstration into a reusable semantic workflow.

Later, you can say the same thing — or something similar — and EchoFlow attempts to perform the task again.

The important part is that EchoFlow is **not meant to replay raw screen coordinates**. It tries to understand what UI element was used, what changed after the action, and what the actual goal of the workflow was.

---

## Why we built this

Most mobile automation tools work well when the developer already knows the app, the UI structure, or the exact sequence of actions.

That becomes much harder when the user wants to teach the automation themselves.

A recording such as:

> Tap `(154, 2180)`

is fragile.

The next time the app opens:

- the layout may move,
- an advertisement may appear,
- the screen size may differ,
- the element may be lower in a list,
- or the app may expose a slightly different accessibility tree.

EchoFlow instead tries to save something closer to:

> Find the control representing **Shorts**, activate it, and verify that the screen actually changed.

That makes the automation more explainable and gives it a chance to recover when the interface changes.

---

# How EchoFlow works

A typical interaction looks like this:

```text
User command
    ↓
"Open Shorts on YouTube"
    ↓
Teach mode
    ↓
User performs the task once
    ↓
Accessibility snapshots + demonstrated actions
    ↓
Semantic flow compiler
    ↓
Reusable learned flow
    ↓
Saved locally

Later:
"Open Shorts on YouTube"
    ↓
Intent matching
    ↓
Load learned flow
    ↓
Fresh accessibility snapshot
    ↓
Resolve semantic target
    ↓
Safety check
    ↓
Execute action
    ↓
Verify the result

EchoFlow only considers an action successful after checking the resulting UI state.
What makes EchoFlow different
The project is built around a few design decisions that became increasingly important while testing on real Android apps.
Semantic replay instead of coordinate replay
EchoFlow stores selectors and semantic information about demonstrated controls rather than relying on absolute touch positions.
For example, the user may tap the Shorts tab during teaching. On replay, EchoFlow searches the current accessibility tree for the corresponding semantic target instead of tapping the old coordinate.
Verify after every action
A successful performAction() or dispatchGesture() does not necessarily mean the target app reacted.
EchoFlow therefore captures another accessibility state after execution and verifies that the expected effect occurred.
Fail closed
If EchoFlow cannot confidently resolve a target, it does not guess.
It can:
- ask the user,
- retain the step for confirmation during teaching,
- stop the run,
- or hand control back to the user.
This was especially important on apps whose accessibility trees change aggressively.
Human confirmation during teaching
Some applications visually respond to a demonstrated tap without exposing enough accessibility evidence for EchoFlow to prove the effect automatically.
In those cases, the teaching session can retain the action as:
NEEDS_USER_CONFIRMATION

During review, the teacher can explicitly confirm that the demonstrated action performed the intended operation.
This fallback exists only during teaching. Replay still requires automatic verification.
Architecture
EchoFlow separates a learned automation into multiple levels.
                     ┌─────────────────────┐
                     │   Voice / Text      │
                     │      Command        │
                     └──────────┬──────────┘
                                ↓
                     ┌─────────────────────┐
                     │    Intent Router    │
                     └──────────┬──────────┘
                                ↓
             ┌──────────────────┴──────────────────┐
             │                                     │
             ↓                                     ↓
      Teach new task                        Replay learned task
             │                                     │
             ↓                                     ↓
     Teaching Coordinator                   Replay Coordinator
             │                                     │
             ↓                                     ↓
   Accessibility snapshots            Fresh accessibility state
             │                                     │
             ↓                                     ↓
   Demonstrated actions                  Selector resolution
             │                                     │
             ↓                                     ↓
      Flow Compiler                       SafetyGate
             │                                     │
             ↓                                     ↓
 ┌──────────────────────────┐              Action Executor
 │ ConcreteFlow             │                     │
 │ TaskTemplate / GoalGraph │                     ↓
 │ Skills                   │              Effect verification
 └──────────────────────────┘                     │
             │                                     ↓
             └──────────────→ RunLog / Result ←───┘

ConcreteFlow
Represents the deterministic workflow for the application where the task was originally taught.
This is the preferred path for same-app replay.
TaskTemplate / GoalGraph
Represents what the user was trying to accomplish independently of a specific screen layout.
This gives EchoFlow a foundation for generalization and cross-app transfer.
Skill layer
Contains reusable semantic operations that can realize parts of a task using the current accessibility state.
Gemini semantic transfer
EchoFlow also contains an experimental Gemini-powered cross-app grounding layer.
The goal is not to let an LLM control the phone directly.
Instead, Gemini is used only where semantic reasoning is useful.
For example:
Teach:
"Open Shorts on YouTube"

Learned semantic goal:
DESTINATION_OPENED
demonstrated label: Shorts

Later:
"Open Reels on Instagram"

EchoFlow can recognize that the requested destination belongs to another application and attempt semantic transfer.
The process is:
Learned semantic goal
        ↓
Launch target application
        ↓
Capture current accessibility UI
        ↓
Build a bounded list of safe candidates
        ↓
Gemini chooses one candidate ID
        ↓
Validate candidate locally
        ↓
SafetyGate
        ↓
Execute through AccessibilityService
        ↓
Verify resulting state

Gemini never receives permission to execute Android actions directly.
It is not allowed to return arbitrary screen coordinates.
A simplified grounding request might contain:
Goal:
Open the demonstrated short-form video destination

Current candidates:
0: Home
1: Search
2: Create
3: Reels
4: Profile

Gemini may return:
{
  "decision": "MATCH",
  "candidateId": 3,
  "semanticRole": "SHORT_FORM_VIDEO_DESTINATION"
}

EchoFlow then validates candidate 3 against a fresh accessibility snapshot before any action is allowed.
Privacy and safety
Automation becomes dangerous very quickly if every screen is treated as equally safe.
EchoFlow therefore places a SafetyGate before automated actions.
Sensitive states such as:
- passwords,
- OTPs,
- authentication,
- payment controls,
- card information,
- login flows,
are treated specially.
The intended behavior is:
Automate until the sensitive boundary
        ↓
Stop
        ↓
"Your turn"

EchoFlow does not attempt to complete payment or authentication on behalf of the user.
Sensitive UI information is also excluded from Gemini grounding candidates.
Gemini receives a bounded, sanitized projection of the accessibility state rather than the raw UI tree.
Teaching transport
Teaching Android interactions turned out to be one of the hardest parts of the project.
Different applications behave very differently with Accessibility overlays and injected gestures.
EchoFlow currently supports several teaching paths:
Semantic ACTION_CLICK
        ↓
Gesture fallback
        ↓
Effect verification
        ↓
Direct physical retry when needed
        ↓
Teacher confirmation as a final teaching-only fallback

During a direct physical retry, EchoFlow temporarily removes its overlays and allows the user to interact directly with the target application.
No automated action is issued during that interval.
What we validated
The project has been tested both through automated tests and on a physical Android device.
YouTube
A complete vertical slice was physically validated:
Teach
→ tap Shorts
→ review
→ save
→ run same command
→ reopen YouTube
→ resolve Shorts
→ execute
→ verify
→ COMPLETED

This validated:
- physical teaching,
- AccessibilityService event capture,
- semantic selector compilation,
- flow persistence,
- replay,
- post-action verification,
- run logging.
Instagram
The same teaching/replay architecture was also validated with Instagram Reels.
This gave us confidence that the core engine is not tied to one application.
Zomato
Zomato became the main stress test.
The ordering flow exposed several difficult Android accessibility behaviours:
- transient missing accessibility roots,
- controls whose accessibility semantics changed between captures,
- interactions that visually succeeded but were difficult to attribute,
- multiple actionable ancestors,
- controls that did not expose stable selectors.
EchoFlow was able to navigate substantial portions of the ordering flow during testing, including reaching cart/payment states in some runs.
However, reliable end-to-end compilation and replay of the complete Zomato ordering flow was not achieved.
Rather than falling back to coordinate guessing, EchoFlow rejects traces that it cannot compile safely.
Example:
Cannot compile safely: selectors.

This is an intentional safety property, even though it remains an important limitation of the current prototype.
Gemini integration status
Firebase AI Logic and Gemini were integrated into the project for intent matching and semantic grounding.
The integration includes:
- structured model responses,
- bounded candidate IDs,
- Firebase App Check support,
- safe diagnostics,
- graceful AI-unavailable behaviour,
- deterministic replay when AI is not needed.
During final physical validation, Firebase initialization and App Check succeeded, but Gemini requests eventually encountered API quota exhaustion.
The application correctly stopped with:
QuotaExceededException

and did not authorize an unverified UI action.
Because of this, the complete live:
YouTube Shorts
→ Gemini semantic transfer
→ Instagram Reels

sequence could not be fully validated before submission.
The cross-app architecture and execution path are implemented, while final live grounding remains limited by external API quota during the tested session.
Current test status
At the latest checkpoint:
514 automated tests passing
Debug APK builds successfully
Release variant compiles
Android lint passes
git diff --check passes

The test suite includes coverage for:
- teaching state transitions,
- semantic selector resolution,
- accessibility snapshot limits,
- transient accessibility-root gaps,
- direct physical retry,
- human-confirmed teaching steps,
- SafetyGate behaviour,
- payment/authentication boundaries,
- replay verification,
- semantic GoalGraph generation,
- Gemini structured responses,
- invalid model output,
- unavailable AI,
- disappearing candidates,
- cross-app transfer,
- privacy filtering.
Automated tests are not treated as substitutes for physical T1–T14 validation.
Tech stack
Android / Kotlin
AccessibilityService
Android AccessibilityNodeInfo
Kotlin Coroutines
Firebase
Firebase AI Logic
Gemini
Structured JSON output
Gradle
JUnit

The project deliberately avoids app-specific SDK automation.
Target applications are controlled through the same Android accessibility interface available to the automation engine.
Project structure
The exact package structure may evolve, but the major modules are organized around:
teaching/
    TeachingCoordinator
    TeachingOverlay
    effect verification
    demonstration compilation

replay/
    ReplayCoordinator
    selector resolution
    postcondition verification

accessibility/
    snapshot capture
    target-window ownership
    node reacquisition

semantic/
    GoalGraph
    SemanticCoordinator
    SkillLibrary

ai/
    AiProvider
    GeminiAiProvider
    semantic grounding
    AI diagnostics

safety/
    SafetyGate

persistence/
    learned flows
    run logs

Building the project
EchoFlow currently expects JDK 17 or 21.
Our development environment uses:
JDK 21

Example on Windows:
$env:JAVA_HOME='C:\Users\<user>\.jdks\jbr-21'

.\gradlew.bat :app:testDebugUnitTest
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:lintDebug

Install the debug APK:
$adb="$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"

& $adb install -r ".\app\build\outputs\apk\debug\app-debug.apk"
& $adb shell am start -n com.echoflow/.MainActivity

The user must manually enable the EchoFlow Accessibility Service before automation can run.
Firebase setup
The project can build without local Firebase configuration.
For Gemini features, place your Firebase Android configuration at:
app/google-services.json

This file is intentionally ignored by Git.
Do not commit Firebase configuration files, App Check debug tokens, or other local credentials.
For local debug builds, EchoFlow supports Firebase App Check's debug provider.
Production builds should use an appropriate production App Check provider such as Play Integrity.
Known limitations
EchoFlow is still a prototype.
The largest remaining challenges are:
- accessibility trees that change significantly between states,
- applications with incomplete or unusual accessibility semantics,
- reliably compiling selectors for highly dynamic interfaces,
- multi-step cross-app task transfer,
- improving semantic goal abstraction beyond simple destination actions,
- robust recovery when apps insert unexpected dialogs or content,
- additional physical validation across more applications and devices,
- Gemini API availability and quota during semantic transfer.
The project currently favors refusing an uncertain action over forcing automation to continue.
What's next
The next version of EchoFlow would focus on making the semantic layer more general rather than adding more hard-coded application behaviour.
The main directions are:
- richer GoalGraph generation,
- multi-step cross-app transfer,
- better reusable Skill synthesis,
- stronger UI-state equivalence detection,
- multimodal fallback for interfaces with poor accessibility metadata,
- more robust clarification when multiple controls satisfy the same semantic goal,
- broader physical testing,
- production Firebase App Check,
- improved model fallback and quota handling.
The long-term goal is simple:
A user should be able to show their phone how to do something once, and have the phone understand enough of the task to do it again safely.

Hackathon note
EchoFlow was built under a tight hackathon schedule and tested continuously against real Android applications.
Not every target behaved the way we expected.
That became one of the most useful parts of the project.
YouTube and Instagram showed that semantic teaching and replay can work end-to-end. Zomato exposed how difficult general-purpose Android automation becomes when accessibility metadata is incomplete or unstable. Gemini integration showed how a learned task can potentially transfer between applications without giving an LLM unrestricted control of the device.
The resulting prototype is not a finished automation assistant.
It is a working exploration of what safe, teachable and semantic Android automation can look like.