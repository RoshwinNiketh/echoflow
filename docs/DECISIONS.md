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

## Canonical snapshot engine — 2026-09-27

- Service alone owns platform access; one engine normalizes data for future consumers.
- Plain capture-scoped node port enables JVM walker tests without mocking Android.
- Synchronous depth-first traversal limits outstanding live handles to depth + 1;
  all acquired handles are closed even on mismatches, exceptions, limits and Stop.
- Exact package checks apply before root acquisition and to root/descendants. Cross-
  package subtrees are excluded. No package picker or QUERY_ALL_PACKAGES permission.
- Session UUID plus atomic publication prevents late results after Stop/restart.
  Repository holds latest result and last complete snapshot only; no disk/history.
- Corrected defaults: 2,000 nodes, depth 24, 500 ms cooperative deadline, 4,000 child
  fetches, 160 chars/field, 4 sibling labels, 32 action IDs. A 300 ms coalescer retains
  one trailing metadata request; window-state changes preempt it. No Android objects
  or blocking sleeps in the scheduler. Timing is provisional pending device evidence.
- Failures are typed and contain no exception messages. Partial captures retain useful
  branches and carry incomplete reasons. Completeness is not a safety certificate.
- Password-classified text/description is never read by the Android adapter; generic
  policies also redact fixtures before sibling context. This is not CredentialGate.
- Deterministic pruning and candidate signatures are generic; stability remains unproven.
- MainActivity displays controls and safe metrics/fingerprint only, no node samples.
- API 26–32 pooling is respected with recycle; API 33+ uses reference release only.
- No AI provider or unrelated flow contract changes; no UI actions, recorder, network,
  screenshots, persistence, speech or model execution. No instrumentation scaffolding.

Physical measurements must inform throttle/deadline tuning, possible worker isolation,
window-class consistency and any future minimized diagnostics/AI representation.

Foreign contents remain prohibited, but package transitions are retained as sanitized
safety state. A transition invalidates currentSnapshot and advances a context revision
so an older target capture cannot overwrite it. Historical data is not actionable.
Traversal budgets protect resources; pruning operates after bounded full collection,
not by making the walker stop at an artificially small node count.
