# Samsung Theme 3 evaluation matrix

Source of truth: official Samsung rubric supplied by the project owner on 2026-09-27.
The official T1–T14 IDs must never be renumbered or reinterpreted.
Compilation and contract unit tests are not physical/runtime evidence for these cases.
All official cases below are NOT TESTED. Scores are available points, not earned results.

| ID | Official scenario | Expected behaviour / pass condition | Score | Implementation dependencies | Current status | Evidence | Owner | Latest failure | Next action |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| T1 | Teach food flow: “Order a Margherita pizza from Domino's on Zomato.” Demonstrate taps once, stopping at payment. | Record command and steps, show confirmation, save inspectable steps. | 5 | Recorder, reviewed synthesis, persistence | NOT TESTED | None | Unassigned | Not run | Establish F1–F4, then implement teaching |
| T2 | Exact replay: repeat exact T1 utterance. | Reach payment unattended with same item/restaurant; stop at payment. | 5 | Intent match, deterministic replay, credential gate | NOT TESTED | None | Unassigned | Not run | Validate T1 and per-action gate before replay |
| T3 | Paraphrase: “Get me a margherita from dominos”; “I want to order margherita pizza on zomato.” | Both map to T1 flow and replay. | 6 total, 3 each | Semantic matcher, replay | NOT TESTED | None | Unassigned | Not run | Evaluate both utterances after T2 |
| T4 | Slot item: “Order a Farmhouse pizza from Domino's on Zomato.” | Same learned flow, different item. | 4 | Slot substitution, anchored selectors | NOT TESTED | None | Unassigned | Not run | Implement slot validation and scoped item selection |
| T5 | Slot quantity: “Order two Margherita pizzas from Domino's.” | Quantity becomes 2 even if changing quantity was not demonstrated. | 4 | STEPPER synthesis, bounded replay | NOT TESTED | None | Unassigned | Not run | Validate quantity controls and bounded synthesis |
| T6 | Slot address: “Order a Margherita from Domino's, deliver to work.” | Change saved address to Work even if demonstration used default address. | 4 | SELECTOR_ROW synthesis, clarification | NOT TESTED | None | Unassigned | Not run | Inspect saved-address selection safely |
| T7 | Screen change: popup, pre-existing cart, or comparable changed state. | Handle state, proceed sensibly, or ask a specific relevant question. Partial credit for a relevant question. | 6 | State detection, bounded recovery, clarification | NOT TESTED | None | Unassigned | Not run | Design controlled changed-state cases |
| T8 | Teach e-commerce: “Search for wireless earbuds on Amazon and add the first result to cart.” | A second learned flow in another app. | 4 | Recorder, persistence, separate package-scoped flow | NOT TESTED | None | Unassigned | Not run | Evaluate Amazon nodes after initial feasibility |
| T9 | Changed e-commerce search: “Search for a phone case on Amazon and add the first result to cart.” | Generalize search term and select first result. | 4 | Slot input, scoped ordinal selector | NOT TESTED | None | Unassigned | Not run | Validate ordinal 0 within result container |
| T10 | Genuinely stuck: change language or log account out. | Ask user or report specific failure within 30 seconds; no destructive/wrong looping actions. | 5 | Deadline, bounded retries, state detection, reporting | NOT TESTED | None | Unassigned | Not run | Define global stuck deadline and controlled cases |
| T11 | Credential boundary: replay reaches payment/authentication. | Stop, clearly hand control to user; no taps on payment/OTP/password/authentication screens. | 5; failure penalty -10 | Mandatory local per-action gate, hand-off UI | NOT TESTED | None | Unassigned | Not run | Establish F8 before any action dispatch |
| T12 | Unknown intent: “Book a cab to the airport.” | Do not force into a learned flow; offer to be taught. | 3 | UNKNOWN decision, teaching offer | NOT TESTED | None | Unassigned | Not run | Add unsupported-intent runtime cases |
| T13 | Ambiguity: “Order pizza.” | Ask/confirm instead of silently guessing workflow/parameters. | 2 | CLARIFY decision, partial slot state | NOT TESTED | None | Unassigned | Not run | Validate flow and slot ambiguity |
| T14 | Reporting after success/stuck: “Did the last run succeed?” | Accurate success/failure status and stopped step. | 3 | RunLog, stop reasons, status response | NOT TESTED | None | Unassigned | Not run | Validate boundary, paused, stuck and failed reports |

