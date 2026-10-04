# Debug-only real-screen planner diagnostics

Only the real-screen V2GeminiPlanner request has diagnostics, using tag
`EchoFlowV2Planner`. The deterministic fixture has no new logging. Model, Firebase/
App Check, prompt semantics, schema, projection limits, failure mapping, execution and
retry behavior are unchanged. Release has a no-op adapter and no message formatter.

Preflight logs model, projection character count, request runId/generation, affirmative
projection validation, element count and group count. Group count is frozen from the
already available projection; it does not change the wire payload.

Exceptions log the fixed stage (SDK_SETUP, GENERATE_CONTENT, RESPONSE_TEXT or LOCAL_PARSE),
exception class, Firebase SDK exception type when identifiable, allowlisted status/HTTP
error code when available, sanitized message, immediate cause class/sanitized message
and projection/element/group counts. They never pass a Throwable to Android Log.

Arbitrary message prose is fully redacted: it can echo request or response content.
Only exact fixed diagnostic messages and allowlisted status/generation-reason tokens
survive. No keys, tokens, goals, projection JSON, OCR labels, images, coordinates, raw
requests/responses or stack traces are logged. Missing status/code is explicitly
unavailable; there is no reflection over SDK response objects. Logging failures are
swallowed so diagnostics cannot alter the planner result.

The installed SDK's response.text reads candidates.first(); an empty candidate list
could explain a BACKEND_UNAVAILABLE at RESPONSE_TEXT with NoSuchElementException and
the safe message "List is empty.". This is an unconfirmed possibility, not a diagnosis
of the user-reported failure. SDK exception/cause/status logs are needed to distinguish
server rejection, response decoding, blocked generation and text-access failures.

Install the new debug APK, start this PowerShell-compatible capture, and reproduce
**V2 — Plan current screen** with a fresh valid projection. Do not execute the click.

```powershell
adb logcat -v threadtime 'EchoFlowV2Planner:D' '*:S'
```

This displays only that tag at DEBUG and higher priorities. Stop with Ctrl+C after the
preflight and failure lines. User-facing failures retain their existing bounded codes,
including BACKEND_UNAVAILABLE. No on-device failure has been reproduced by this pass.
