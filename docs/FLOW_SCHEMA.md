# Domain contracts

Canonical schemas are the @Serializable Kotlin classes. Flow and RunLog are version 2.
RecordedTrace is version 2 for teaching evidence with unknown scroll direction.
EchoFlowJson uses the "type" discriminator, emits defaults and rejects unknown keys,
unknown outcomes, malformed JSON and missing required fields. Parsing is not semantic
validation. Flow and RunLog reject explicitly unsupported schema versions.

## Flow, slots and steps

Flow keeps id, name, description, targetPackage, intentExamples, slots and steps.
Slot keeps id, description, type, required, sensitive, optional choices, plus:
- demonstratedValue: optional observed parameter; omit/redact sensitive values.
- boundStepIds: IDs of demonstrated actions whose input or selection varies with slot.
- synthesis: NONE, STEPPER or SELECTOR_ROW.

NONE permits substitution into demonstrated actions only. STEPPER describes future
bounded quantity-changing actions (T5); SELECTOR_ROW describes future saved-row
selection such as Work address (T6). Empty boundStepIds with a non-NONE synthesis is
valid: those actions need not have appeared in the demonstration. A slot can bind
existing steps and also request synthesis. Neither strategy is an algorithm.

StepRole expresses purpose: NAVIGATION, INPUT, SELECTION, CONFIRMATION, VERIFICATION.
StepBinding is separately required: FIXED (no slot-driven change), SLOT_BOUND
(substitution within demonstrated actions), SYNTHESIZED (runtime-created action).
Never infer binding from role. A synthesized action must remain attributable to its
slot through its input/selector SlotReference; future planners validate provenance.

StepInput remains LITERAL(value) or SLOT(slotId). Actions remain CLICK, LONG_CLICK,
SET_TEXT, SCROLL_FORWARD, SCROLL_BACKWARD, SCROLL_UNKNOWN, BACK and WAIT. SCROLL_UNKNOWN
is observation evidence only, not an executable replay direction. Steps retain before/after
signatures and timeoutMs. requiresUserConfirmation defaults false.
Inspectable learned steps do not imply manual confirmation before every replay step.
Credential gating is mandatory independently of this flag, before every action.

## Selectors

Each Selector has rung, packageName, target NodeCriteria, optional container criteria,
anchor (criteria and SAME_ROW/NEAR relation), ordinal, fallbackHint and childIndexPath.
NodeCriteria contains optional resourceId, text and contentDescription as SelectorValue:
{"type":"LITERAL","value":"ADD"} or {"type":"SLOT","slotId":"item"}.
className and semanticRole are optional constraints. Populated criteria are conjunctive.
Container criteria must resolve uniquely in the active package; anchor and target
must be within that container. NEAR expresses a semantic relation, not an implemented
distance heuristic. Ambiguity must trigger clarification rather than arbitrary choice.

Example target: ADD button near the item slot in a menu-results container:

```json
{
  "rung": "ANCHORED",
  "packageName": "example.food",
  "target": {"text": {"type":"LITERAL","value":"ADD"}, "semanticRole":"button"},
  "container": {"resourceId":{"type":"LITERAL","value":"example.food:id/menu_results"}},
  "anchor": {"criteria":{"text":{"type":"SLOT","slotId":"item"}}, "relation":"SAME_ROW"}
}
```

For T9 use ORDINAL, a unique search-results container, target semanticRole "result",
and ordinal 0. Ordinals are zero-based among matching result nodes in container
reading order, not raw child indices. Result/ad classification and reading-order
resolution remain unimplemented design work. Rungs are RESOURCE_ID,
CONTENT_DESCRIPTION, TEXT, ANCHORED, ORDINAL, STRUCTURAL_PATH and AI_FALLBACK.
Deterministic criteria precede AI. childIndexPath is low-confidence observed metadata,
never a robust persistent identity. AI_FALLBACK may use a minimized fallbackHint;
it never permits raw text execution.

## Intent and AI contracts

FlowSummary contains id, name, canonicalUtterance, paraphraseExamples, slot summaries
and optional targetPackage. SlotSummary contains id, description, type, required and
sensitive. No steps, selectors, demonstrated values or traces enter MatchIntentRequest.
Summary strings themselves must also be minimized; shape alone does not redact them.

MATCH: {"type":"MATCH","flowId":"order-pizza","slotValues":{"item":"Margherita"}}

CLARIFY:
```json
{
  "type":"CLARIFY",
  "flowId":"order-pizza",
  "missingSlotIds":["restaurant"],
  "resolvedSlotValues":{"item":"Margherita"},
  "question":"Which restaurant should I order from?",
  "candidateFlowIds":[]
}
```
flowId is nullable when no workflow is selected. missingSlotIds also identifies slots
whose ambiguity must be resolved. Preserve known values and candidate workflows;
merge a user answer only after local validation. B3 resume is a future feature.

