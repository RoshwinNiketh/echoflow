# V2 local planner projection

The **Show planner projection** control ends at local inspection and makes no network
call. The separate [current-screen dry run](V2_CURRENT_SCREEN_PLANNER.md) now sends the
existing filtered projection and user goal to Gemini. These two controls execute nothing;
the separate [explicit CLICK control](V2_CLICK_EXECUTION.md) owns one-shot execution.
Screenshots/previews remain RAM-only, without image persistence or upload. The projection
controls add no gesture, automatic app launch, capture loop, retry or App Check change.

## Architecture and input

The completed `VisualPerceptionResult.Success` already owns a `SpatialUiGraph`, the flat
graph, capture diagnostics and `PerceptionRunDiagnostics`. Spatial contexts provide
groupId, four nearest directional IDs, six ranked nearby IDs and six ranked association
candidates. There is no semantic ownership or per-OCR-element accessibility-field
provenance. Projection consumes these existing structures; it does not rebuild grouping,
walk accessibility trees or introduce a second spatial graph.

`VisualPerceptionRuntime.plannerProjection()` synchronizes access to result, current
run ID and processing/closed state, then invokes pure `PlannerUiProjection.create`.
It never calls the perception port. MainActivity's **V2 — Show planner projection**
displays the result in a scrollable dialog headed:

```text
LOCAL ONLY — NOT SENT TO GEMINI
NOT EXECUTED
```

The dialog disables saved view state and autofill, retains only RAM text, clears text
on dismissal, and closes when a new capture/result/preview invalidation occurs or the
Activity is destroyed. No copy, file, log or network export is added. The local display
uses pretty JSON; `PlannerUiView.compactJson()` is the bounded compact representation.
The viewer remains local; only the separate **Plan current screen** control sends the
compact projection to V2GeminiPlanner after its existing privacy and freshness checks.

The V2-only V2Planner interface owns the preserved deterministic backend sanity check.
AiProvider is restored to its original V1 shape; V2GeminiPlanner no longer delegates to
V1. Firebase AI Logic/backend/configuration, gemini-3.5-flash-lite, structured output,
existing parser, fixture and prompt remain unchanged. This explicit user-requested
separation changes no V1 routing or provider behavior.

## Fields and bounds

Projection fields: runId, generation, groups. Each group contains its existing id and
elements. Each element contains existing id, safe text, optional near and associations
ID lists, and optional left/right/above/below IDs. Direction fields mean the existing
nearest neighbor in that direction; near and associations preserve upstream ranked
order. Group IDs and element IDs sort ascending, without reading geometry. Empty
optional lists/null direction fields are omitted by default serialization. Nonzero
omittedElements explicitly marks intentionally capped safe content. The display also
reports a local filteredElements count; it contains no filtered strings or identifiers.

Limits:

- 32 retained elements across at most 32 nonempty groups; text uses existing safeText's
  maximum 160 characters, applied before trimming (no sensitive prefix truncation).
- Four nearby IDs and four association candidate IDs per element.
- One ID per direction, four directions, drawn only from existing context.
- 16,384 characters maximum compact JSON; exceeding this fails closed.
- Existing source graph bounds are checked: 200 elements/groups/contexts, 32 members per
  group, six nearby/association entries per source context. Invalid structures refuse.

References to private or deliberately omitted elements are removed from every context.
Empty groups are removed; original IDs are not renumbered or merged. Group membership
and contexts remain geometric evidence, never fabricated belongsToProduct ownership.
Scores, all pairwise relations (including SAME_ROW/SAME_COLUMN), bounds, normalized
geometry, x/y/tap coordinates, screen/image dimensions, packages/resources, window IDs,
timestamps, timings, safety internals, screenshots and bitmaps are excluded. Content
descriptions and roles are not invented: the current OCR graph has only TEXT labels.
The projection never traverses the pairwise relation list, so relation multiplication
does not increase payload size or relation-processing work.

## Privacy and current-run validation

