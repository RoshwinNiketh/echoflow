# V2 current-screen planner dry run

MainActivity adds an unsaved, non-autofilled goal field and **V2 — Plan current screen**.
The separate [one-shot CLICK control](V2_CLICK_EXECUTION.md) now consumes a validated
real CLICK only after explicit user consent; this planning control still executes nothing.
The independent deterministic **V2 — Test Gemini planner** and local **V2 — Show planner
projection** controls remain available. No goal, live product or element ID is hardcoded.

## Runtime and identity

MainActivity snapshots the entered goal, then runs CurrentScreenPlanner on Dispatchers.IO.
VisualPerceptionRuntime.plannerProjection() synchronizes access to the latest retained
completed result and invokes existing PlannerUiProjection.create. Its privacy, stage,
structural, generation and 120,000 ms age checks remain unchanged. An unavailable graph
or unsafe goal returns a bounded failure without calling the backend.

PlannerScreenRequest freezes the runId, window generation, compact projection JSON,
complete request JSON and an unmodifiable set of allowed element IDs before dispatch.
CurrentScreenPlanner checks the current safe projection immediately before the call,
after the asynchronous response and again on the UI thread immediately before display.
Each check requires the same runId, generation and compact projection bytes. Replaced,
expired, incomplete, processing or newly privacy-blocked data rejects the response as
STALE_RUN. An old element ID is never reinterpreted against a new graph. No ephemeral
capture session token survives in the result; the existing runId and generation are
used. These checks describe retained capture identity, not live target-screen verification.

V2GeminiPlanner sends the new compact prompt plus request using the existing Firebase AI
Logic GenerativeBackend.googleAI(), gemini-3.5-flash-lite, temperature 0, 256 output-token
limit, JSON schema and 15-second timeout. PlannerParser enforces the strict response
shape and checks CLICK against the frozen allowed IDs; the coordinator checks those IDs
again before publication. MainActivity displays only NOT EXECUTED with the locally
attached request runId/generation. Leaving the Activity cancels the job. No retries,
fallback, fabricated answer, automatic recapture or agent loop exists.

## Exact wire fields and privacy

Request fields are **goal** and **projection**. Projection contains runId, generation,
groups and optional nonzero omittedElements. Each group contains id and elements;
each element contains id, text, optional near/associations ID lists and optional
left/right/above/below IDs. Existing filtering, reference pruning and bounds apply.
The goal uses existing PrivacyProjection.safeText and rejects blank/control input.

The schema allows only action CLICK/SCROLL/ASK_USER and action-specific fields. Strict
local parsing requires exactly one of:

- {"action":"CLICK","elementId":<existing integer ID>}
- {"action":"SCROLL","direction":"UP"} (or DOWN)
- {"action":"ASK_USER","message":"<short privacy-filtered ordinary text>"}

No model-returned runId, coordinates or extra fields are accepted. The real-screen prompt
requests one action from projected evidence, group/spatial disambiguation, SCROLL when
the target is likely offscreen and ASK_USER for genuine ambiguity. It changes neither
the deterministic fixture nor its prompt. Structural validation does not prove that
Gemini chose the semantically correct product/control.

Screenshots, bitmaps, crops, bounding boxes, pixel geometry, window IDs, raw accessibility
trees, rejected labels and unrelated diagnostics never enter the request. Image capture
and previews remain RAM-only. Requests/projections/responses have no file, cache, logging
or persistence path. No API key, Firebase/App Check/billing configuration change exists.
The planner coordinator and adapter have no gesture/action port. Planning displays
proposals only; the separate CLICK executor has stricter current-state checks. V1 routing,
providers and execution are unchanged.

## Validation and physical retest

CurrentScreenPlannerTest covers real projection/goal payloads, accepted existing and
rejected invented/filtered IDs, suspended-call replacement, generation/content changes,
age expiry, processing, final publication revalidation, malformed/coordinate output,
ASK_USER/SCROLL, privacy/no-graph refusal without backend calls, goal rejection, immutable
request state, bounded exceptions/cancellation and independent deterministic behavior.
JVM tests do not establish Firebase availability or correct live semantic selection.

1. Install app/build/outputs/apk/debug/app-debug.apk without clearing data. Enable
   accessibility, stop V1 sessions and ensure internet access.
2. Open an ordinary target menu with the desired product and ADD control visible,
   without authentication/payment/editable fields. Capture through **V2 — Capture app
   screen**, keeping the selected target foreground until completion; return to EchoFlow.
3. Check perception/spatial SUCCESS. Within two minutes of capture, inspect **V2 — Show
   planner projection** and identify the product group and its current ADD ID.
4. Enter **Add McAloo Tikki Burger Combo** in the new goal field and tap **V2 — Plan
   current screen**. Stay in EchoFlow until the response appears.
5. Require **V2 PLANNER — NOT EXECUTED**, CLICK and the ADD ID associated with that
   product, with the captured runId/generation. Element 12 was the expected control on
   one previously inspected graph only; IDs may differ after recapture. Check the actual
   current projection. No item should be added or screen scrolled.
6. After the two-minute age limit, planning must refuse the old graph. With no valid
   graph or a privacy-blocked capture it must refuse before a backend call. Do not
   override refusals. The separate deterministic test should still return CLICK 9.
7. Record device/OS, target app/version, date, repetitions, tested Git revision plus
   uncommitted build state, and redacted evidence. Real-screen Gemini planning is now
   user-reported PASSED on a McDonald's/Zomato screen with a correct CLICK, matching
   runId=1/generation=2 and NOT EXECUTED. Device/OS, app/version, date, repetitions and
   redacted evidence were not supplied for independent verification. The new explicit
   execution path still requires physical testing. Official TEST_MATRIX statuses remain
   unchanged.
