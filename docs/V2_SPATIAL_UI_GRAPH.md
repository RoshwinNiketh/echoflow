# V2 spatial UI graph

This milestone adds a deterministic post-OCR stage:

```text
Successful flat VisualUiGraph (physical display bounds, original element IDs)
    → rectangle geometry + adaptive scale
    → vertical sections + local geometric connectivity
    → bounded groups, relations, contexts and association candidates
    → SpatialUiGraph + compact local JSON + benchmark summary
```

The user reports physically successful existing perception on YouTube, Zomato cold/home
and dynamic menu UI. Spatial inference itself still requires the physical retest below.
No formal T1–T14, B1–B3 or F1–F8 evidence status changes. Exact device/app/version/date/
repetition/build evidence for this new stage remains to be collected.

## Contract and privacy

SpatialGraphBuilder consumes VisualUiGraph only. It imports no Android API, bitmap,
HardwareBuffer, preview, accessibility node, selector or AI provider. It uses final
physical display bounds, never processed OCR bounds, pre-offset window coordinates,
text meaning, package name or semantic roles. Existing VisualElement IDs remain intact.
TEXT is still TEXT; there is no product, price, search, control or icon classification.

A SpatialGroup is a coarse geometric hypothesis, not a card detector or semantic owner.
Candidates mean plausible geometric context, never a label, parent or target. There are
no ownerId, parentProductId, primaryLabelId, targetLabelId, associatedItemId or
semanticParentId fields. Downstream reasoning must inspect original elements and local
contexts independently of imperfect group boundaries. Nearby evidence may cross a group
boundary; membership and nearest distance do not establish ownership.

Only the latest successful result/spatial graph remains in runtime memory, sharing the
flat graph rather than copying its full element data into each group/context. A new
capture, failure, cancellation or close invalidates it; stale callbacks cannot replace
the current result. No database, learned-flow, cache or disk storage is added. Spatial JSON
is a local serialization API, not an outbound privacy projection. It contains OCR text
and must not be transmitted without a future privacy/redaction layer. No V2 network,
LLM, icon model or action execution exists. Existing target captures and previews remain
RAM-only, with the existing recycle/secure-window/credential/ownership lifecycle.

## Rectangle geometry and adaptive thresholds

RectGeometry uses half-open bounds. Width/height are positive extents; area is their
Long product. Centers use Double sums to avoid integer overflow. Axis overlap is
`max(0, min(endA,endB) - max(startA,startB))`; an overlap ratio divides by the **smaller**
valid dimension on that axis, not the union or larger extent. Empty rectangles have
zero overlap ratios. Gap is `max(0, startA-endB, startB-endA)`; touching edges have zero
gap but no intersection. Union takes outer edges. Rectangle containment requires both
rectangles to be nonempty. Center distance is Euclidean; normalized center distance
divides horizontal delta by screen width and vertical delta by screen height.

Builder input is bounded to 200 uniquely identified nonnegative-ID elements, matching
the existing OCR contract. Invalid display metadata, duplicate IDs or over-limit inputs
are explicitly rejected by the builder. Empty/inverted/out-of-display element bounds
are excluded from spatial evidence and counted; the original flat graph is not altered.
No new IDs, guessed bounds or coordinate remapping repair malformed input.

Let W/H be physical display size and m the median height of valid elements. An even
count uses the average of the middle two heights. Invalid bounds do not enter the median.
For an empty valid list the reported median is 0 and threshold scale falls back to .015H;
the resulting graph is empty. One large OCR line cannot dominate an ordinary median.

| Threshold | Formula |
|---|---|
| Row center tolerance | clamp(.35m, .0025H, .0125H) |
| Column center tolerance | clamp(.35m, .0025W, .0125W) |
| Vertical section/connectivity gap | clamp(2.5m, .025H, .08H) |
| Local horizontal connectivity gap | .12W |
| Aligned-row bridge gap | .35W |
| Near distance limit R | clamp(20m/H, .22, .40) |
| Directional distance limit | max(R, .35) |