Projection requires a current positive run ID, completed screenshot/OCR/flat/spatial
SUCCESS stages, a linked matching flat/spatial graph and successful final capture
safety metadata. BLOCK, unknown/incomplete metadata, credential/auth/payment/secure
evidence, foreign ownership or capture rejection refuses projection. Startup must be
COMPLETED, with final/current window generation and local window IDs matching. No
ephemeral capture session ID is available after the service's metadata capture; run ID
plus window generation is the existing V2 identity carried forward.

The captured frame must be no older than 120,000 ms when projection is generated.
Future timestamps refuse as stale. This local inspection freshness bound does not alter
capture/stability/OCR deadlines. A new capture, failed/cancelled run, closed runtime,
generation mismatch, truncated flat graph or structurally incomplete spatial graph
cannot produce a valid projection. Intentional projection caps are distinguished from
an incomplete source graph via omittedElements. Current means the latest retained
completed capture, not proof the target screen is still unchanged while EchoFlow is
foreground. This is not action authorization; future execution would require a fresh
state check. The separate planning control is text-only; explicit CLICK execution now
adds fresh canonical safety/grounding checks without changing this projection.

Existing PrivacyProjection.safeText filters the OCR labels, including its password,
OTP/authentication, payment-credential, email/address-marker and long-number rejection
categories. Blank/control-containing labels also drop. Rejected text is never encoded
or displayed. Existing CredentialMetadataClassifier field/prompt classifiers also
exclude credential/payment boundaries such as UPI PIN, CVC and Confirm payment;
no new permissive classifier or credential regular expression was introduced. References
to these elements in neighbor/association lists drop too. All-filtered graphs
refuse. Existing model projection excludes editable/password nodes; because OCR lines
lack per-field provenance, any editable/focused-editable/sensitive/data-sensitive
capture evidence refuses the whole projection as PRIVACY_PROVENANCE_UNAVAILABLE.
Ordinary local perception can still succeed on such screens. This stricter model-facing
boundary avoids guessing which OCR line contains a private input; no V1 or capture
privacy policy is weakened or modified. Regex filtering is reused, not a promise to
recognize every possible personal-data category in arbitrary OCR text.

## Validation and phone inspection

Pure tests cover deterministic ordering, separate regions/repeated labels, existing
ranked context caps, field allowlisting/no geometry, privacy filtering and reference
pruning, affirmative blockers, provenance refusal, unavailable/in-progress/stale/future/
expired/incomplete runs, identity/generation, large relation sets, invalid membership,
runtime invalidation and local-only display. These are not Android or network evidence.

1. Install the debug APK without clearing app data. Enable EchoFlow accessibility and
   stop V1 teaching/replay/semantic sessions.
2. Open an ordinary target menu without authentication/payment or editable fields.
   Use the same two-ADD screen for comparison if available.
3. In EchoFlow tap **V2 — Capture app screen**, select the target app, leave it foreground
   until capture completes, then return to EchoFlow.
4. Verify the existing benchmark says perception and spatial SUCCESS. Within two minutes
   of the captured frame, tap **V2 — Show planner projection**.
5. Require LOCAL ONLY — NOT SENT TO GEMINI / NOT EXECUTED. Compare runId/generation and
   existing group/element IDs with the benchmark. Inspect the two ADD IDs, safe labels,
   nearby/association IDs and directional neighbors. No pixel coordinates, scores or
   relation dump should appear. Check filtered/omitted counts rather than assuming
   full input coverage.
6. If unavailable, inspect the bounded reason and recapture an ordinary screen where
   appropriate. Do not override safety or provenance refusals. Starting another capture
   must dismiss the old projection; failure/in-progress state must not show old groups.
7. The independent **V2 — Test Gemini planner** button still sends only its original
   synthetic Margherita fixture; it must remain NOT EXECUTED / CLICK / elementId=9.

Real local projection inspection is user-reported PASSED on a McDonald's screen with
separate repeated product/ADD regions. The deterministic planner milestone is also
user-reported passed. Device/OS, app version, date, repetitions and redacted evidence
were not supplied for independent verification. Real-graph Gemini planning is also now
user-reported passed; explicit CLICK execution still requires physical testing. Official
test-matrix statuses are untouched.
