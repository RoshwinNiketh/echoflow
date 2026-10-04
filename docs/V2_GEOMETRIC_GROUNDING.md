# Local geometric fallback for V2 CLICK

Historical investigation. Cross-modal grounding is retained only as an optional diagnostic/
fixture helper. The selected visual bbox now owns CLICK location directly; see
[V2_VISUAL_CLICK_AUTHORITY.md](V2_VISUAL_CLICK_AUTHORITY.md).

The supplied physical GROUNDING log identifies NO_RELIABLE_ANCHOR: elementId=12,
groupId=2, two matching labels/two clickable candidates, three considered anchors,
zero usable anchors and no coalesced duplicates. It establishes the refusal branch,
not why each particular textual anchor was unavailable. No textual matching is relaxed.
The fallback implemented here is physically NOT TESTED; no success is inferred.

## Coordinate space

CaptureImageGeometry classifies display-space captures and verified API 34+ window-local
captures. ImageGeometry.toOriginal reverses preprocessing scale and adds the verified
window origin. VisualGraphBuilder stores those resulting physical display-pixel bounds.
AndroidSnapshotNode obtains canonical bounds with getBoundsInScreen. Execution compares
these display-space bounds directly; it does not apply a second transform. The fallback
rechecks the capture classification, display dimensions, capture bounds and processed
scale against the frozen graph. Missing/unresolved/inconsistent mapping refuses.

## Acceptance and refusal

Semantic row/anchor grounding remains first. Geometry runs only when usableAnchorCount
is zero and selected-label witnesses already resolve to bounded, safe current supported
clickable candidates. No label, no owner, competing owners, resource limits or conflicting
usable anchors bypass semantic refusal. It does not search all clickable nodes by position.

A strong geometric candidate must satisfy all of the following:

- Its bounds contain the selected OCR bbox center.
- Its intersection covers at least 90% of the OCR bbox area.
- Its area is at most eight times the OCR bbox area, excluding broad container actions.
- Each center offset is at most 25% of that candidate's width/height respectively.
- OCR and all candidate bounds are valid inside the captured screen, capture region and
  target window; an invalid rival refuses instead of being dropped.

There must be exactly one strong candidate and no second plausible rival. A rival is
plausible if it contains the OCR center OR covers at least 25% of the OCR area, even if
it fails the stronger acceptance thresholds. More than one plausible candidate gives
TARGET_UNVERIFIED_AMBIGUOUS / GEOMETRY_AMBIGUOUS. No strong candidate gives
TARGET_UNVERIFIED_NO_MATCH / GEOMETRY_NO_MATCH. Invalid geometry or unverified coordinate
space refuses with GEOMETRY_INVALID_TARGET or GEOMETRY_SPACE_MISMATCH. These conservative
thresholds have deterministic fixture coverage, not calibration from live device bounds.
No score, first match, nearest neighbor or product-specific policy is used.

Group geometry is optional and unused: groupRegionContributed=false. It cannot select
a winner or override overlapping candidates. A successful fallback still derives the
tap point from the current canonical clickable node center and checks other current
clickable descendants/unrelated controls at that center.

The subsequent physical retest reached GEOMETRY_UNIQUE_MATCH but refused at
OVERLAPPING_ACTION. The shared owner/overlap verification follow-up is described in
[V2_ACTION_OVERLAP.md](V2_ACTION_OVERLAP.md); it also preserves protection against
independently clickable ancestors. No geometry threshold changed in that follow-up.

## Existing authority and privacy

Coordinator identity checks run before service arming and before each fresh grounding:
exact run/generation/projection/full graph/capture diagnostics and one-use ticket. The
service verifies the current foreground package, same window ID/bounds/display, active
session, complete fresh SafetyGate/capture-privacy approval and no covering window.
Two fresh canonical captures must agree on the selected target/path/geometry before
exact platform reacquisition and capability/window verification. None of these checks,
the five-second return delay, ten-second deadline, 80 ms gesture or one-shot consumption
are changed. No retries, new OCR, screenshot recapture or replanning are added.

These existing checks reject observed identity/geometry changes and movement away from
the retained OCR box. They do not prove whole-screen semantic equivalence: an app could
replace an inaccessible item in the same window while preserving identical control
labels/bounds. No independent old/current screenshot comparison is implemented. Phone
retesting must use the unchanged captured target screen, without scrolling or navigation.

Geometry and canonical descriptors remain transient local execution evidence. No new
request/response/projection field, network codec, image file, persistence or upload is
introduced. V1, planner/model/prompt, Firebase/App Check, OCR and spatial graph construction
remain unchanged in this pass. Release diagnostic logging remains a no-op.

## DEBUG metadata and physical retest

EchoFlowV2Click retains the previous counts and adds groundingMode=SEMANTIC|GEOMETRIC,
geometryCenterCount, geometryOverlapCount, geometryFinalCount, groupRegionContributed,
geometryUniqueWinner and geometryReason. geometryFinalCount counts candidates meeting
all strong geometric thresholds; geometryUniqueWinner is false if a weaker rival blocks
them. refusal is the final grounding reason, including later OVERLAPPING_ACTION failures.
Only fixed codes, IDs, counts and booleans are logged; no text, coordinates or bounds.

```powershell
adb logcat -v threadtime 'EchoFlowV2Click:D' '*:S'
```

1. Install the new debug APK without clearing data and start the Logcat filter.
2. Stop V1 sessions. Capture the ordinary target screen, keeping it foreground until
   capture finishes. Do not scroll, navigate, edit or otherwise change that screen.
3. Return to EchoFlow, plan within two minutes, and require the intended CLICK element
   ID, matching run/generation and NOT EXECUTED.
4. Press Execute once, immediately return through Recents within five seconds, and
   leave the target screen unchanged while the one scheduled attempt runs.
5. Record GROUNDING/FINAL_GROUNDING or DISPATCHED lines. For fallback expect zero usable
   anchors, GEOMETRIC mode and inspect all geometry counts/reasons. A successful
   candidate must show geometryUniqueWinner=true; a refusal must not dispatch a tap.
6. Observe the app effect manually; COMPLETED proves transport only. A consumed proposal
   cannot replay. Record device/OS, app/version, date, repetition, revision/uncommitted
   build state and sanitized metadata. Official TEST_MATRIX definitions/statuses stay unchanged.
