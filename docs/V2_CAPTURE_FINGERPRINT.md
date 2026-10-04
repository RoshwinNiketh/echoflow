# V2 capture fingerprints: DEBUG diagnostic only

Implemented on exp/visual-semantic-agent, uncommitted. No planner, CLICK, state-machine,
OCR/spatial builder, capture geometry or credential/secure gate change. Release variant is
an empty history adapter with no fingerprint computation. No threshold controls behavior.
This diagnostic is not proof of semantic/current-target equivalence or action authority.

## Fields actually available

The accepted user report showed 25 OCR elements and nine spatial groups. Source:
VisualGraphBuilder.build constructs VisualElement exclusively from OcrLine text and bounds;
ServiceVisualPerception supplies screenshot geometry; SpatialGraphBuilder groups those OCR
rectangles. No accessibility-node augmentation of graph elements occurs.

| Requested field | Populated on captured popup graph? | Source / use |
| --- | --- | --- |
| resource ID | No field | Not used; not inferred |
| class | No field | Not used; not inferred |
| role | No accessibility/semantic role | kind=TEXT is an OCR category only, not a clickable role |
| text | Yes, for all 25 accepted OCR elements | OCR; only classifier-approved stable generic anchors contribute hashes |
| bounds | Yes, absolute display-space and normalized rectangles | Exact accepted capture mapping and OCR boxes; quantized geometry used |
| group | Separate spatial graph, nine groups with member IDs/bounds | Geometry-derived hypotheses; no semantic/accessibility ownership |
| local element ID | Yes | Graph-local reference only; excluded from fingerprint identity |

Package comes from VisualUiGraph.targetPackage. Window type comes from the verified capture
metadata, not an element field. The separate canonical accessibility snapshot (53 nodes in the
accepted report) supplies safety/clickability metadata; its resource IDs/classes are not attached
to these elements and are not smuggled into this fingerprint. The accepted report is evidence
for one attempt only; no new capture or fingerprint distribution is yet physically confirmed.

## Explicit text classifier (version 1)

Before hashing: bound to 160 UTF-16 characters; Unicode NFKC; lowercase Locale.ROOT; trim;
collapse whitespace. Exclude in order:
1. Any digit after normalization, including Unicode digits and compatibility digits. This excludes
   prices, numeric counts, times, decimal quantities, numbered options and anchor-plus-count lines.
2. Any currency-symbol character or percent sign. Currency abbreviations are also excluded below.
3. Any whole word in: zero, one, two, three, four, five, six, seven, eight, nine, ten, eleven,
   twelve, quantity, qty, count, items, item, minute, minutes, min, mins, hour, hours, hrs,
   second, seconds, sec, am, pm, today, tomorrow, yesterday, now, usd, inr, eur, rs, rupees.
4. Everything not an exact normalized member of this generic anchor vocabulary:
   add, remove, cancel, done, close, back, next, continue, apply, clear, reset, save, search,
   filter, sort, select, choose, customize, customise, view cart, add to cart, cart, offers,
   menu, checkout, optional, required, select all, clear all, confirm.

Unknown labels, item/restaurant names, mixed name/control lines, unsupported languages and
punctuated/fragmented OCR labels are excluded rather than guessed. No name lexicon, app-specific
labels or model classifier is introduced. The allow-list cannot prove semantic role: an item
literally named "Add" is indistinguishable from that anchor using these fields. This is an
explicit limitation, not permission to execute. Raw normalized anchors exist transiently during
computation; history retains only their SHA-256 token histograms. Excluded text is never hashed.
Text-only changes with unchanged bounds/group structure do not affect a hash; changed text can
still alter OCR rectangle widths or groups, which affects geometry. Structural member counts
are allowed; displayed count text is excluded.

## Computation and bounded history

Require successful manual API34+ display-crop capture, complete privacy approval, consistent mask
provenance with a non-refusal summary, nonempty/nontruncated graph <=200 elements, valid in-display
bounds, a paired spatial graph and a complete unique group-member partition. Missing window type,
package, spatial graph, anchors or safety are never fabricated. A capture can be ACCEPT while its
fingerprint is UNAVAILABLE. No new capture refusal is caused by fingerprint computation.