These are generic initial heuristics with normalized clamps, not device/app-specific
pixels. They need physical review on multiple resolutions/layouts. Diagnostics expose
medianElementHeight, rowTolerancePx, columnTolerancePx, groupingGapThresholdPx and
nearDistanceThreshold. Uniform resolution changes preserve their geometric basis;
pixel rounding can affect cases exactly on a threshold.

## Grouping

1. Sort valid elements by top, left, then existing ID.
2. Sweep adaptive vertical sections. Start a new section only when an element's top
   exceeds the active union bottom by **more than** the vertical gap threshold.
   Overlapping visual bands use the union bottom, not the last narrow OCR line.
3. Within each section, compute local connectivity between bounded element pairs.
   Vertical rectangle gap must be at most the threshold, and at least one of:
   horizontal overlap ratio ≥ .15; horizontal gap ≤ .12W; or SAME_ROW and horizontal
   gap ≤ .35W. This allows aligned rows across a moderate gap while separating clearly
   distant columns. No text or package participates.
4. Use deterministic connected components. Sort each component in reading order and
   split components exceeding 32 members into consecutive chunks, reporting how many
   components required splitting. This is a storage bound, not a semantic boundary.
5. Sort resulting regions by union top, union left and first member ID; assign group
   IDs 0..G−1. Membership is a reference to original element IDs; bounds are their union.

Long/tall OCR boxes, uninterrupted paragraphs, missing text and bridging rows can make
these regions imperfect. The 32-member cap can split a coherent paragraph. Local
contexts still retain nearby candidates independently of the region label, including
across artificial boundaries. Groups never justify dispatch or forced ownership.

## Relations and context

SAME_ROW requires vertical overlap / min(heightA,heightB) ≥ .45 **or** center-Y difference
at most adaptive row tolerance. SAME_COLUMN uses the analogous horizontal overlap or
center-X tolerance. Equality at the overlap/tolerance boundary qualifies.

The weighted normalized distance is:

```text
dx = (centerXA - centerXB) / W
dy = (centerYA - centerYB) / H
d  = sqrt(.25 * dx² + 4 * dy²)
p  = clamp(1 - d/R, 0, 1)
```

Vertical distance therefore matters more than horizontal distance. For each element,
retain at most six neighbors with d ≤ R, ordered by d, top, left and ID. NEAR is a
directed retained-neighbor relation with score p. SAME_ROW/SAME_COLUMN are emitted only
for retained near neighbors, never for all aligned pairs across the screen.

Directional candidates must have d ≤ max(R,.35). Left/right are center-relative and
also require SAME_ROW or d ≤ R. Above/below must differ in center Y by more than row
tolerance and require SAME_COLUMN or d ≤ R. Choose the nearest qualified candidate in
each direction, using the same deterministic tie-break. Emit reciprocal LEFT_OF/RIGHT_OF
or ABOVE/BELOW relations for those choices. Directional IDs may be null. They do not
mean the rectangles are entirely disjoint or that the nearest text is a semantic label.

Association candidate pool = other members of the same bounded group plus retained
near/directional IDs. Rank using geometry only:

```text
associationScore = .55 * p
                 + .20 * sameGroup
                 + .15 * sameRow
                 + .10 * horizontalOverlapRatio
```

Boolean terms are 0 or 1. Sort by raw score descending, then d, top, left and ID. Retain
at most six. Serialize clamped scores rounded to four decimal places. Raw-score ranking
precedes rounding. Candidates can include descriptions, titles, repeated controls or
unrelated nearby text; no role or owner is asserted. The whole coarse group remains
available even when a distant title is outside the six-candidate list.

## Bounds, serialization and determinism

| Resource | Limit |
|---|---:|
| Input/spatial elements | 200 |
| Groups | ≤200; no forced merging of isolated regions |
| Members per group | 32 |
| Near neighbors per context | 6 |
| Association candidates per context | 6 |
| Nearest directional IDs per context | 4 |
| Relation emission budget per input element | 6×3 + 4×2 = 26 |
| Total unique relations | ≤26N, maximum 5200 |
| Benchmark groups/contexts shown | 20 / 40 |

