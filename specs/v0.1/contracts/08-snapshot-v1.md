# RFC 08 — ReLang checkpoint format 1

Status **proposed for review** under the [snapshot policy](../../../development/decisions/05-snapshot-rfc-policy.md).
The unversioned format allows incompatible continuations and a partial write can destroy
the only durable copy. This RFC covers one execution per local file and cooperating
workers on one filesystem. The header identifies the original interpreter and frame layout.

## Contract

The [Protobuf schema](../../../relang-core/src/main/proto/resumable_state.proto)
retains the existing field numbers. Format 1 adds an execution header, integrity digest,
operation records, resolution times, signal inbox, terminal result and typed failures.
JSON carries the same values. Times are Unix milliseconds.

- Bind each execution to the exact source digest, runtime build fingerprint, backend,
  binding version and frame layout. Include an execution ID, creation time, state
  version, capture time and lifecycle. AST paths identify nested statements. Bytecode
  paths identify generated logical sites. Locals use the tagged value codec. A digest
  covers the continuation including operand slots. No VM objects enter storage.
- Preserve ordered child IDs, winner, absolute deadlines, registration order, signal
  consumption, evaluated inputs, policy and attempt evidence. A failed handle has a
  typed failure. Stable IDs maintain aliases even inside other values.
- Pending work and the continuation commit together before dispatch. Commit a send
  intent first. An outstanding intent requires reconciliation even if another branch
  wins. A negative lookup is insufficient evidence to repeat. Commit replies and signal
  deliveries before acknowledging them. Commit observations before dependent code.
- Serialize writers with a stable lock file. Compare the last read version and
  execution identity, sync a sibling temporary file, atomically rename it, then sync
  the containing directory. A losing writer must reload. Do not silently downgrade
  to a non-atomic write. The integrity checksum detects corruption, not hostile edits.

## Storage mapping

| Protobuf | JSON | Meaning |
|---|---|---|
| `ResumableStateProto.header` (5) | `header` | `snapshotVersion = 1`, backend, layout, code and binding identity, execution metadata and lifecycle |
| `checksum` (6) | `checksum` | SHA-256 of deterministic Protobuf bytes with this field cleared, displayed in hexadecimal in JSON |
| `signals` (7) | `signals` | Ordered typed deliveries with stable IDs and an optional consuming handle ID |
| `terminal_result` (8) | `terminalResult` | Root value, including a direct failure or a collection containing failures |
| `AwaitableHandleProto` (5–8) | `resolvedAt`, `operation`, `sequence`, `observations` | Resolution time, policy, attempts, branch order and winner, creation order and workflow read count |
| `AwaitableHandleProto` (9–10) | `resolutionOrder`, `cancellationRequested` | Monotonic resolution order and a best-effort cancellation request for a pending sibling |
| `LocalValue` (15–16) | `typedFailure`, `list` | Variant record with metadata and optional child cause, or an ordered sequence of typed values |

The [value codec](../../../relang-core/src/main/java/com/relang/nodes/StateValueCodec.java)
retains the original scalar, record and product tags. Timestamps and durations use
milliseconds. An awaitable reference always carries the ID of an existing table entry.
Load entries in creation order, then resolve all references. `COMMIT` represents an
internal pause after a durable observation or creation. `CHECKPOINT` and `WAITING`
return control to the caller. `COMPLETED`, `FAILED` and `CANCELED` close the owner.
An attempt with outcome `UNKNOWN` blocks progress until receipt or invalidation.
Order successes by the persisted resolution ordinal even when timestamps match.
Handles resolved by a single timer tick share an ordinal. Source position determines
the winner within that tick. A cancellation request leaves a pending sibling
available for a late reply. It never proves that an external effect did not happen.

## Compatibility and deployment

Use new files for new executions. New executions use [bytecode](../../../development/decisions/09-interpreter.md). Upgrade readers and writers
together. Reject unknown versions, mismatched identities, damaged references and
incompatible slots before running or dispatching. Unversioned files remain readable
for inspection only. Route old executions to their original build. Rollback routes
new starts to the previous build and keeps format 1 workers for in-flight executions.
Never open newer files with legacy readers. No automatic migration or fallback.

## Verification

[DurableWorkerTest](../../../relang-core/src/test/java/com/relang/nodes/DurableWorkerTest.java)
exercises JSON and Protobuf refusal, stale revisions, failure propagation and provider
reconciliation. [GoldenRecoveryTest](../../../relang-core/src/test/java/com/relang/nodes/GoldenRecoveryTest.java)
passed on both backends with one physical send, one provider effect and one consumed
result in the uninterrupted run and after each of 16 forced crashes. See the
[expected trace](../../../relang-core/src/test/resources/recovery/golden-v1.tsv)
and [golden scenarios](../conformance/03-golden-resume-tests.md). RFC approval and production rollout
remain separate decisions.

[NativeInterpreterTest](../../../relang-native/src/test/java/com/relang/NativeInterpreterTest.java)
also passes a timer and a typed approval between JVM and native workers. A second
read of the terminal checkpoint returns the committed result at the same revision.
