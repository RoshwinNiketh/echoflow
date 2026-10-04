# Temporary Gemini planner connectivity test

This button is a synthetic proposal/display test, independent of visual perception.
It sends only a deterministic privacy-filtered JSON fixture: goal Add Margherita,
Group 3 IDs 4/6/9 (Margherita/₹149/ADD), Group 4 IDs 13/16/17
(Margherita Ultimate/₹228/ADD). It never captures or uploads an image, reads a live
graph, launches a target app, persists the payload or executes a proposal.

MainActivity calls the V2-only V2Planner interface through the separate V2GeminiPlanner
adapter. The temporary shared AiProvider hook and V1 delegation have been removed;
AiProvider is restored to its original interface. V1 routing, safety and execution are
unchanged. The adapter uses the existing Firebase AI Logic Google AI backend,
Firebase/App Check initialization and its own `V2GeminiPlanner.MODEL` constant
(`gemini-3.5-flash-lite`). No dependencies or credentials
were added. The installed Firebase AI SDK supports Schema.obj optionalProperties.

The schema requires action CLICK/SCROLL/ASK_USER, with optional action-specific fields
elementId/direction/message. There are no coordinate fields. Strict local validation
requires exactly the fields for the chosen action, valid JSON types, one of the six
fixture IDs for CLICK, UP/DOWN for SCROLL, and bounded privacy-filtered ordinary text
for ASK_USER. Unknown fields (including coordinates), unsupported actions, invalid IDs
and malformed/oversized responses are refused. CLICK 17 is structurally valid: the
validator does not force the expected semantic answer. The compact prompt instructs
same-group association and ASK_USER for ambiguity. Only validated typed proposals are
displayed, always headed V2 PLANNER — NOT EXECUTED.

Requests run off the UI thread, with one active test and a 15-second network timeout.
Leaving/destroying the Activity cancels the job. Fixed error codes expose no raw
response, exception text, API key, App Check token or payload. Missing Firebase yields
FIREBASE_UNAVAILABLE; other failures distinguish timeout, quota, access/App Check,
model availability or a generic backend problem. No backend retry/model fallback or
fabricated expected answer exists.

Phone test: install the debug APK without clearing data, open EchoFlow with internet
access and tap V2 — Test Gemini planner near the V2 capture controls. Accessibility and
Zomato need not be enabled/open. Stay in EchoFlow until completion. Expected evidence:
V2 PLANNER — NOT EXECUTED, action=CLICK, elementId=9. CLICK 17 means connectivity and
structural validation succeeded but semantic selection failed this fixture. ASK_USER
or SCROLL is a valid proposal but does not meet this fixture's expected choice.
On an error inspect the fixed code and Firebase model/API/quota/App Check configuration;
do not share tokens or credentials. JVM tests/builds cannot establish Firebase model
availability, registered device tokens or successful on-device connectivity. Physical
planner connectivity is user-reported PASSED: NOT EXECUTED / CLICK / elementId=9 using
gemini-3.5-flash-lite. Device/OS, app version, repetition count and redacted physical
evidence were not supplied for independent verification. The local real-graph
projection described in [V2_PLANNER_PROJECTION.md](V2_PLANNER_PROJECTION.md) is a separate
control. The new [current-screen dry run](V2_CURRENT_SCREEN_PLANNER.md) uses a separate
request and prompt through the same V2 adapter. It does not change this fixture test.
