# Flow and AI schemas, version 1

Kotlin @Serializable classes are the canonical schemas. `EchoFlowJson.format` uses
`type` as its sealed-class discriminator, emits defaults, and rejects unknown keys,
unknown enum/discriminator values, malformed JSON, and missing required fields.
Parsing errors propagate; future callers must stop or ask the user, never execute
partially parsed data. Markdown fences and prose are not valid AI output.

| Model | Fields / meaning |
| --- | --- |
| Flow | schemaVersion, id, name, description, targetPackage, intentExamples, slots, steps |
| Slot | id, description, type (TEXT/NUMBER/DATE/CHOICE), required, sensitive, choices |
| Step | id, action, role, ordered selectors, optional input and before/after signatures, requiresConfirmation, timeoutMs |
| Selector | rung, packageName, optional resourceId/contentDescription/text/className/childIndexPath |
| RecordedAction | id, timestampEpochMs, action, target descriptor, before/after signatures, redactedInput |
| RecordedTrace | schemaVersion, id, targetPackage, start/end epoch milliseconds, actions |
| UiNodeDescriptor | snapshot-local nodeId, package/class/resource ID, text/description, bounds, capabilities, password/visibility flags, childIndexPath |
| ScreenSignature | packageName, windowClassName, anchorViewIds, anchorLabels; not a proven fingerprint |
| RunLog | schemaVersion, id, flowId, start/end time, nullable terminalState, steps |
| RunStepLog | stepId, start/end time, nullable terminalState, selectorRung, aiFallbackUsed, redactedMessage |

Actions: CLICK, LONG_CLICK, SET_TEXT, SCROLL_FORWARD, SCROLL_BACKWARD, BACK, WAIT.
Roles: NAVIGATION, INPUT, CONFIRMATION, VERIFICATION. Selector rungs: RESOURCE_ID,
CONTENT_DESCRIPTION, TEXT, STRUCTURAL_PATH, AI_FALLBACK. Bounds are screen pixels;
child paths are zero-based. Neither is assumed stable across layouts.
Terminal states: SUCCEEDED, FAILED, CANCELLED, TIMED_OUT, BLOCKED. Null state/end time
represents an unfinished run or step, not success.

Step input is `{"type":"LITERAL","value":"example"}` or
`{"type":"SLOT","slotId":"query"}`. Sensitive values must not become literals.

## Explicit AI outcomes

`synthesizeFlow(SynthesizeFlowRequest(trace, userGoal))` returns FlowSynthesisResult:
`{"type":"DRAFT","flow": ...}` or `{"type":"UNAVAILABLE","reason":"..."}`.
A draft requires review and validation before execution.

`matchIntent(MatchIntentRequest(utterance, availableFlows))` returns IntentDecision:

```json
{"type":"MATCH","flowId":"search","slotValues":{"query":"example"}}
```
```json
{"type":"CLARIFY","question":"Which saved task?","candidateFlowIds":["search"]}
```
```json
{"type":"UNKNOWN","reason":"No supported saved task"}
```

`resolveUiFallback(ResolveUiFallbackRequest(step, snapshotId, screen, candidates))`
returns UiResolution:

```json
{"type":"USE_NODE","snapshotId":"snapshot-1","nodeId":"node-4","reason":"Matching label"}
```
```json
{"type":"ASK_USER","question":"Which item should be selected?"}
```
```json
{"type":"UNRESOLVED","reason":"No safe candidate"}
```

## Semantic validation required before future execution

Reject unsupported schema versions, duplicate IDs, unknown slot/flow references,
invalid bounds or timeouts, cross-package steps, empty/mismatched selector fields,
invalid slot values, and nodes absent from the supplied current snapshot. Require
SET_TEXT input and resolve required slots before replay. Enforce action-specific
selector requirements (BACK/WAIT can be targetless). Confirm consequential actions.
These validators are intentionally not implemented in this bootstrap; deserialization
alone is insufficient. Screen content must be redacted before AI or persistence.
