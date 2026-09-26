# Architecture

One `app` module, namespace `com.echoflow`, minSdk 26, compile/target SDK 35.
A platform Activity and standard Android widgets keep the initial dependency surface
small. No Compose, navigation framework, DI framework, database, or networking SDK.

| Package | Responsibility | Bootstrap state |
| --- | --- | --- |
| accessibility | Service lifecycle, UI descriptors and screen signatures | Shell and models |
| recording | User demonstration traces | Models only |
| flow | Versioned flows, slots, steps, selectors | Models only |
| intent | MATCH / CLARIFY / UNKNOWN | Contract only |
| replay | UI resolution and eventual execution | Resolution contract only |
| safety | Local gates and redaction | Package placeholder |
| storage | Versioned local persistence | Package placeholder |
| reporting | Run and step logs | Models only |
| speech | Explicit speech input | Package placeholder |
| ai | Provider-independent typed requests/results | Interface and Gemini stub |
| util | Strict JSON serialization | Implemented |

Planned data path: explicit demonstration → redacted RecordedTrace → AiProvider →
reviewed Flow → intent decision → locally gated replay → RunLog. This path does not
execute yet. Deterministic selector resolution should precede optional AI fallback.
An AI-selected node is only a proposal tied to a snapshot; execution must revalidate it.

AccessibilityService is protected by BIND_ACCESSIBILITY_SERVICE and enabled manually
in Android settings. It requests view IDs and interactive windows, but performs no
capture or gestures. No INTERNET or microphone permission is declared. App backup is
disabled. Runtime target-package restriction belongs in the next inspection milestone.

Provider selection will be ordinary constructor injection when consumers exist.
Only the adapter knows the Gemini name; no vendor dependency or credential is present.
Future LocalModelProvider implements exactly AiProvider. Strict JSON rejects malformed
shapes but is not semantic validation or a safety guarantee.