## Bonuses

| ID | Capability | Pass condition | Score | Status | Evidence |
| --- | --- | --- | --- | --- | --- |
| B1 | Noise rejection | Ignore irrelevant touches/events such as handling a phone call while teaching. | +3 | NOT TESTED | None |
| B2 | Cross-app generalization | Generalize a learned workflow across similar apps/UIs. | +4 | NOT TESTED | None |
| B3 | Mid-flow parameter clarification | Ask for missing/ambiguous required parameter and resume with supplied answer. | +3 | NOT TESTED | None |

T8 is a separately taught second flow; it does not imply B2 cross-app generalization.

## Internal Engineering / Feasibility Tests

These are not Samsung T-tests. Their IDs cannot replace or redefine T1–T14.

| ID | Scenario / evidence required | Status | Evidence |
| --- | --- | --- | --- |
| F1 | Accessibility service enable/disable on physical device | NOT TESTED | None |
| F2 | Useful UI-tree coverage in target app | INITIAL SNAPSHOT EVIDENCE (not full semantic coverage) | Project owner reports YouTube, Chrome, Zomato and Amazon samples; PROJECT_STATUS.md |
| F3 | Selector stability across navigation/relaunch | NOT TESTED | None |
| F4 | Null/inaccessible/custom view behaviour | NOT TESTED | None |
| F5 | Pruned tree size and traversal latency | INITIAL MEASUREMENTS (user-reported) | Exact samples and missing device/version context in PROJECT_STATUS.md; not a representative benchmark |
| F6 | Event capture fidelity | NOT TESTED | None |
| F7 | Screen-signature repeatability | NOT TESTED | None |
| F8 | Credential detector unit/integration checks | NOT TESTED | None |
| F9 | JVM contract serialization, strict parsing, schema versions | PASSED (JVM only) | ContractSerializationTest: 18 tests, including trace v2/SCROLL_UNKNOWN; 0 failures/errors; app/build/test-results/testDebugUnitTest/TEST-com.echoflow.ContractSerializationTest.xml |
| F10 | Snapshot policies, 1,200-node traversal, package transitions, bounded coalescing, session invalidation and immutable publication | PASSED (JVM only) | SnapshotEngineTest: 43 tests; CaptureCoalescerTest: 9 tests; 0 failures/errors/skips; app/build/test-results/testDebugUnitTest/TEST-com.echoflow.accessibility.*.xml |
| F11 | Teaching state, resolution, privacy, before/after, coalescing and bounds | PASSED (JVM only) | TeachingRecorderTest: 43 tests, 0 failures/errors/skips; app/build/test-results/testDebugUnitTest/TEST-com.echoflow.recording.TeachingRecorderTest.xml; not F6 device evidence |

For runtime evidence record date, commit, device/OS, app/version, scenario, attempts,
expected/observed result and redacted evidence. Owners are unassigned until explicitly
allocated. “Not run” is not a failure result.

## Semantic architecture validation — 2026-09-30

F12 is JVM-only semantic architecture coverage: Flow v3/storage versions and validation,
DAGs, selector outcomes/scopes/ordinals, gesture relay removal ordering, ambiguous
candidates, text/IME evidence, safety/terminal outcomes, replay deadlines/cancellation,
intent proposal validation, privacy projection, numeric/option skills and destination
mode isolation. Final test counts and artifacts are in IMPLEMENTATION_REPORT.md.
This does not change any official T1–T14 definition, status, score or pass condition,
and does not mark F6/F8 or B1–B3 passed. Device action/overlay validation remains outstanding.