Geometry uses a 32x32 normalized grid and multiset tokens: element kind/rectangle; group rectangle
and member count. Hashes are deterministic under graph-local ID renumbering/input reordering.
Use package hash + window type + mask geometry hash + sorted element/group histogram hash + stable
anchor histogram hash for the final SHA-256. This is a populated-field layout fingerprint, not an
accessibility structural fingerprint. History is per-runtime, last 12 completed manual attempts,
with geometry-only mask summaries, scalar slot/run/outcome/counts and hashes/histograms. It never
retains graphs, raw OCR text, screenshots, platform handles or model data; no files, preferences,
cache, network, codecs or new logging. Close/reset clears history; process death loses it. Agent
captures and ignored late callbacks do not enter history. Release computation/history are absent.

The DEBUG Compare button is read-only and shows each slot's accept/refuse, mask summary, hashes,
component counts and matrix. A separate Clear history button resets this diagnostic RAM history
only and refuses while a capture is in progress. Neither button captures, taps target controls,
traverses accessibility or changes the latest result/preview. Dialog state saving/autofill is off.

## Scores and calibration (no fixed similarity threshold)

Pair score S = 0.45 E + 0.30 G + 0.25 A, with E/G/A multiset Jaccard for quantized element geometry,
group geometry/member-count tokens and stable-anchor hashes. Empty anchor sets score zero for A,
not perfect agreement; any zero-anchor slot blocks calibration. Different package/window type
scores zero. Different masks or unavailable fingerprints produce NA. These are diagnostic scores,
not SAME/DIFFERENT decisions; even exact hashes do not imply current-screen action safety.

The user-declared primary ground truth is slots 1-5 = the SAME popup state, including scrolling
and changing a selection. Different-state pairs are slot 6 (menu) and slot 7 (different sheet)
versus each popup slot, plus 6 versus 7. No scroll/selection pair is a negative example.
Score 7-slot protocol reports two labeled views:
- **1-3-only view:** 3 same-state pairs among 1-3; 7 different-state pairs between 1-3 and 6/7,
  including 6 versus 7. Slots 4/5 are withheld entirely, not assigned different-state labels.
- **1-5 view (PRIMARY):** 10 same-state pairs among 1-5; 11 different-state pairs involving 6/7.

Both views retain the same full seven-slot protocol/matrix. Exactly seven slots starting at 1,
complete comparable fingerprints and at least one stable anchor per slot are required. Refusals
are retained and make the separation check incomplete; do not hide them with automatic recapture.
Report all sorted scores and n/min/max/mean for both distributions in each view. Gap = min(same)
- max(different). Clear-margin guard = max(0.000001, max(same)-min(same)); the existing score and
margin computation are unchanged. n=7 is a pass/fail separation check, not validated calibration:
PASS only when gap exceeds the guard; overlapping/narrow-gap distributions give FAIL and
INADEQUATE_NO_CLEAR_MARGIN with no threshold; missing evidence gives INCOMPLETE. Any candidate
midpoint threshold is explicitly **provisional, n=7**, with no runtime authority and requiring
held-out evidence. Display scores use six decimals; computation uses unrounded values.
No score/threshold is used by planner, CLICK or state machine. SHA hashes are not encryption.

Seven attempts are a pilot, not sufficient calibration evidence for production. Future validation
requires more independent same/different captures split into calibration/held-out sets, variation
in device/app version, OCR jitter, dynamic rows, rotation and structurally similar sheets. Verify
no different-state acceptance on held-out evidence; report unknown/refusal rates and distribution
overlap. Selection changes represented only by checkbox pixels may be invisible to OCR/group data.
That is permitted by the declared 1-5 same-state labels; separating menu/different sheets remains
required. Scroll-induced geometry changes can still make the primary view fail this invariance check.

## One manual seven-capture device protocol

After installation, reconnect EchoFlow accessibility if needed. Keep the same app/device/session;
avoid process restarts because history is RAM-only. In EchoFlow tap V2 - Clear fingerprint history
(RAM only) once. Do not run planner, fixture, CLICK or agent controls during this protocol.

