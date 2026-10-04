# V2 post-grounding overlap verification

Historical investigation. This evaluator is now an isolated optional diagnostic/fixture
helper; it does not authorize or block production CLICK. See
[V2_VISUAL_CLICK_AUTHORITY.md](V2_VISUAL_CLICK_AUTHORITY.md) for the current execution path.

The supplied physical log proves GEOMETRY_UNIQUE_MATCH followed by OVERLAPPING_ACTION
at GROUNDING. V2GeometricGrounding selected one label-matched candidate. The subsequent
V2TargetGrounding.finishGeometry check examined all safe supported clickable nodes at
the grounded node's locally derived center, including controls outside the ADD candidate
set. That check returned the refusal before dispatch or platform reacquisition.

The previous predicate excluded the grounded descriptor and all its clickable ancestors,
then refused any supported descendant/unrelated action covering the center. Thus the
reported overlapping node was a supported descendant or unrelated node under that
predicate. The existing log cannot identify which node, or establish that it aliases
the same physical action. No physical alias/root-cause identity is invented.

## Canonical identity and overlap rule

Both semantic and geometric grounding now use the same pure V2ActionOverlap evaluator
over the existing fresh canonical descriptors. There is no second platform tree walker.

An independently supported clickable descriptor owns itself. Duplicate descriptors
coalesce only with the same fresh package/path and identical complete descriptor fields,
including class, resource, text/description, bounds, state and capability set. Snapshot
IDs, parent IDs and sibling evidence are ignored as before. Action lists normalize to
a sorted distinct set so ordering/repeated capability entries cannot create a false
second descriptor. Different descriptor/capability evidence at a shared path is unresolved
identity and fails closed.

A non-actionable text/descendant/wrapper witness may resolve to its nearest unique
supported canonical ancestor covering the point. If this owner is exactly the grounded
owner, that witness does not create another action. Duplicate wrapper evidence with
the same proven owner is likewise harmless. Non-actionable wrappers never gain their
own action authority. No source text/event reads or new owner aliases are introduced.

Two independently supported nodes at different paths remain separate actions, even
when related by ancestry and even with matching resource/action sets/bounds. These
fields alone do not prove identical Android onClick behavior. No broad aliasing of
clickable Compose parent/child wrappers is justified by the available canonical data.
The old blanket exemption of clickable ancestors is removed: an independent ancestor,
descendant, sibling or unrelated owner covering the tap point still refuses with
OVERLAPPING_ACTION. Unresolved ownership/path consistency also refuses.

This may continue refusing the physical screen if its overlapping node has a separate
canonical clickable owner. The new metadata is needed to distinguish that case from
shared-owner evidence. No on-device success is claimed.

## DEBUG metadata

EchoFlowV2Click retains geometry/grounding metadata and adds:

- groundedCandidateCount: one when the overlap stage evaluated a grounded candidate.
- overlappingNodeCount: raw point-covering descriptors after removing one grounded
  descriptor representation (not all nodes at its position).
- canonicalOverlappingActionCount: unique owners represented by those remaining hits;
  this includes the grounded owner if duplicate/descendant witnesses refer to it.
- sameOwnerOverlapCount / distinctOwnerOverlapCount: witness counts classified by owner.
- ancestorDescendantCoalescedCount: non-actionable descendants resolving to the grounded owner.
- duplicateDescriptorPathCoalescedCount: duplicate descriptor representations, with action
  capabilities normalized as a set.
- finalDistinctActionableOverlapCount: unique owners other than the grounded owner.
- distinctAncestorActionCount / distinctDescendantActionCount / distinctOtherActionCount:
  relationship counts for those distinct owners.
- overlapReason: OVERLAP_CLEAR, OVERLAP_SAME_ACTION_COALESCED, OVERLAP_DISTINCT_ACTION or
  OVERLAP_UNRESOLVED_IDENTITY. Either of the last two refuses; refusal remains OVERLAPPING_ACTION.

These are counts, fixed codes and booleans only. No labels, resource IDs, paths, node IDs,
coordinates, bounds, image data, goals, raw requests/responses or tokens are logged.
Release logging remains a no-op. Geometry thresholds, planner/model/projection, run and
generation rules, 80 ms gesture, one-shot consumption and V1 implementations are unchanged.
Fresh snapshot safety, exact platform reacquisition/window/capability verification,
foreground/session/occlusion checks still run before dispatch.

## Physical retest

```powershell
adb logcat -v threadtime 'EchoFlowV2Click:D' '*:S'
```

Install the debug APK without clearing data, stop V1 sessions and start this filter.
Capture the ordinary unchanged target screen, return to EchoFlow and plan within two
minutes. Confirm the intended current ID/run/generation and NOT EXECUTED. Execute once
and return via Recents within five seconds without changing the captured screen.

Record GROUNDING/FINAL_GROUNDING or DISPATCHED lines. With a geometric winner, inspect
overlapReason and the final distinct/relationship counts. Shared-owner evidence may
proceed; distinct or unresolved evidence must refuse without a tap. Observe the actual
effect manually; COMPLETED is transport evidence only. The consumed proposal cannot
repeat. Record device/OS, app/version, date, repetition, revision plus uncommitted build
state and sanitized logs. Official TEST_MATRIX definitions/statuses remain unchanged.
