# V2 execution refusal investigation

Historical findings; mandatory accessibility target semantics have been superseded by
[V2_VISUAL_CLICK_AUTHORITY.md](V2_VISUAL_CLICK_AUTHORITY.md). The investigation helpers
remain isolated diagnostics/fixtures.

The user reports physical TARGET_UNVERIFIED and STALE_RUN outcomes. The old codes did
not retain enough information to identify the particular condition. No phone was
connected when adb devices was checked; no device traces were available. This pass
therefore identifies source-level failure paths and tests the corrections, not the
root cause of either historical physical attempt.

The subsequent McDonald's/Zomato attempts reportedly refused twice with
TARGET_UNVERIFIED_AMBIGUOUS. The available planner preflights show the same validated
request (runId=1, generation=2, 29 elements, four groups, 3531 projection characters).
No EchoFlowV2Click lines were retained. These metrics cannot identify the physical
grounding branch. No claim that either attempt exercised a particular branch is made.

A later supplied GROUNDING log now establishes NO_RELIABLE_ANCHOR (two candidates,
three anchors, zero usable anchors). The strict local geometric follow-up and its
screen-equivalence limits are documented in
[V2_GEOMETRIC_GROUNDING.md](V2_GEOMETRIC_GROUNDING.md). Textual matching stays unchanged.

Source inspection found a further failure path: requiring every eligible label in the
selected group to prove the row could let an unrelated/inaccessible caption veto a
valid unique row anchor. With multiple raw ADD candidates, that empty result was still
reported as AMBIGUOUS. The focused regression reproduces this source-level defect;
physical attribution remains pending the new diagnostics.

## Findings

The old resolver looped over every retained OCR ID, including unrelated regions.
Every label needed one exact text/description match whose bounds contained the old OCR
center. Missing unrelated text, case differences, merged semantics, overlapping
parent/descendant label copies, layout movement and absent click ancestry could all
produce TARGET_UNVERIFIED. Repeated ADD text elsewhere was not automatically ambiguous:
the old coordinate filter separated it, but it could still find two copies at the
same point or no match after movement. Nothing specifically treats element 12 specially.

The old service returned STALE_RUN for any rejected exact-window inspection, including
TARGET_NOT_FOREGROUND while Recents/EchoFlow was still foreground, changed window ID,
geometry or missing metadata. Coordinator run/generation/graph mismatches also shared
that code. The three-second check gave little transition time; the four-second total
deadline left only one second for two canonical captures and metadata checks. Actual
deadline expiry previously returned CANCELLED, not STALE_RUN.

ServiceVisualPerception.onWindowChanged returns without an active operation. Its released
completed capture is immutable. LaunchReadinessMachine increments generation only while
watching and rebinding capture permission, not merely because Recents is used after
completion. No evidence establishes a spurious completed-run generation change. Request
run/generation checks stay strict. Exact foreground package/window/bounds/display checks
also remain; matching labels do not prove a replaced window safe for an old request.

## Revised grounding

V2TargetGrounding consumes only the selected frozen projection/group and fresh canonical
descriptors. It normalizes case/whitespace without fuzzy substring/name matching. Explicit
line labels can supply anchor evidence; broad merged clickable-row prose is not guessed
to be an ADD button. A label can ground its nearest current supported clickable ancestor.
Parent/child label duplicates resolving to one action coalesce. Duplicate canonical
descriptors coalesce only at the same fresh child-index path with identical descriptor
and capability fields, ignoring snapshot-local IDs/parent IDs/sibling evidence. Separate
paths and distinct supported parent/child click actions remain separate candidates even
with identical labels or bounds. No app-specific label, product, package or ID rule exists.

The selected element uses globally unique ordinary textual anchors from its own group,
preferring anchors in its existing association, near and directional-neighbor IDs.
Anchors must have at least four normalized characters and start with a letter; numeric
prices are not ownership evidence. No graph or projection format is changed. Other
groups contribute only uniqueness counts and never grounding evidence.

Each anchor independently proves a current canonical row/subtree with exactly one
matching action candidate. Only anchors proving one action are usable. At least one
is required, and the union of all usable anchors must be exactly one action. Missing
or non-discriminating captions cannot authorize execution or veto an independently
proven row. Conflicting usable anchors still refuse; the resolver never selects a
first/nearest candidate. Group membership alone is geometric evidence. No reliable
anchor (even for a single generic control), cross-row duplicate witnesses, competing
owners, resource limits and overlapping actions refuse.

This establishes bounded current row equivalence when labels/anchors/action ownership
agree. It permits a moved live bbox to supply the local tap center; it never reuses an
old OCR center as execution authority. The same live target must survive two fresh
captures, bounded platform reacquisition/refresh, exact descriptor checks and the
unchanged SafetyGate/capture-privacy/session/foreground/occlusion checks.

There is one scheduled check after five seconds and a ten-second total arming deadline,
not an event/polling retry loop. The two-minute projection age and 1,500 ms SafetyGate
freshness bounds remain unchanged. One explicit request still permits at most one
80 ms tap. No recapture/OCR/model call/agent loop follows. Planner, model, projection,
OCR, spatial graph and V1 implementations are unchanged by this pass.

## Diagnostic meanings

| Failure | Condition |
| --- | --- |
| TARGET_UNVERIFIED_NO_MATCH | No matching label or no provable current anchor/row correspondence |
| TARGET_UNVERIFIED_AMBIGUOUS | Competing controls/rows/actions or insufficient evidence to choose among them |
| TARGET_NOT_CLICKABLE | Label exists but lacks a supported current clickable owner, or platform capability verification fails |
| STALE_RUN_ID | Request and retained current run IDs differ |
| STALE_GENERATION | Request and retained capture generations differ |
| STALE_WINDOW | Exact foreground/window/bounds/display inspection fails; see windowReason |
| DEADLINE_EXPIRED | The bounded scheduled/check deadline elapsed |

Other existing codes still identify privacy/conflict/unavailable/invalid bounds, expired
or changed retained graphs, and cancellation. DEBUG tag EchoFlowV2Click logs only fixed
stage/failure/windowReason plus run/generation/element ID, elapsed time and label,
candidate, anchor and matched-anchor counts. Grounding also supplies selectedGroupId,
rawMatchingCount, remainingCandidateCount, usableAnchorCount, duplicatesCoalesced and
the fixed refusal code. candidateCount is the canonical matching-action count;
remainingCandidateCount is the union of actions independently proven by usable anchors.
NO_RELIABLE_ANCHOR distinguishes no proof from CONFLICTING_ANCHORS; COMPETING_OWNERS,
OVERLAPPING_ACTION and RESOURCE_BOUND identify other ambiguity branches.
No labels, paths, coordinates, UI content,
screenshots, goals, session/token, raw exception or model request/response is logged.
Release diagnostics are a no-op.

```powershell
adb logcat -v threadtime 'EchoFlowV2Click:D' '*:S'
```

Install the new debug APK without clearing data, manually capture/plan a visible ordinary
target, verify NOT EXECUTED and the correct current ID, press Execute once and return
via Recents within five seconds. Capture the refusal line or dispatched/completed report.
For STALE_WINDOW, windowReason separates foreground timing from disappearance/replacement/
geometry; label/candidate/anchor counts separate no match, missing context and ambiguity.
Do not bypass a refusal. Record device/OS, app/version, date, repetitions, Git revision
and uncommitted build state with redacted evidence. Official test-matrix statuses remain
unchanged. These logs are needed to attribute the next physical attempt precisely.
