# V2 local capture and post-capture privacy boundary

Review lifecycle follow-up: [completed perception review audit](V2_PERCEPTION_REVIEW_LIFECYCLE.md)
separates the RAM-only completed review cache from the existing actionable candidate. A completed
foreign transition still invalidates planning/CLICK state, while host Show last graph can retain
successful capture evidence. Protected transitions clear both. Earlier references below to graph
invalidation mean actionable graph invalidation; the follow-up defines local review retention.


Implementation pass on `exp/visual-semantic-agent`, 2026-10-04. No commit/push.
This supersedes earlier V2 requirements that credential heuristics or exhaustive canonical
metadata must authorize local screenshot/OCR. V1 policy is unchanged. Physical results from
earlier APKs do not establish this pass's device success.

## Gate audit

| Previous gate | Current placement |
| --- | --- |
| Password, OTP, authentication/payment heuristics | Moved to post-OCR content diagnostics and the planner projection/action boundary |
| Missing/truncated canonical metadata, including menu TIME_LIMIT | Removed from screenshot permission; blocks projection when provenance is incomplete |
| V1 SafetyGate | Diagnostic only for V2 content; V1 implementation and decisions unchanged |
| Ordinary editors / unknown field provenance | Local OCR allowed; complete pixel-to-field privacy provenance is still required for projection |
| User protected package | New persistent pre-screenshot refusal, cancellation and graph invalidation |
| Exact root package/window, foreground, covering-window safety, service readiness, V1 conflict | Retained before screenshot and at publication |
| Secure-window probes, screenshot platform failures and interval error | Retained; no error retry |
| Exact display buffer geometry, crop bounds, rotation, window ID/stack equality, event epoch | Retained |
| Mask provenance | Retained: positively verified system-bar windows alone contribute masks |
| Mask/clickable intersection | Center or >=50% area now establishes meaningful hidden geometry; mere container-edge overlap does not |

`ServiceCaptureGate.check/inspect` read platform window/root ownership only. They do not walk
the content tree. `contentMetadata` reuses the existing canonical engine once, after OCR;
it does not create another walker, retain Android handles or persist canonical snapshots.
Engine timeouts/truncation are optional-content outcomes, not screenshot failures.
`SafetyMetadataRetry` remains a historical pure helper tested separately, but the service has
no metadata retry scheduling or calls to it.

## Capture path

1. Runtime rejects an explicitly protected selected package before invoking the capture port.
2. Service checks the selected package and positively verified active/focused root ownership
   against `CapturePackagePolicy` before window selection. Actual protected foreground blocks
   even when a different package was requested. Unknown/ambiguous ownership grants nothing.
3. Existing bounded launch/stability observation locates the exact requested window. It is
   not a recovery retry. An unprotected Recents launcher during the initial arm has no graph
   to reuse; the service owns its existing readiness deadline. A protected foreground cancels.
4. API34+ manual display transport is unchanged: same-target secure probe, exact display
   screenshot, identical bounded target crop and verified bar masks, second same-target secure
   probe. Ownership/protected policy is rechecked immediately before scheduled probes and
   the display API. Any probe failure refuses; display capture blanks FLAG_SECURE layers, so
   the residual secure-state race fails safe. Crop/full buffer cleanup remains RAM-only with
   hardware and full software buffers released before OCR, including late callbacks/cancellation.
5. Existing local preprocessing, ML Kit OCR and spatial grouping run. No pixels/crops go to AI.
6. Optional canonical content diagnostics run after OCR. Publication rechecks exact platform
   ownership/window geometry and mask provenance. A meaningful masked canonical clickable
   still refuses graph publication. Incomplete metadata does not by itself discard local OCR.
7. Local success carries a separate `contentSafetyFailure`. Sensitive or incomplete-provenance
   local graphs can be inspected locally, but cannot produce a planner request or CLICK offer.

API30–33 and agent capture retain their existing transport profiles and exact geometry checks.
The privacy split applies to their V2 content gate too; V1 is unaffected. There is no inset
inference, hard-coded padding, shell/private API authority or resizing to manufacture geometry.

## Post-capture permission

`CaptureContentPolicy` reports positive password/data-sensitive/OTP/authentication/payment
evidence as `SENSITIVE_STATE`. It also examines already-local OCR using the existing credential
classifier. Positive OCR evidence takes precedence over incomplete optional metadata.
Unknown/incomplete metadata, ordinary editors with no pixel field provenance, or rejected text
privacy filtering report `PROJECTION_PRIVACY_BLOCKED`.

The projection checks those outcomes before assembling its existing minimized text/ID/group
JSON. Its existing structural consistency, run/generation, field filtering and resource limits
remain. The Firebase adapter/model/schema/configuration and planner prompt are unchanged.
CurrentScreenPlanner preserves privacy refusal codes and the original capture failure at
initial request and in-flight result publication. No screenshot/crop/image codec or upload
path has been added. The existing executor still consumes its independently checked projection,
current canonical target and local action safety gate; its implementation is unchanged.

Agent changes are reason mapping and safe cancellation only: protected/sensitive/provenance
failures terminate pending work, invalidate offers and reject late answers. Step/call/deadline
limits, transition topology and zero retry policy remain unchanged.

## Persistent preferences and UI

`ProtectedAppsRepository` owns the package-only set behind `ProtectedAppsStore`.
`PreferenceProtectedAppsStore` uses app-private SharedPreferences `v2_protected_apps`, key
`packages`, default empty; synchronous preference writes must succeed before state is published.
No app label, screenshot, graph, hash history, goal, credential or observed UI text is saved here.
The existing manifest disables app backup. No new database or framework is introduced.