For EVERY slot: manually arrange the target screen; return to EchoFlow; tap V2 - Capture app
screen and choose Zomato; immediately return through Recents within eight seconds; leave it
undisturbed for at least ten seconds until capture completes; return to EchoFlow. Open V2 - Compare
capture fingerprints (read only). Record that slot's ACCEPT/REFUSE and exact refusal code, complete
geometry-only mask summary, fingerprint/hash or UNAVAILABLE reason, and anchor count. This view
contains no pixels or raw labels. Do not copy the full graph/OCR labels or save image captures.
Do not automatically redo refusals. If any slot refuses, finish recording the protocol evidence;
calibration remains incomplete and a new explicitly chosen protocol would start with Clear.

| Slot | Manually arranged state |
| --- | --- |
| 1 | Open customization popup at the original scroll position/selection |
| 2 | Same popup, same position and selection; do not change anything |
| 3 | Same popup, same position and selection; do not change anything |
| 4 | Scroll inside that popup to a visibly different viewport; leave selection unchanged |
| 5 | Restore original viewport; manually change one option selection; keep viewport stable |
| 6 | Close the popup manually to the menu screen |
| 7 | Manually open a different sheet (cart or offers) |

After slot 7, open Compare and press Score 7-slot protocol. The on-device dialog computes the
7x7 matrix, per-pair components, both views/distributions and their pass/fail separation verdicts immediately from RAM.
Provide those sanitized rows to the developer; no ADB text/pixel scrape is needed. Matrix values
cannot be reported beforehand. Record device/OS/app version/date/repetitions and uncommitted build
provenance separately; no official T1-T14/B1-B3 or runtime action evidence is claimed.

## Tests

JVM coverage: normalized anchors/Unicode; digits/currency/time/count exclusion; unknown names/
mixed and overlong text; no excluded/raw text in hashes/history; stable-anchor weighting;
ID/order invariance; geometry effects; symmetry; privacy/metadata/truncation/partition rejection;
package/type and mask compatibility; bounded/resettable history; refused fingerprint unavailability;
read-only manual-only runtime integration and stale callback rejection; clear-gap/incomplete/
overlap calibration; protocol pair labels, both views and provisional n=7 reporting. Prior mask gate and buffer-release tests
remain in the full suite. Physical fingerprint reliability and mask-fix retest remain unconfirmed.


Validation on 2026-10-04: 1007 debug JVM tests passed, zero failures/errors/skips (16 new
fingerprint/classifier/history/calibration tests). assembleDebug, lintDebug and compileReleaseKotlin
passed. Two existing GradleDependency warnings remain; no lint errors. Tracked/untracked whitespace
checks passed. Source search confirms no fingerprint consumer in planner/execution/agent code.

First installation attempt: the connected Android device refused `adb install -r --no-streaming` with
INSTALL_FAILED_VERIFICATION_FAILURE (Install not allowed). The updated APK is not installed by that
attempt. The user reported accidentally dismissing the installer and authorized another attempt; no
verifier/security settings were changed.
There is no new physical fingerprint or mask-retest evidence yet.

The second authorized `adb install -r --no-streaming` returned Success. The debug APK with the
mask fix and fingerprint diagnostics is installed. No target app was opened or controlled by
the developer; the seven-capture protocol is for the user to perform manually. Distribution
values, a physical score matrix and mask-fix acceptance remain pending that device evidence.


Before-capture label correction: scorer now uses the 1-5 primary labels above and also reports the
1-3-only view. Only protocol labels/reporting, regression tests and this documentation changed;
fingerprint computation, weights, volatile classifier and capture/execution behavior are unchanged.

Label-correction validation: 1009 debug JVM tests passed, no failures/errors/skips; assembleDebug,
lintDebug, compileReleaseKotlin and tracked/untracked whitespace checks passed. The corrected
debug APK installation returned Success on 2026-10-04, before user capture. No commit/push.
No new physical matrix or separation result is claimed.