The relation budget counts emissions, including reciprocal direction evidence; it is
not a maximum graph degree for an element chosen by many other elements. Relations
deduplicate and sort by fromId, toId, enum order. Contexts and members use reading order.
All derived lists are frozen. Computation may inspect O(N²) pairs for N≤200; output is
O(NK), with fixed small K, rather than an all-pairs JSON table. No clustering dependency,
randomness or model is involved. Identical input yields identical groups, relations,
contexts, scores and compact JSON from the pure builder. Runtime timing is a measured
scalar and naturally varies; it is not used for inference.

SpatialUiGraph schemaVersion=1 is explicit. JSON embeds VisualUiGraph once; group,
relation and context entries reference its IDs. Optional/default empty fields are
omitted by compact serialization. There is no bitmap, handle, accessibility descriptor
or duplicated full element data in these entries.

For a generic 1000×2000 screen:

```text
#0 Item A [50,400,350,450]      #1 ACTION [400,480,500,530]

#2 Item B [50,1200,350,1250]    #3 ACTION [400,1280,500,1330]
```

The geometric JSON excerpt is:

```json
{"schemaVersion":1,"groups":[{"id":0,"bounds":{"left":50,"top":400,"right":500,"bottom":530},"memberIds":[0,1]},{"id":1,"bounds":{"left":50,"top":1200,"right":500,"bottom":1330},"memberIds":[2,3]}],"contexts":[{"elementId":1,"groupId":0,"nearbyIds":[0],"associationCandidates":[{"id":0,"score":0.5459}]},{"elementId":3,"groupId":1,"nearbyIds":[2],"associationCandidates":[{"id":2,"score":0.5459}]}]}
```

This is an excerpt, not a full standalone graph: the complete JSON also contains the
single flat visualGraph, relations, all contexts and diagnostics. Neither association
above means that ACTION belongs semantically to Item A or Item B.

## Runtime integration and timing

ServiceVisualPerception invokes SpatialGraphStage after successful flat graph construction
on its existing worker. No capture, stability, coordinate classification, OCR preprocessing,
ML Kit, CaptureSafetyGate, V1 coordinator or action behavior is changed. Empty OCR retains
the existing EMPTY_RESULT outcome; the pure builder independently supports empty graphs.

spatialGraphMs measures monotonic elapsed nanoseconds around spatial construction,
converted to whole milliseconds. It appears independently in PerceptionTimings and the
spatial diagnostics. graphMs still measures only flat OCR normalization. Overall totalMs
includes the spatial stage and final publication safety validation; the two graph views
share final timings. Sub-millisecond spatial work can legitimately report 0 ms.

If spatial input/build/resource failure occurs, flat OCR remains SUCCESS with an explicit
spatialGraphFailure (INVALID_INPUT, BUILD_FAILED or RESOURCE_LIMIT), not a fabricated
spatial graph or OCR_FAILED. No exception messages or private text are logged.
VisualPerceptionRuntime.lastSpatialGraph exposes only the current success graph. Existing
V2 — Show last graph uses the extended runtime description: existing diagnostics/elements,
then spatial summary, first 20 groups and first 40 contexts with omitted counts. It does
not dump the full JSON into the dialog or add a clipboard/file/network export.

## Validation and physical retest

### Explicit stage status and run ownership

`PerceptionRunDiagnostics` owns every stage payload under one monotonic process-memory
run ID. `PerceptionStageStatus` is SUCCESS, FAILED or NOT_RUN; the same model explicitly
represents spatial stage status. The benchmark always prints `spatialStageStatus`,
`spatialGraphRunId`, reason, duration and group/relation/context counts, including early
failures and a new run in progress. Flat graph has its own status and element count.
NOT_RUN reasons include SAFETY_REJECTED, OCR_FAILED, FLAT_GRAPH_FAILED,
NO_VISUAL_ELEMENTS and RUN_CANCELLED, or the precise preceding transport/target failure.