UNKNOWN: {"type":"UNKNOWN","reason":"No learned workflow; offer teaching"}

synthesizeFlow returns DRAFT(flow) or UNAVAILABLE(reason).
resolveUiFallback returns USE_NODE(snapshotId, nodeId, reason), ASK_USER(question),
or UNRESOLVED(reason). The latter question is a UI-resolution proposal; the future
coordinator retains run/slot state rather than treating it as a new run.
All methods remain suspend functions on AiProvider; Gemini has no networking.

## Nodes, traces and reporting

UiNodeDescriptor keeps package, class, resource ID, text, description, bounds,
capabilities, password/visibility flags and observed child path. Added fields:
inputType (Android integer), siblingTexts (minimized/redacted), parentNodeId,
focusable, selected, checked and supportedActions (Android action IDs).
Nullable observations mean unknown, not false/safe; an empty supportedActions means
observed none. Empty siblingTexts can mean omitted. nodeId and parentNodeId are
snapshot-local and must never be persisted as durable selectors.
Never store AccessibilityNodeInfo in domain state. These models carry values only.

ScreenSignature contains package/window class and candidate anchor IDs/labels.
RecordedAction and RecordedTrace retain redacted demonstration observations. The snapshot
engine now performs bounded traversal, password-classified redaction and candidate
signature generation. Signature stability is unproven; full semantic privacy filtering
and credential gating remain unimplemented.

The teaching recorder emits RecordedTrace v2 with CLICK, SET_TEXT and SCROLL_UNKNOWN.
SCROLL_UNKNOWN is the minimal additive ActionType needed because scroll notifications
alone cannot reliably establish direction. No inference from gestures/indices occurs.
RecordedAction fields are unchanged. The recorder emits structural target copies with
text/contentDescription/siblingTexts omitted, and SET_TEXT.redactedInput is [REDACTED].
Before/after signatures project real current observations to package/window/resource-ID
anchors only; labels are omitted to avoid echoing typed values. These are demonstration
evidence, not final selectors or proof of causality. Completed traces remain memory-only.

Explicit v1 traces are rejected by the v2 constructor/decoder and require deliberate
migration/review before any future import. No persisted user trace is known and no
migrator exists. Missing schemaVersion still uses the current constructor default;
future import code must require a version envelope. Existing enum values retain their
names; older consumers will reject SCROLL_UNKNOWN. Flow/RunLog versions are unchanged.

RunLog has id, nullable flowId (unknown intent), timestamps, terminalState, steps,
reason, stoppedAtStepId and optional continuation. Null state/end means active.
RunStepLog uses StepState, separate from run outcomes: COMPLETED, NOT_DISPATCHED,
ASKED_USER, STUCK, FAILED, CANCELLED. It retains timestamps, selector rung,
aiFallbackUsed and redactedMessage, and adds StopReason.

| Run state | Meaning / typical reason |
| --- | --- |
| COMPLETED | Ordinary verified completion without credential boundary |
| COMPLETED_TO_BOUNDARY | Successful completion up to credential boundary; CREDENTIAL_BOUNDARY |
| ASKED_USER | Paused execution segment; USER_CLARIFICATION or UNKNOWN_INTENT |
| STUCK | Unable to progress safely; UI_DIVERGENCE, TIMEOUT or UNRESOLVED_SELECTOR |
| FAILED | Execution failure; optionally SAFETY_BLOCK |
| CANCELLED | User cancellation; USER_CANCELLED |

CREDENTIAL_BOUNDARY refers to payment/authentication/OTP/password hand-off, with no
action dispatched on that screen. It is not a generic failure. RunContinuation holds
nextStepId and a Clarify proposal with partial slots. ASKED_USER ends a segment,
not the logical run; future resume must validate answers, current screen and safety.
Reports must never claim a NOT_DISPATCHED boundary action completed.

## Validation and migration

Before future execution validate unique IDs, referenced slots/steps, types/choices,
binding/reference consistency, package scope, unique container/anchor candidates,
nonnegative ordinals, synthesis bounds/provenance, timeouts, snapshot freshness,
supported actions, required slots and state/reason/continuation consistency.
Require boundary completion to have CREDENTIAL_BOUNDARY and a non-dispatched boundary
step; ASKED_USER for mid-flow clarification needs a valid continuation.
These semantic validators and execution behavior are deferred.

Version 1 Flow/RunLog are deliberately incompatible: selector strings become typed
criteria, Step requires binding, requiresConfirmation becomes requiresUserConfirmation,
and generic reporting outcomes split into run/step states and reasons.
There is no persistence implementation or known saved user data and no migration code.
Future imports must identify version, explicitly migrate/review or reject; never infer
binding or boundary success from old fields. Version omission uses current constructor
defaults, so a future importer must require a version envelope. Old CLARIFY payloads
also need missingSlotIds/resolvedSlotValues; providers must produce the new contract.
