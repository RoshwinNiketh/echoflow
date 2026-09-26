# Test matrix

These are provisional project tests, not a claim that official PRISM test definitions
were supplied. All T1–T14 are NOT TESTED. Build verification is tracked separately.

| ID | Scenario and required evidence | Status |
| --- | --- | --- |
| T1 | Physical-device install, launch, manual service enable/disable; device/OS evidence | NOT TESTED |
| T2 | Third-party app exposes useful node IDs, text, descriptions, bounds and actions | NOT TESTED |
| T3 | Selector stability across five repetitions, navigation and app relaunch | NOT TESTED |
| T4 | Null roots, inaccessible/custom views and transient windows handled explicitly | NOT TESTED |
| T5 | Recording captures ordered actions and before/after context without sensitive data | NOT TESTED |
| T6 | Flow synthesis produces a valid reviewed schema with slots and step roles | NOT TESTED |
| T7 | Intent MATCH identifies saved flow and valid slot values | NOT TESTED |
| T8 | Ambiguous/unsupported utterances yield CLARIFY/UNKNOWN without execution | NOT TESTED |
| T9 | Deterministic selector ladder resolves uniquely and rejects ambiguity | NOT TESTED |
| T10 | UI fallback USE_NODE/ASK_USER/UNRESOLVED and stale-node rejection | NOT TESTED |
| T11 | Replay checks screens, stops on failure and records accurate terminal states | NOT TESTED |
| T12 | Confirmation, cancellation, package scope, password redaction and timeout safety | NOT TESTED |
| T13 | Versioned persistence round-trip, malformed AI rejection and redacted reporting | NOT TESTED |
| T14 | End-to-end speech → saved task → safe completion on physical device | NOT TESTED |

For each future run record date, commit, device model, Android version, app/version,
scenario, expected/observed result, attempts, and redacted evidence location. Deferred
features must remain NOT TESTED until executed. No emulator or compile result replaces
the required physical-device observation.