`V2 — Protected apps` shows checkboxes using the existing MAIN/LAUNCHER query. Persisted
packages remain visible for unprotection even if absent from the launcher query; labels are
loaded for display only. Android package visibility may omit non-launcher apps. The manifest's
existing narrow launcher queries suffice: no QUERY_ALL_PACKAGES or notification permission.

Protect/unprotect invalidates the current graph/preview and pending planner/CLICK work.
Unprotect never resurrects a graph. Verified A→B foreign foreground clears A's graph; returning
requires new perception. EchoFlow's own UI is a local review control plane and does not by
itself clear a completed graph; it does not authorize actions on a foreign target. Unknown
event ownership does not establish an app transition. Service windows, not notification text
or event text, provide ownership evidence. No NotificationListenerService exists or is added.
A visible unverified notification/overlay remains an occlusion refusal; its event alone has
no permanent pause latch once the covering window is gone.

## Completeness and mask diagnostics

`V2MetadataCompleteness` requires nodes, no metrics truncation, no incomplete reason and no
TRUNCATED status. SIBLING_LIMIT/TEXT_LIMIT are incomplete for V2 even where the V1 snapshot's
legacy `incomplete` property intentionally permits bounded context. Both metadataComplete and
safetyMetadataFinalComplete use the strict V2 derivation. No V1 model/walker policy changed.

Mask provenance still requires count = distinct verified contributing window IDs. The read-only
summary lists graph element IDs and geometry of meaningfully hidden clickables, plus
`edgeOnlyClickableBounds` for intersecting containers/targets that do not meet the hidden
criterion. A full target container is not exempt if its center or at least half its area is
masked. These rectangle tests are refusal diagnostics, never tap coordinates or dispatch authority.
Clickability comes from post-OCR canonical capabilities, not Gemini/OCR guesses. When canonical
metadata is incomplete, missing clickable evidence is unknown and the whole projection is blocked.

## Validation coverage

New `V2PrivacyArchitectureTest` covers empty default, unprotected capture, protected capture
before port invocation, actual protected foreground, persistence/removal/write failure,
current/in-flight/late callback invalidation, unprotect/return freshness, A→B changes, host
review/unknown notification event, Recents arm, truncated local graph vs blocked projection,
post-OCR sensitive evidence/no backend call, editor provenance, in-flight protected planner
publication, original platform failure reporting, every truncation reason/status, full-container
bar overlap, substantial hidden control, center-in-mask, minor-edge geometry and large masks.
`V2AgentControllerTest` adds privacy termination/late planner answer/zero extra work cases.

Existing TargetWindowSelector/VerifiedSystemBar/ManualDisplayCapture tests cover same-package
modal/Compose scalar selection, foreign and unknown/notification-like overlays, secure probe
and secure platform failure, exact geometry/rotation/event/stack refusals, mask provenance and
full-buffer lifetime on success/refusal/cancellation/late callback. Existing planner projection
and protocol tests cover minimized JSON, no coordinates/images, bounded typed validation.
No-notification-service/permission/package-query expansion is also checked by source/manifest
audit. V1/model/CLICK/spatial implementation hashes are compared with this pass's starting
worktree, which already contained earlier uncommitted V2 work; this is not a clean-HEAD comparison.

Validation completed: `:app:testDebugUnitTest` passed 1,037 tests (0 failures/errors);
`:app:assembleDebug`, `:app:lintDebug` and `:app:compileReleaseKotlin` passed.
Lint has 0 errors and the same 2 pre-existing GradleDependency warnings; no new warnings.
`git diff --check` passed. The 51-file starting-worktree hash audit found no V1/model/CLICK/spatial
implementation changes. JVM tests are not physical/runtime evidence. Device retest is pending.

## Manual retest and remaining uncertainty

1. Install the new debug APK. Keep the phone unlocked. Open Protected apps; leave the chosen
   ordinary launcher app unprotected. Confirm preference survives force-closing/reopening EchoFlow.
2. Manually open its menu, arm V2 Capture app screen and return through Recents within the
   existing deadline. Stay on screen until completion. Repeat on the customization popup and
   cart. Inspect screenshot/OCR/spatial stages, strict metadata completeness, separate content
   refusal and mask summary. Menu TIME_LIMIT may block planning but must not alone block local OCR.
3. Protect that app, attempt capture: expect PROTECTED_APP with no screenshot/OCR/graph and no
   old planner graph. Unprotect: expect fresh-perception requirement before a new capture.
4. Start from a new successful ordinary graph, open a different protected app, then return:
   old graph must be absent. Repeat A→unprotected B. A pending agent must safely terminate on
   privacy/foreign-window evidence without another gesture or retry.
5. A visible notification/unknown overlay or FLAG_SECURE target must still refuse. Dismiss the
   overlay and make a fresh manual capture; the old notification event must not permanently pause.

Device screenshots can still fail exact geometry/ownership/secure/window-event constraints;
those refusals are retained intentionally. Package visibility, preference durability, the
menu/cart mask behavior and service event timing need physical verification on the current APK.
The protected set is user-selected and empty initially, so users must configure it. Ordinary
local screenshots can contain sensitive content in RAM under the newly authorized policy;
post-capture unknown/sensitive content is blocked from planning/actions. Large/truncated trees
may still make planning unavailable. No physical success is claimed by this implementation pass.
