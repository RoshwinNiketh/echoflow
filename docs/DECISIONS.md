# Decisions

| Decision | Reason |
| --- | --- |
| One app module with concern-based packages | Minimal architecture with explicit ownership |
| Platform Activity/widgets | Avoid UI frameworks for a bootstrap screen |
| minSdk 26; compile/target 35; JVM bytecode 17 | Explicit baseline and reproducible toolchain |
| AGP 8.9.2, Gradle 8.11.1, Kotlin 2.1.20, serialization 1.8.1 | Pinned compatible versions |
| Serializable sealed AI outcomes | Explicit uncertainty; no prose-as-control protocol |
| AiProvider with a Gemini-only stub adapter | Vendor replacement without domain changes |
| No real AI call or INTERNET permission | No networking required for the first milestone |
| Service shell before recorder/replay | Validate external UI accessibility first |
| No storage or raw screen logging | Decide consent/redaction/retention before capture |
| Snapshot-local IDs and screen-anchor descriptors | Avoid promising persistent node identity |

Toolchain references: [AGP 8.9 compatibility](https://developer.android.com/build/releases/agp-8-9-0-release-notes)
and [serialization releases](https://github.com/Kotlin/kotlinx.serialization/releases).

## Open questions

1. Which physical Samsung/Android device, OS version, third-party app and harmless task?
2. How should container reading order and ad/result classification be validated in target apps?
3. Which node fields remain stable and sufficiently unique on that target?
4. What consent, redaction, storage retention, and AI data-transfer policy is acceptable?
5. After feasibility, which Gemini model/backend and credential provisioning approach?

These questions do not block the bootstrap; they do affect subsequent milestones.

## Contract correction — 2026-09-27

- The supplied Samsung T1–T14 rubric is canonical. Internal feasibility uses F IDs;
  T8 is a second taught flow, distinct from B2 cross-app generalization.
- Flow v2 distinguishes demonstrated substitution (boundStepIds, SLOT_BOUND) from
  undemonstrated synthesis (STEPPER/SELECTOR_ROW, SYNTHESIZED). Purpose stays StepRole.
- Scoped criteria, anchors and zero-based ordinals model T4/T9 without durable node IDs.
- MatchIntentRequest consumes FlowSummary, excluding UI metadata and demonstrated values.
- Clarification preserves partial slots; RunContinuation identifies the next step.
  Continuation is a schema only; answer merging and safe resume remain future work.
- AI outputs are typed untrusted proposals, never direct execution commands.
- Local credential safety is mandatory before every action, separate from optional
  user confirmation. Reaching the credential boundary is successful hand-off.
- RunLog v2 separates run outcome, step state, stop reason and stopped step. COMPLETED
  covers ordinary non-boundary success; ASKED_USER ends a resumable segment.
- Accessibility declares future gesture capability; real actions still require active
  package/state scope, bounded traversal/loops and fail-closed credential checks.
- Deterministic UI resolution precedes AI fallback. No feature implementation was added.
- Flow/RunLog v1 import requires explicit migration/review or rejection. No stored
  production data or persistence implementation exists, so no speculative migrator.
- Plain JUnit 4 contract tests are the only new test dependency.

Remaining decisions: synthesis limits and insertion points, credential detector evidence,
resumption lifecycle/persistence policy, and precise reading-order/anchor rules.
