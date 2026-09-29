# Flow v3 and runtime contracts

Canonical definitions are @Serializable Kotlin classes in flow/FlowModels.kt. Strict
EchoFlowJson rejects unknown fields, enums and discriminators. Parsing is separate
from FlowValidator semantics. Flow is deliberately version 3; no v1/v2 migration exists.
Storage requires explicit envelope version 1 and explicit Flow schemaVersion 3.

Flow fields: schemaVersion, id, name, description, sourcePackage, canonicalUtterance,
intentExamples, semanticTaskType, slots, concreteSteps, taskTemplate, terminalCondition.
`targetPackage` and `steps` are computed source compatibility getters, not JSON fields.
ConcreteStep aliases Step. Step has id, action, role, binding, selectors, input,
expectedBefore/After, requiresUserConfirmation, timeoutMs and optional.

Actions: CLICK, LONG_CLICK, SET_TEXT, IME_ACTION, SCROLL_FORWARD, SCROLL_BACKWARD, BACK,
WAIT. SCROLL_UNKNOWN remains legacy teaching evidence and is rejected for execution.
IME_ACTION requires API 30+ supported ACTION_IME_ENTER. WAIT does not prove success.

Slot: id, description, type, semanticRole, required, sensitive, demonstratedValue,
boundStepIds, boundGoalIds, synthesis and choices. Synthesis NONE means demonstrated
substitution; STEPPER/SELECTOR_ROW requires an explicit bound goal with an allowed
realization skill. Sensitive demonstrated values or executable sensitive slot bindings
are rejected. Input is typed LITERAL or SLOT. No guessed quantity/address is allowed.

Selectors have packageName, rung, conjunctive target criteria, optional container,
anchor relation and ordinal. Values are LITERAL or SLOT. Resource IDs require a valid
resource-name shape. Containers/anchors must resolve uniquely; repeated controls are
scoped to observed parent/container and a single safe sibling anchor where available.
Ordinals are zero-based in matching canonical traversal order within a unique collection.
The compiler does not infer result/ad classification or ordinal intent from prose.
Paths are forbidden as persisted selectors. AI_FALLBACK is vocabulary, currently unavailable.
Resolver outcomes: UNIQUE, AMBIGUOUS, UNRESOLVED; no equal-confidence tie is silently selected.

TaskTemplate contains GoalNode conditions, explicit dependencies and terminalGoalId.
GoalPredicate is a typed GoalKind plus optional literal/slot parameter. Nodes contain
allowedSkills, optional, clarification and optional GoalInsertion metadata. GoalInsertion
contains beforeStepId, a structural pattern and a resource-backed scope; only same-app
replay consumes it. Validator checks insertion package/step/scope/allowlists, uniqueness, reference
integrity, acyclic dependencies, required-goal reachability, bounds and allowlists.
Compiler emits evidenced input/selection conditions, not navigation goals for every tap.
It also infers optional count/destination goals from recognized current structural groups,
with insertion before the observed step. Source replay verifies dependency predicates,
scope, one-unit numeric progress or selected/checked destination state and an absolute
30-second budget. It permits at most 20 inserted actions, never invented navigation.
Unknown goal meaning is a user question, never an invented screen sequence.

TerminalCondition is COMPLETION or USER_HANDOFF plus a reviewed structural resource-ID
pattern. Pattern labels are omitted. Signature matching is heuristic and requires physical
validation; shared IDs/dynamic screens can remain unresolved. No screen hash is identity.

AiProvider requests use minimized metadata/DTOs. SnapshotAiView contains a request-local
UUID and at most 32 safe candidates with local IDs, role, safe label/resource fragment,
parent relation and selection/check state. No coordinates or editable values. The cloud
intent adapter uses a strict flat schema and converts to MATCH/CLARIFY/UNKNOWN locally;
referenced flow/slot IDs must belong to the supplied request. Required slots, numeric
values and choices are checked again against the stored full flow.

RunLog remains version 2: finished timestamp, outcome, steps, reason and stoppedAtStepId.
A semantic goal ID may occupy the stop field. RunStepLog additionally has optional goalId
and skill; selector rung and AI fallback attribution remain available. Numeric skill
operations log separately. Transport acceptance with unverified effect never becomes
COMPLETED. Learned boundary markers are NOT_DISPATCHED. Unexpected credentials pause.
Continued execution after a mid-run question is not implemented; no continuation or
raw parameter answers are written into the recent-run envelope.

Persisted StoreEnvelope version 1 contains reviewed Flow v3 objects and at most 20
finished reports. It has no raw snapshot, screenshot, candidate set, node ID, touch path,
event, password or API-key field. AtomicFile supplies private transactional replacement.
Malformed/unsupported disk data is rejected and preserved for explicit recovery.
