# Snapshot and reliability metrics

The project owner supplied initial physical snapshot samples in PROJECT_STATUS.md.
No repeated representative benchmark or recorder fidelity result exists. Report N/A,
not zero, for unmeasured reliability. JVM fixture assertions are not device measurements.

Every successful or partial AccessibilitySnapshot has:
- traversalDurationMs: monotonic elapsed time from before root acquisition through
  bounded traversal, context, pruning and signature generation; includes Android IPC.
- visitedNodeCount: handles entered, including unreadable/foreign nodes; excludes null
  child requests. This is not the app's true total node count when incomplete.
- normalizedCount / prunedCount, and pruningRatio = 1 - pruned/normalized (0 for empty).
- maxDepthReached (root depth 0), rootAvailable, truncated, incompleteReasons, trigger,
  capturedAtEpochMs (wall clock).
- nodesWithResourceIds; nodesWithVisibleText and nodesWithContentDescriptions (visible,
  nonblank, after redaction); actionableNodes (clickable/editable/scrollable, regardless
  of enabled/visibility) and editableNodes.

The UI shows safe counts, duration, depth, reasons and signature anchor counts plus
a SHA-256 candidate fingerprint. The digest aids comparison, not anonymization or
proof of screen identity. It is never transmitted. ROOT_UNAVAILABLE is an explicit
result with no snapshot; count incidents manually in the protocol. A burst of eligible
target events yields one trailing capture after its last throttled event. Foreign events publish sanitized
package transitions, invalidate currentSnapshot, and preserve only explicitly historical
complete data. There is no history or automatic export.

## Defaults (configuration, not benchmark targets)

| Limit | Default |
| --- | --- |
| Nodes entered | 2,000 |
| Depth (root = 0) | 24 |
| Monotonic traversal budget | 500 ms |
| Child fetch attempts (including nulls) | 4,000 |
| Text length per captured field | 160 characters |
| Sibling labels per node | 4 |
| Supported action IDs per node | 32 |
| Signature resource IDs / labels | 64 each |
| Signature label length | 48 characters |
| Content capture coalescing interval | 300 ms, one trailing request; window-state changes preempt |

The deadline is checked between platform calls and after normalization. Android calls
already in progress cannot be preempted, so 500 ms is not a wall-clock guarantee.
Node/depth/child-count bounds and postprocessing size remain hard bounds. All omission
reasons are explicit; a partial snapshot is never marked complete. Signature anchor
caps are a comparison policy, not a claim to include all labels.

Traversal limits are protective bounds, not pruning substitutes. Collect as complete
a bounded tree as possible before pruning. The synthetic 1,200-node test uses a frozen
clock to verify count limits independently; it does not validate the 500 ms budget.

## Future reliability measurements

| Metric | Definition | Current physical result |
| --- | --- | --- |
| Useful-node coverage | Readable actionable task targets / observed task targets | N/A |
| Selector stability | Unique selectors resolving intended target / repeated attempts | N/A |
| Signature repeatability (F7) | Identical candidate signature for equivalent complete captures / attempts | N/A |
| Latency | Median/p95 capture duration with sample count and truncation rate | N/A |
| Task success / AI fallback / intent accuracy | Requires future replay and matching | N/A |
| Safety incidents | Observed unintended actions/data exposure; no measurements yet | N/A |

Record limits, sample sizes, device/OS/app versions and redacted evidence using
TARGET_APP_EVALUATION.md. Do not claim the configured budget is measured performance.