Spatial SUCCESS exposes only the current run's bounded groups/contexts. Spatial
INVALID_INPUT, BUILD_FAILED or RESOURCE_LIMIT becomes FAILED while the completed flat
graph remains V2 Perception SUCCESS. Builder algorithms, thresholds, formulas and caps
are unchanged. A final safety-publication rejection may show that spatial work succeeded
in the current run, but publishes no graph, groups, contexts or preview. This distinguishes
performed work from permission to publish. Stage exception messages are never displayed.

New capture atomically clears previous graph/OCR/spatial/timing state and RAM preview.
OCR invalidation, worker generation checks, main-thread operation identity, runtime
ticket/run ID checks and preview run ID matching prevent stale stage publication.
Spatial building is synchronous on the existing OCR worker, with no separate async
callback. Cancellation removes pending metadata retries; a late worker completion only
cleans up. See [V2_VISUAL_PERCEPTION.md](V2_VISUAL_PERCEPTION.md) for the 125 ms / cumulative
1,000 ms metadata-only retry policy, unchanged deadlines and affirmative hard blockers.

These lifecycle changes have JVM evidence only; physical success remains pending.

Pure JVM tests cover rectangle overlap/gap/centers/union/containment/overflow, row
boundaries, nearest direction/ties, sections/paragraphs/distant columns, invalid bounds,
adaptive scale, final physical coordinates, repeated labels, 200-element bounds,
deterministic ordering, serialization, runtime retention/staleness/failure, and timing
instrumentation. Unit-test timeout checks are not physical Android latency evidence.

The supplied menu geometry is a test-only regression fixture with neutral synthetic text.
It produces four groups: [0], [2], [3..12], [14..22]. Controls #9 and #20 are separated;
#4 shares #9's region and #15 shares #20's. Each control's association candidates stay
in its own observed local region. Production contains no Zomato/restaurant/name/ADD rule.
This proves behavior on supplied rectangles, not a new physical spatial capture result.

1. Install the resulting debug APK with `adb install -r` without clearing app data.
   Keep EchoFlow accessibility enabled and stop V1 teaching/replay sessions.
2. Manually open the same Zomato Domino's menu/search-result screen. Arrange two
   separate ordinary entries and both ADD labels visibly, without opening auth/payment.
3. Return to EchoFlow, tap **V2 — Capture app screen** and select Zomato. Confirm it
   resumes the same menu; if the launcher resumes another screen, manually navigate
   promptly to the desired ordinary screen and rerun if the captured preview differs.
4. Leave the target visible without switching apps for up to 25 seconds. Return and
   open **V2 — Show last graph**. Verify the preview/flat OCR match the intended screen
   and the existing successful OCR/safety/geometry diagnostics remain intact.
   Require V2 Perception SUCCESS; note runId=N. Capture safety must say
   ALLOW_LOCAL_PERCEPTION and metadataComplete=true. If retries occurred, require
   safetyMetadataRecovered=true with the reported count/wait. Flat graph must be
   SUCCESS, runId=N, elementCount>0. Spatial must be SUCCESS, runId=N, with duration,
   groups>0 and contexts>0. Every displayed stage ID must match N.
5. Read Spatial graph, spatialGraphMs, thresholds, groups and contexts. Locate the
   actual IDs of the two ADD OCR lines (IDs may differ with new OCR content/order).
   On the supplied current two-control screen, explicitly inspect #9 and #17 and
   their group IDs, nearby evidence and ranked association candidates. If OCR IDs
   change, first identify the corresponding two ADD lines in the current flat graph.
   Verify different local groups OR equivalent distinct nearby contexts: the first
   does not collapse into only the second region, and vice versa. Do not interpret
   a group or high score as semantic ownership/action permission.
6. Repeat on the same settled screen and inspect deterministic geometric behavior
   when OCR bounds are identical. Different OCR output can legitimately alter groups.
   Record device/OS, app/version, date, repetitions, commit plus uncommitted diff identity,
   redacted scalar/group/context evidence and timing. Manual Android screenshots of
   the diagnostic dialog are permitted; EchoFlow itself never saves target images.

The spatial milestone has no physical pass claim until this retest is supplied.
