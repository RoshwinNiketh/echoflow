# Current limitations and optional Firebase setup

The implementation compiles and has JVM coverage; physical overlay/IME/replay safety
has not been validated. T1–T14 and B1–B3 remain NOT TESTED. Owner-reported snapshot
samples establish only initial feasibility, not selectors, recording or automation.

- The deterministic compiler supports deterministic containment/after-state resolution
  and explicit human target confirmation for verified overlapping touches. It refuses
  missing durable criteria, incomplete effects or interrupted evidence. It emits safe input slots and evidenced
  selection goals, not a full commerce/task semantic interpretation. Shared resource
  IDs may not distinguish screens or terminal boundaries; validation remains essential.
- Repeated-control scoping uses observed immediate parent/container and single safe
  sibling anchors. Direct/nested homogeneous collection cards support first-result
  ordinal derivation. Heterogeneous cards, resource-free containers, ad classification
  and reading-order stability still need review/device evidence. Unproven collection
  selections retain explicit confirmation requirements rather than guessed ordinals.
- Same-app replay inserts synthesized parameters before an observed compatible step,
  within a unique observed resource scope. Count +/- regions and saved destination
  groups expose optional slots without demonstrating their changes. Missing groups,
  hidden options or unrecognized destination semantics ask; no navigation is fabricated.
  Only exact unique demonstrated input values propagate into later selectors/anchors;
  substring/entity interpretation and multiple equal demonstrated values remain limited.
- The isolated cross-app runtime supports unique editable input, visible exact
  selected options/destinations/entities and one unambiguous +/- numeric region. Count
  values are 1–20, at most 20 actions, 30 seconds globally. Unsupported navigation,
  off-screen rows, extra prerequisites and unknown values ask instead of guessing.
  Source insertion metadata is ignored in cross-app mode. Broader bonus planning remains deferred.
- Gemini cross-app destination transfer (DESTINATION_OPENED) applies only to flows taught
  as exactly one reviewed tap ending in ordinary completion; multi-step and handoff flows
  gain no transferable goal, and flows saved before this goal existed must be re-taught.
  The target app is named only via a whole launcher label in the command. One grounding
  call per run receives at most 40 sanitized clickable candidates (integer ID, safe label,
  resource name, class, selected state); the proposal is re-validated, reacquired on a
  fresh snapshot, SafetyGate-checked and executed once by the existing executor, then
  verified by TeachingEffectVerifier within 5 s. Destinations whose tab does not expose a
  selected/state change or a verifiable navigation transition end ASKED_USER, not success.
  Missing Firebase configuration yields AI unavailable. Not yet physically tested.
- Changed screens can skip verified satisfied steps or ask specifically. Autonomous
  popup dismissal, scroll-search and mid-run continuation/resume remain deferred.
- Teaching interception suspends completely during IME visibility. A target tap while
  typing is not independently intercepted. IME submission inference is conservative and
  unvalidated. Horizontal swipes abort; scroll replay requires platform scroll support.
- Magnification, unsupported displays, multitouch and unsafe system-edge gestures are
  rejected. Overlay arming, view removal ordering, keyboard and window-policy behavior
  need actual Android-device evidence. An in-flight accepted gesture may finish after
  cancellation; subsequent dispatch and stale callbacks remain disallowed.
- Capture budgets are cooperative: one Android IPC call cannot be preempted. Snapshots
  are not atomic. Custom views can mislabel sensitive data; generic semantics cannot
  guarantee credential classification on every screen. Unknown/partial/unreadable state
  fails closed, and no real credentials should be used in initial validation.
- Raw snapshots/evidence have memory-only lifetimes. JVM Strings are not securely erased.
  No screenshot capture, bitmap transport or persistence implementation exists. Visual
  fallback is an eligibility policy only, with no coordinate execution model.
- Initial intent clarification preserves partial values. Mid-run questions end the
  segment; restore the target state and rerun. Process restart restores flows/reports,
  never automation. UI localization and a full flow editor are not implemented.

## Optional Firebase cloud intent matching

The adapter compiles against Firebase BoM 33.16.0 / firebase-ai 16.2.0, pinned for the
existing Kotlin 2.1.20 / SDK 35 toolchain. Kotlin coroutines 1.10.1 provide bounded
cancellable matching. No experimental hybrid/on-device Firebase feature is used.

1. Follow the official [Firebase AI Logic Android setup](https://firebase.google.com/docs/ai-logic/get-started?platform=android).
   Register Android application `com.echoflow` in your own project, enable Firebase AI
   Logic with the Gemini Developer API backend and provision its APIs in the console.
2. Download your project's config to the ignored `app/google-services.json`. Do not
   commit it. No Gemini key belongs in source, resources or BuildConfig. The Google
   Services plugin is applied only when this local file exists.
3. Configure Firebase App Check appropriate to your build/distribution in the Firebase
   project before relying on cloud calls. This pass does not install an App Check
   provider; enforced projects may return AI unavailable until that integration exists.
4. Confirm model availability for your project. `GeminiAiProvider.MODEL` centralizes
   the model (`gemini-3.8-flash`); a unavailable model produces an explicit error outcome.
5. Rebuild, then test only synthetic non-sensitive commands with reviewed learned flows.
   Matching uses [JSON/schema output](https://firebase.google.com/docs/ai-logic/generate-structured-output?platform=android),
   strict decoding and local semantic validation. Network deadline: 15 seconds.

No-config build/test/lint succeeds and exact matching requires no model call. Configured
runtime networking, App Check, semantic matching quality and billing are unvalidated.
Synthesis enrichment and AI tree grounding explicitly remain UNAVAILABLE/UNRESOLVED.
The pinned plugin/BoM versions yield two lint dependency-update warnings; no lint errors.
