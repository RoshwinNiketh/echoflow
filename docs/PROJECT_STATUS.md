# Project status — 2026-09-30

Branch: feat/semantic-flow-engine. Starting commit/main:
a17252cf177bef2461f0def5b984a9adf30d50cd. Implementation changes remain uncommitted.

Implemented: Flow v3 and graph validation, strict transactional storage, local SafetyGate,
current service action port, deterministic same-app replay, redacted run reports,
physical overlay relay/evidence/compiler/review, ordinary text debounce and constrained
IME inference, push-to-talk/text input, exact/UNKNOWN/initial CLARIFY routing, optional
Firebase structured intent matching, privacy projection, and a limited goal/skill runtime.

Critical review added target confirmation, later input binding, homogeneous first-result
derivation and observed count/destination insertion in normal concrete replay. See
PRE_DEVICE_REVIEW.md for fresh test/build evidence and main-rubric assessments.

Not complete: broad semantic teaching enrichment, heterogeneous result/ad classification,
AI UI grounding, full cross-app navigation/prerequisite planning, hidden/ambiguous
quantity/address navigation, screenshot capture, App Check
provider integration and mid-run clarification continuation. These paths ask or report
unavailable rather than pretending to execute. See KNOWN_LIMITATIONS.md.

Validation is JVM/build/static analysis only; no emulator, instrumentation or physical
Android device was used for this pass. Samsung T1–T14 and B1–B3 remain NOT TESTED.
F1/F3/F4/F6/F7/F8 remain NOT TESTED. The prior 134 tests remain, with Flow serialization
fixtures deliberately updated to v3. New semantic/safety/runtime tests are described
in IMPLEMENTATION_REPORT.md, including final counts and build/lint evidence.

## Owner-reported physical snapshot evidence (historical)

Device, OS/app versions, screen names, dates and repetition counts were not supplied.
These samples support initial snapshot feasibility only, not automation correctness.

| App | Reported nodes (visited / normalized / pruned where supplied) | Duration | Incomplete reasons |
| --- | --- | --- | --- |
| YouTube | 31–45 (other counts unspecified) | 47–51 ms | NONE |
| Chrome | 13 (other counts unspecified) | 160 ms | NONE |
| Zomato | 162 / 162 / 118 | 277 ms | NONE |
| Amazon | 36 / 36 / 33 | 18 ms | NONE |

Zomato sample metadata: 6 resource IDs, 37 visible texts, 3 descriptions, 25 actionable,
max depth 14. Amazon: 21 IDs, 8 texts, 11 descriptions, 12 actionable, max depth 6.
The owner also reported Zomato/Chrome event-recording trials with SCROLL_UNKNOWN while
obvious taps/text were absent. This motivated physical gesture relay; it does not prove
that the new mechanism works. Repeat the new protocol on the actual target device.
