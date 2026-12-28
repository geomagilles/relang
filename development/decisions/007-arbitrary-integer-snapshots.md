# RFC 007 — Preserve exact integers and execution limits across recovery

**Accepted · 2026-12-28 · [Increment 013](../versions/013-integer-panic/README.md)**

The [language at 3195b86](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#integer-snapshot-compatibility)
§§3.4–3.5, 4.1, 4.3, 4.7 and [§9.3](../../specs/v0.1/relang-spec-v0.1-canonique.md#integer-resource-limits)
and [ADR 10.6](../../specs/v0.1/design-decisions.md#adr-106--separate-integer-precision-from-time-bounds)
govern this decision. The maintainer accepted the integer design in [PR #55](https://github.com/geomagilles/relang/pull/55).
Under [policy 05](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md), require maintainer
review before merging any implementation. Baseline for the contract amendments below
is `6d438f1f8908b72c299d20b7d3f4650908c9481f`.

## Recovery amendment for 013

**Proposed · 2026-12-28.** The [accepted text](https://github.com/geomagilles/relang/blob/69f30069c516d03e096167366b08b62ff0ff6fd6/development/decisions/007-arbitrary-integer-snapshots.md)
used a baseline from before increment 012. This revision incorporates the proposed
changes below for review. Approval of the original RFC does not approve the
amendment. Keep existing executions on their original contracts.

[003](003-linked-module-bundles.md) retains the module bundle identity.
Preserve [004](004-matching-build.md) build checks. [005](005-event-commit.md)
already owns StepState.operations (6) and resolution_count (7).
[006](006-execution-lifecycle.md) uses worker version 2, SnapshotHeader 13–15,
StepState 8–11 and StepRequest 7–10. Preserve these fields and their numbers.
Against `69f3006`, propose worker 3, step snapshot 4, module /7, runner /5
and ABI 2. Never reinterpret legacy bytes under the new line.

| Decision | Retained in 013 | Superseded on the new line |
|---|---|---|
| 005, queued replies | Oldest event, original acceptance timestamp, atomic consumption and outbox, fenced writer | Evaluate new work at current UTC, including on correction. Generic −2, −4 and −6 no longer authorize correction. Require a proven invalid reply. |
| 006, blockers | Engine enforces every active blocker. Ordinary updates cannot clear ResourceLimit. | Explicit validated migration may clear only the breaches it resolves. |
| 006, cancellation | One durable closure with required cancellations and surviving evidence | A separate control record replaces in-place flag growth in the charged checkpoint. |

### Correcting an invalid reply

Keep `correctNext` for the step runner. Require an open owner, a reply at
the head of the entire pending queue and an unresolved, unreserved operation.
In 013 only the generic result contract below applies. Leave stricter binding
validators to 037. On both validation-only and normal delivery the engine checks
a correlated reply against the same wire and self-contained value rules used
by the host after closure. For example, a nested handle reference violates
the contract. First validate the outer frame, checkpoint and operation identity.
At intake and again before processing a queued delivery, the host checks the
ledger and reservations under the writer lock. Before decoding the reply value,
reject unknown or settled operations and deliveries competing with a reserved
input. Record REJECTED_COMPLETION on the duplicate without calling the engine.
Retain evidence. Never create OutcomeUnknown or mark a duplicate correctable.
An exact duplicate can be acknowledged idempotently. Pass only the reserved
input itself or a pending unreserved operation to the engine. The engine
independently checks operation identity and settlement in StepState. It cannot
see host reservations. Only a pending unreserved operation can yield invalid_reply.

For verified deliveries compare final status and the deterministic Protobuf
LocalValue produced by the pinned adapter. Ignore delivery ID, signature and
transport timestamps after authentication. Compare within one attempt, or
across attempts covered by the same deduplication guarantee. Distinct attempts
allowed by repeatable may legitimately differ. Keep the durable outcome.
For a reservation or settlement without a receipt use its stored Completion
(status from success or failure, plus canonical value). If the attempt cannot
be identified for repeatable work, retain late evidence without inferring a
contradiction. Never use a rejected conversion as the reference value.
Under proof, compare attempts with their own fencing evidence. A verified
success from a fenced attempt contradicts its fenced entry regardless of a
later attempt's result. Apply the same dispute rules to that pair. A verified
no-effect failure from that attempt is consistent with the fence.

A provider disagreement is operation evidence, separate from a corrupt local
reservation. Retain each conflicting verified delivery under its own ledger
sequence and input ordinal even on delivery ID reuse. Expose the operation ID
and conflicting ordinals through describe. Apply these rules under the lock.

- Once reserved or settled, keep that decision and reject only the competing
  delivery with reason RECEIPT_CONFLICT. Never replace the durable result.
- Before any reservation, mark all conflicting receipt inputs rejected with that
  reason, clear correctable and keep the operation outstanding for §9.2
  reconciliation. Do not select by arrival order, retry, time out or infer a
  successful cancellation. Record OutcomeUnknown for a live owner. Require
  authoritative reconciliation covering both receipts before reserving a result.
  An ordinary redelivery cannot resolve the dispute.
- After any closure retain the evidence and any outstanding dispute in the
  ledger. Cancellation records a request only for a disputed operation. No
  workflow reentry and no new owner fault. Unrelated surviving work after
  Completed remains eligible. The conflict is visible via the rejection reason
  even after the operation is reconciled.

A disputed operation has RECEIPT_CONFLICT inputs and no prior reservation,
settlement or covering reconciliation. Until resolved this rule overrides the
ordinary resolution, fencing and closed-owner paths. Retain redeliveries as
evidence without clearing uncertainty. A standalone fence never settles a
dispute. Only a reconciliation entry can authorize the final outcome. Its body
is deterministic Protobuf Reconciliation with repeated uint64 evidence = 1
(sorted unique ledger sequences of all disputed receipts and fences), Completion
outcome = 2 and bytes provider_proof = 3. Require a final success or failure for
the same operation. The pinned adapter must verify an explicit provider verdict
binding the execution, operation, every disputed artifact digest and the canonical
outcome, covering every attempt with a possible effect. A normal receipt is
insufficient. Without such proof keep the dispute outstanding and permit owner
cancellation. Provider-specific verification belongs to increment 038.

Under the lock recheck coverage and revision, validate the outcome and enforce
quotas. Atomically append reconciliation and either reserve its ordered reply
for a live owner or append a terminal entry for a closed owner. Use delivery ID
`reconciliation/<sequence>`, canonical Completion bytes and a resolution entry
for the live input. Clear only the associated uncertainty. Preserve the verdict
and proof as external evidence on quota refusal without committing resolution.
Revalidate on migration. Never settle twice or reopen a settled dispute.

Isolate the bounded value bytes before decoding. A malformed or noncanonical
LocalValue within that boundary also yields invalid_reply. Preserve those exact
bytes for validator replay. An ambiguous boundary or invalid outer request stays
a request error (−2). An invalid frame or corrupt checkpoint never authorizes
correction. Keep valid values that exceed quotas on the ResourceLimit path.
A guest error qualifies only with independent proof of a contract violation.
Perform that check before guest execution. Never infer invalidity from −4.
A valid reply triggering a language panic commits Panicked under the panic RFC.

Use exclusive StepResponse string field 8 `invalid_reply` with a stable reason
code and no payload. Store that reason in Input.correctable on the affected
pending input even behind the head. Input.original stays null until correction
commits. Both fields default to null. Retain the original bytes and report the
reason and operation through describe. At the head, stop automatic replay and
later workflow events. Continue evidence collection, validation and cancellation.

Distinguish two cases for a sent action.

- Without verified evidence of completion, invalid_reply atomically creates or
  preserves OutcomeUnknown. Follow normal reconciliation with a fresh delivery
  ID. No correction can clear uncertainty or turn an unverifiable result into
  a success.
- A host adapter can mistranslate an independently verified provider receipt.
  Require a durable receipt entry containing the original provider result,
  matching execution, operation and attempt IDs, delivery identity and final
  status. Pin the adapter implementation by Action.adapterSha256 (nullable lowercase
  SHA-256 hex of the complete adapter artifact, null disables correction).
  Require the exact artifact on restart, including after closure. It must
  authenticate the receipt and reproduce
  the correct conversion. Record the receipt sequence as Input.receipt (nullable
  count, null by default). Only this local conversion error permits correctNext.
  It creates no uncertainty. Never clear a pre-existing OutcomeUnknown this way.
  Protect the operation from timeout and repeat sends while the receipt awaits
  conversion. Include it in tick exclusions. Without a qualified adapter use
  reconciliation exclusively.

Under the writer guard compare generation, revision, operation ID, delivery ID
and exact original bytes. Reproduce the same validator rejection without effects.
Require a replacement equal to the verified conversion for the same operation
and validate it again. Refuse on any blocker, fault, reservation, successful
original validation or different error. Atomically consume the corrected reply at
its original ordinal with the continuation, settlements and commands. Retain
the old body in Input.original and the new one in body. Clear correctable.
A failed attempt keeps the original pending and publishes no commands. Preserve
any required host diagnostic. A committed result cannot be corrected.

When reserving or settling an outcome, atomically retire **all** other pending
invalid replies for that operation anywhere in the queue, including on a verified
verdict, no_effect, timeout or effective cancellation. Mark them rejected, copy
correctable into rejection, clear correctable and keep the evidence. Do the same
when fencing invalidates the attempt before a safe retry. These host dispositions
do not execute guest code. Apply the receipt conflict rules above before retiring disputed inputs. On owner closure move any pending receipt to closed-owner
validation and never invoke correctNext on a closed owner. Use the same verified
conversion and generic validator to settle the receipt without guest entry.
The receipt takes precedence over an owner cancellation request.

### Engine enforcement and cancellation

For the new line the engine's durable state comprises the immutable checkpoint
or start plus the selected manifest. The manifest owns current lifecycle,
blockers and cancellation decisions. Embedded fields describe the last checkpoint.
Pass the engine a mandatory projection of the selected generation and revision,
including active blocker IDs, closure and canceled operation IDs, before any
transition. For step snapshot 4 add required StepRequest field 16 (Control)
with uint64 generation (1), uint64 revision (2), repeated string blocker_ids
(3), string lifecycle (4), repeated string canceled_operation_ids (5) and
optional string fault_code (6). Sort ID lists uniquely. The host builds Control
from the locked manifest, including on deferred start.
For pre-admission validation send start with validate_only = true (14), no
StepState and no defer_start. Return only validated = true (StepResponse 6)
on success, or a request error or rejection diagnostic. Use generation and revision zero, Running,
empty lists and no fault under the start lock. Execute no guest code. Refusal
creates no root. After successful validation commit the same validated start bytes as the durable
start record under the lock. Execute only from that record with validate_only
cleared. Reject any changed start arguments. Persist the admitted start with positive generation and revision
before evaluation. On step snapshot 4 reject legacy StepRequest fields 7, 8
and 10. Host cancellation and blocker updates go through manifest transactions.
Keep their original numbers reserved for legacy readers. The engine rejects guest
entry on any blocker, fault or closed lifecycle. No raw checkpoint-only resume.
Both worker and runner validate the projection against the locked
manifest. Stale, missing or inconsistent control state fails closed.
Bind the loaded checkpoint to the manifest Ref. After validation, overlay the
current blockers and cancellation flags in memory for scheduling. Never feed an
old embedded blocker back into the authoritative manifest after migration.
Reject caller-supplied overrides.
Continue to permit control operations and independent reconciliation.

Ordinary set_blockers and manual resume cannot remove ResourceLimit. Only the
migration transaction below can install a successor projection with fewer
resource blockers. Revalidate every retained input and never clear unrelated
blockers. Cancellation commits Canceled, archives blockers and records all
required cancellation requests in the same manifest revision outside S. Reserve
control storage before admission. Do not require a replacement StepState or
snapshot even when S is full. A crash selects either the complete previous
revision or the complete closure. Old cancellation flags can never reopen work.

## Why gate even small snapshots?

A suspended addition can have two small operands and still change its next command.
Adding one to the signed maximum could wrap on a legacy build, panic under checked
arithmetic or succeed under exact arithmetic. Reading every byte successfully proves
nothing about that next transition. Assign a new `codeVersion` for the numeric and time
semantics even with unchanged source. Keep exact module, binding, backend, layout,
continuation and execution identity checks independent of format admission.

## Proposed amendment to [08](../../specs/v0.1/contracts/08-snapshot-v1.md)

Use worker `snapshotVersion = 3`. Preserve existing numbers and meanings except for
the widened domain of source Int. Add these fields to the baseline schema.

```proto
// LocalValue, inside the existing oneof
bytes big_integer_value = 17;

// OperationProto
IntegerProfile spawn_profile = 9;

// Dispatch
IntegerProfile spawn_profile = 4;
bool is_spawn = 5;

// SnapshotHeader
IntegerProfile integer_profile = 16;

message IntegerProfile {
  uint32 accounting_version = 1;
  uint64 magnitude_bits = 2;
  uint64 numeric_input_bytes = 3;
  uint64 snapshot_bytes = 4;
}
```

All four IntegerProfile fields are mandatory by validation. Use accounting version 1 and positive
finite counts. JSON uses `header.integerProfile` with `accountingVersion` equal to 1
and `magnitudeBits`, `numericInputBytes`, `snapshotBytes` as unsigned decimal strings
without leading zeros. Cover the profile and all values with the existing deterministic
Protobuf checksum rule, including for JSON. Preserve revision checks and the store's
atomic commit barrier. Never derive a missing field from a worker default.

| Int range | LocalValue | JSON at a typed value position |
|---|---|---|
| −2⁶³ through 2⁶³ − 1 | Existing int64 long_value (1) | Bare canonical decimal integer, no plus, redundant zeros, negative zero, fraction or exponent |
| Outside that interval | Field 17, minimal signed big-endian two's complement | Object with exactly one key `"$int"` and the same bytes in lowercase hex, two digits per byte |

| Value | Field 17 payload in hex |
|---|---|
| 2⁶³ | 008000000000000000 |
| −2⁶³ − 1 | ff7fffffffffffffff |
| 2⁶⁴ − 1 | 00ffffffffffffffff |
| 2⁶⁴ | 010000000000000000 |

Keep compact values to avoid per-value growth in common frames. Hex costs two bytes
per octet but avoids large decimal conversions. A bare JSON number for every Int risks
rounding in generic readers. Reject empty, redundant sign, compact-in-large, out-of-range
compact, duplicate, mixed and unknown variants. Check raw tokens, wire types, minimal
varints and lengths before a map, oneof or narrowing conversion can hide invalid input.
Bound lengths against remaining bytes and the profile before allocation. Reject a large
payload longer than floor(B/8) + 1 bytes, then check exact magnitude.

Apply recursively to locals, suspended operands, captures, containers, signals, command
arguments, replies, outcomes and terminal results. Extend [001](001-typed-function-and-signal-compatibility.md)
to recognize both Int representations under the same declared type. No implicit Float
conversion. Keep `json_text` distinct. An ordinary Json object containing `$int` stays data.
Preserve exact decimal tokens inside Json across all transports, including fractions.
Use the language decimal rendering of computed Float values on insertion and reject
nonfinite insertion by panic. Never route incoming decimal text through binary64.

Keep Duration and Timestamp as signed 64-bit milliseconds. Validate before narrowing,
retain committed deadlines, and keep metadata counters in their original domains.
Check exact time results against time bounds, including scaling by large Int. Strict
overflow panics and a defined safe variant returns absence. Neither widens time.

## Admission and accounting version 1

Persist the profile with the durable start before first evaluation. Validate module
requirements, including every literal, against it before accepting a root. Retain the
original numeric token lengths in compiled metadata. Bind the selected snapshot codec
to the execution in the store and forbid implicit transcoding.

| Limit | Charge and enforcement |
|---|---|
| B | Bit length of the absolute value of each language Int, zero for zero. Check both signs and each evaluated intermediate, including parse and cast results. |
| N | UTF-8 bytes of each whole numeric token or supplied parse string before stripping signs, separators or zeros. Count exponent spelling once. Persisted Int bytes and profile fields are internal encodings, never new parse inputs. |
| S | Entire uncompressed encoded snapshot in the pinned codec, including framing within the snapshot, header, checksum and embedded commands. For the step store count the canonical StepResponse containing only state and new commands, including its eight-byte frame. Exclude external delivery logs and host control records. |

Use deterministic writers, compact UTF-8 JSON with fixed field order, sorted map keys
and deterministic escaping, or deterministic Protobuf. Preflight or stream into a capped
sink including final checksum size. Check stored lengths under a trusted admission
record before decoding and verify embedded limits match it. Bound exponent expansion,
temporary arithmetic and decode work. Refine uncertain estimates before refusing a
result, for example zero times a huge in-budget factor. A folded expression must
preserve checks at the original evaluation points. Skip arithmetic in untaken branches.
An oversized literal still fails compilation. An evaluated `(2⁶⁴ − 1) + 1 − 1` breaches
B = 64 at the addition even if folded. A safe operator cannot turn exhaustion into absence.

Capture the parent's profile and validate arguments before committing a spawn intent.
Require `spawn_profile` (JSON `spawnProfile`) exactly when OperationProto.kind is
`spawn` or the corresponding Dispatch has `is_spawn` set (JSON `isSpawn`). Require
agreement between the two copies and retain the original in every outbox and retry.
Use that profile on delayed admission and every retry. A worker unable to honor it
retains the intent for compatible placement. A default change affects new roots only.

## Host manifest v1

Use a separate UTF-8 JSON object per execution. The following closed records specify
keys and types. All keys are required, `?` allows null, brackets denote ordered lists.
Reject duplicate keys, unknown versions and inconsistent references before dispatch.
Use the profile JSON defined above. Counts and sequence numbers are canonical unsigned
decimal uint64 strings. Ref addresses immutable bytes by lowercase SHA-256 hex.
Validate byte count and digest before use. Store the manifest itself as an immutable
blob and atomically replace a pointer containing its Ref.

```text
Manifest {format:"ReLang-host/1", executionId:string, codeVersion:string,
          generation:count, revision:count, codec:"json"|"protobuf"|"step",
          profile:IntegerProfile, start:Ref, checkpoint:Ref?, lifecycle:string,
          cursor:count, inputs:[Input], ledger:[Entry], blockers:[Blocker],
          archived:[Blocker], runner:Runner?, outbox:[Command], fault:Fault?,
          actions:[Action]}
Action   {operationId:string, actionType:string, actionName:string, timeout:millis?,
          createdAt:millis, deadline:millis?, policy:Policy, intent:Ref, resultContract:Ref,
          bindingId:string, adapterSha256:string?}
Policy   {attemptLimit:count, delays:[millis], repeat:"proof"|"deduplicated"|"repeatable",
          guarantee:Ref?}
Fault    {code:"PROGRAM_FAILED"|"INTEGRITY_FAULT"|"TRANSPORT_LIMIT", inputOrdinal:count?,
          transportBound:count?}
Runner   {format:"ReLang-runner/5", snapshotFormat:count, moduleSha256:string,
          original:Runtime, last:Runtime}
Runtime  {abi:count, version:string, librarySha256:string}
Command  {ordinal:count, operationId:string, body:Ref, acknowledgedAt:millis?}
Ref      {size:count, sha256:string}
Input    {ordinal:count, kind:"signal"|"match"|"reply"|"child"|"tick"|"resume"|"no_effect",
          acceptedAt:millis, ledgerThrough:count, operationId:string?,
          deliveryId:string, body:Ref, state:"pending"|"buffered"|"consumed"|"rejected",
          rejection:string?, correctable:string?, original:Ref?, receipt:count?}
Entry    {sequence:count, operationId:string, kind:"attempt"|"cancel"|"evidence"|"receipt"|"reconciliation"|"resolution"|"fenced"|"terminal",
          body:Ref}
Blocker  {id:string, reason:"ResourceLimit"|"OutcomeUnknown"|"InvalidPolicy",
          operationId:string?, deliveryId:string?, diagnostic:Diagnostic?, policy:PolicyError?}
PolicyError {family:string, operation:string, setting:string, location:string?}
Diagnostic {kind:"bits"|"input"|"snapshot", bound:count, location:string?,
            disposition:"reject"|"retain"|"suspend"}
```

For step executions require Runner inside the manifest from admission onward and
forbid it elsewhere. Require snapshotFormat equal to "4". Report
UnsupportedSnapshotFormat for a missing or unknown format before decoding
state, executing guest code or dispatching, independently of module identity. This nested record replaces the standalone runner /4 file.
Use lowercase hex digests of the complete module and library. Pin the original ABI,
version and library identity before the first call. Initialize last to original and
update it atomically on each committed runtime result. Select and verify archived
artifacts under contract 10 before retry, including when checkpoint is null.
The live manifest profile is authoritative. After authorized migration keep original
start and input bytes as evidence. Rebuild requests from their original event, ID,
arguments and event metadata with the successor profile and validated successor state.
Rewrite profile copies in the migrated checkpoint and recompute framing and checksums.
Never rewrite captured spawn profiles or historical commands.

Use the §3.5 lifecycle names, including Suspended. A null checkpoint selects the
durable start. The cursor allocates the next unused ordinal. Process the lowest pending ordinal,
skipping buffered, consumed and rejected records. Never drop buffered signals. Require operation IDs on replies and child outcomes.
Use canonical signed decimal int64 strings for milliseconds. Under the host lock
assign an ordinal and acceptedAt to every event before evaluation, including while
blocked. Persist each timer or action deadline tick with its firing time as acceptedAt
and an empty body. Capture ledgerThrough on every input as the last committed
ledger sequence (one-based, zero for none). Evaluate due operations at the tick's
recorded time under the existing tie rules using only that immutable ledger prefix
for delivery eligibility. In particular, skip charges uncertain at that point even
if later evidence proves success. Keep the entire ledger for live dispatch safety,
reconciliation and closure. Never rewind it. Commit external evidence
and its ordered input together. Evidence alone never counts as resolution.
Use the same empty body for explicit resume events. Retain the original transport
bytes for other inputs and start, keyed to the execution build. Process events by
ordinal, never by wall clock on recovery. Retry an interrupted event with its original
event metadata before any later workflow event, even after migration. Independent evidence
and host cancellation can still commit. Before the first checkpoint retry the start
first. Answer resume on ordinary pending waits, blocked or closed owners without enqueueing
workflow events. Revalidate repaired policies separately. Enqueue explicit resume
only for a ready explicit checkpoint.

Signal acceptance creates a buffered record immediately. Under the same lock, when
delivery is allowed, append one pending match with its own time and ordinal, the
receive ID as operationId, original signal deliveryId and ASCII signal ordinal as body.
Keep at most one pending match. Select FIFO pairs across eligible channels by oldest
signal ordinal and then receive creation order. Check again at the head under §§6.6–6.7
and 9.2. If withdrawn or no longer eligible, reject just the match as stale and leave
the signal buffered. On success atomically consume both with the resumed step.
On exhaustion retain both unchanged. Recheck after each commit and on recovery,
deferring new matches while a ready continuation awaits reconciliation. No later
input may pass an interrupted match. Close delivery on owner closure.

After successful frame, module and checkpoint validation, an explicit
EventRefused response rejects an engine input. The invalid_reply alternative
above keeps the invalid reply pending. For EventRefused commit rejected with its
reason, preserving the checkpoint, evidence and outbox.
Only rejected entries have a rejection string. Skip them on restart and allow the
next valid input. Keep corrupt state, framing errors, incompatible workers and
transient failures outside that path. They never authorize skipping pending work.
In particular, INVALID_REQUEST never permits dropping a reply. Stale signal matches
are host scheduling decisions made before engine entry.

Validate correlated results against the outstanding operation, signature and
self-contained value rules independently of running workflow code. For live uncertain
operations use a validation-only call even while blocked. Add StepRequest bool
validate_only = 14 for completions and pre-admission starts and exclusive StepResponse bool validated = 6
(true only, no state or commands). For completions this call may also return invalid_reply, EventRefused or a
retention diagnostic. For live owners only a positive validation with verified provider evidence
permits committing a resolution entry referencing the pending input and clearing
that operation's uncertainty. Fence the commit against the validated revision.
At that point reserve the outcome for the operation. Prevent timeout, repeat sends
and competing results until ordered consumption. Include reserved IDs in the tick
exclusion list. Apply earlier ticks against their original exclusions. A rejected
unverified result for an unresolved send leaves or creates OutcomeUnknown. Keep
the evidence, accept a corrected result under the same operation ID with a fresh
delivery ID and repeat validation. Never reopen an already settled operation.
An engine refusal of the reserved input itself for a still-pending operation is an
integrity fault. Stop with the input retained, never silently discard the reservation.

For verified proof of no effect and fencing of all prior attempts, append a ledger
entry of kind `fenced` with the proof bytes and clear the corresponding uncertainty
atomically. For a pending action owned by a live or successfully Completed execution choose the first applicable outcome at
that commit, in this order.

1. Recorded cancellation selects ActionCanceled even if overdue.
2. An elapsed deadline selects ActionTimedOut even if attempts are exhausted.
3. No remaining attempts selects ActionFailed (the corresponding terminal family
   failure for other providers).
4. Otherwise return to dispatch subject to every §9.2 safeguard.

For cases 1–3 append exactly one pending no_effect input in that same commit.
Store the operation ID, next ordinal, proof acceptance time, post-proof ledger
position and delivery ID `fenced/<sequence>` in a host-only namespace keyed by
the fenced entry sequence. The body is deterministic Protobuf NoEffect with
string operation_id = 1 and LocalValue failure = 2 (typed failure field 15, with the untyped exhaustion exception below).
Add NoEffect as StepRequest event field 15. The host supplies the complete
[declared failure](../../specs/v0.1/relang-failures-proposal.md), including
FailureMeta with original identities and decision time. Both engines validate
and preserve every field. Reserve the outcome until ordered consumption.
Never retry or append a competing timeout tick. Deduplicate by fenced attempt set.

Persist Policy inline in the same UTF-8 JSON. Require a positive total attempt
limit and either an empty list for all-zero delays or exactly one nonnegative delay before each subsequent attempt, indexed
by attempt number starting with attempt two. Anchor delays to the preceding
attempt's persisted started_at. Never reset a budget on restart or closure.
Default to one attempt, empty delays and proof. Proof requires verified absence
of effect and fencing. Deduplicated and repeatable require an immutable reference
to the exact provider agreement bytes authorizing the corresponding §9.3 condition
for this action and delivery window. Require null for proof. Refuse an unsupported
agreement before dispatch. Preserve all independent §9.2 restrictions.

For 013 the untyped dispatch helper uses the evaluated action string verbatim
as Dispatch.action, OperationProto.name and actionName. Both engines and the
host use the fixed actionType `dispatch`. No compiled action registry is required.
The engine owns live action deadlines. Supply configured overrides in repeated
StepRequest field 11, message ActionTimeout with string action_name = 1 (exact
runtime action name) and optional int64 timeout_millis = 2. Match by string
equality without normalization. Missing name or absent duration means no deadline.
Reject duplicate keys before execution. Use them only for new work.
For a new action use now_millis as createdAt. Check the duration and exact sum
before creating a REQUEST handle. Return PolicyError on invalid settings or overflow,
discarding the whole candidate. Store the absolute value in OperationProto.deadline
and add optional int64 timeout_millis = 10 to OperationProto. Presence distinguishes
a real deadline, including zero, from no deadline. Preserve action binding identity
in OperationProto.name. Return matching optional int64 timeout_millis = 6 and
optional int64 deadline_millis = 7 on Dispatch, both absent for no deadline.
The host checks these against the request, committed Action and checkpoint where
present before publication. Tick resolves eligible due REQUEST handles, including
unsent ones, using the saved fields to produce the complete ActionTimedOut.
Add repeated Completion settled_actions = 7 to successful StepResponse only.
Return every newly resolved external action, including each tick timeout in
resolution order even if its handle is discarded or the same step closes the owner.
Check unique, known pending IDs and valid outcomes. The worker collects the same
list before discarding unreachable handles. Commit one terminal ledger entry per
settlement atomically with the step, before applying closure rules. That entry
retires the corresponding outbox work permanently, independently of acknowledgment.
Use the terminal ledger for publication, closure and describe even after restart.
Remove field 7 including all its tags and lengths before computing S and storing
the checkpoint. Recompute the frame length. Keep settlements in the external ledger
in the same atomic commit. Cap the entire transport response independently at
2³¹ − 1 bytes including framing (positive ABI length). Preflight this bound with
checked arithmetic. On transport overflow return ABI 2 code −8 (JVM TransportLimit)
without committing any candidate. Atomically quarantine the original state and input under fault code
TRANSPORT_LIMIT with the triggering ordinal (null for start) and transportBound
"2147483647" (null for other faults). Return that bound on describe and manual
resume across restarts. No transport on this line can lift the cap. A profile
increase cannot clear it. Only cancellation ends quarantine on this line. Never charge delivery evidence to S or report this as a language failure.
Apply the same exclusion to worker ledger entries.

Worker `request(name, argument, attempts, timeout)` uses actionType `host` and
the evaluated name as actionName. Use its evaluated attempt count and Duration,
independent of step overrides. Require a nonblank name, 1 through 2147483647
attempts (the existing OperationProto int32 domain) and positive timeout.
Validate the exact count before narrowing. Check language quotas first. Invalid
program arguments or signed millisecond overflow at creation panic at the call
before committing a handle. Only deployment errors use InvalidPolicy. Preserve
the worker's zero retry delays and proof requirement. Encode all-zero delays
as an empty list for any attempt limit, avoiding allocation proportional to a
large count. Preserve typed ActionTimedOut and ActionCanceled with host identity
and typed ActionFailed with HostError(reason = "Retry budget exhausted") on
exhaustion, including after closure. The untyped exhaustion exception applies
only to step dispatch.

Commit the exact absolute deadline with the intent, alongside createdAt and
the original timeout. Both deadline and timeout are null together when absent.
Validate the checked sum at creation under §9.3. Never derive the deadline from a
send, restart, proof or replay time. Use the persisted deadline for all comparisons,
including surviving work after the checkpoint no longer contains its handle.

Keep a mandatory immutable descriptor for each committed external action in the
manifest. Use the qualified binding and captured policy at intent creation.
Record the effective cancellation reason code in the cancel entry body as UTF-8.
Use actionType and the required actionName from the descriptor, canceledAt from the
decision time and the recorded reason for ActionCanceled, the original timeout
duration for ActionTimedOut and (for future typed bindings) the binding's typed ActionError from verified
attempt evidence for ActionFailed. For typed providers require a reviewed family mapping and complete
error evidence before enabling a binding. Never fabricate missing fields.
Spawn profile capture is covered here. Child dispatch and pre-admission exhaustion
are deferred to 042. Require a reviewed mapping there before enabling it, including
FunctionCanceled and FunctionTimedOut and the case where no child exists to supply
a FunctionFailed cause.

Recheck eligibility under the lock before each send. Apply the decision whenever
an unresolved action has no uncertain attempt or reserved result, including before
its first attempt and after case 4. A cancellation preventing dispatch commits
case 1 atomically with the cancel entry. For a live owner use the same no_effect
input with delivery ID `cancel/<sequence>` from that entry. A live deadline uses
the ordered tick. A Completed owner's scheduler checks deadlines at expiry,
recovery and before sending and commits case 2 directly as a terminal entry when
due, even for an unpublished action. Serialize these decisions by revision.
Exactly one reservation can win. Respect earlier ordered events and never replace
a committed outcome.

For Completed owners keep surviving actions and spawns eligible under §9.2,
including retry under case 4 with the original budget and admission order.
For cases 1–3 on a Completed owner, replace the pending input with a terminal
ledger entry carrying the selected failure as a Completion. Never run closed code.
Failed, Canceled and Panicked owners permit no fresh attempts. Record the effective
cancellation at closure (reason `owner` if closure caused it). For each unreserved
pending action with no possible outstanding effect, atomically record a terminal
ActionCanceled entry with that reason. When uncertainty remains, retain evidence
and defer this decision until fencing proves no effect, then commit that same
terminal entry with the proof. A verified actual outcome prevails over a mere
cancellation request. Exclude terminal entries from outstanding work on describe.

For all four closures use deterministic Protobuf Completion as terminal entry
body, with the original operation ID and a complete typed success or failure.
Store intent as deterministic Dispatch bytes. Worker requests build the same
message from handle ID, request name, argument and saved deadline fields, even
with an empty worker outbox. Bind each Action to its route and exact operation
name using bindingId equal to actionType followed by "/" and the unmodified
actionName. Reject a mismatch with the retained intent or archived route. Require
both intent and resultContract as independent size and digest references. For
013 resultContract references exactly the ASCII bytes `ReLang-dispatch-result/1`
(step) or `ReLang-request-result/1` (worker) without a newline. This admits any self-contained
LocalValue accepted by the untyped completion API, recursively excluding handle
references, with identical wire, integrity and resource checks at any lifecycle.
Check both references and their digests on creation and recovery. Typed action
families, provider-specific ActionError mappings and compiled result descriptors
require a separately reviewed extension in 037. Until then use the existing
dispatch failure_message for a verified provider failure, preserving its supplied
text. For exhausted untyped attempts use failure_message field 12 with the fixed
local diagnostic `Dispatch attempts exhausted` when the proof supplies no message. Do not invent a typed ActionError. A closed owner uses the
retained binding validator against this descriptor and intent, independently of
StepState. Do not call validate_only on terminal state. Verify correlation,
evidence, transferability, type and resource limits before accepting a late result.
On success atomically record the terminal entry, consume its input, clear that
uncertainty and retire publication. Preserve rejected or oversized evidence and
diagnostics without reopening the owner. Never schedule another send for an
operation with a retained outcome. Deduplicate terminal entries by operation ID.
In the closure transaction transfer every reserved success or failure to this
same form, marking its input consumed by the host before processing unreserved
work. Apply the closed validator to queued unvalidated results as well as later
arrivals. Retain the original immutable workflow outcome throughout.

Keep acceptedAt for ordering evidence, tick firing and decisions about existing
deadlines. Never replace it on retry or correction. For every evaluation attempt,
including a corrected or retried reply, sample the executing machine's current
UTC clock for now_millis, now() and creation of new work. Preserve captured
values and all committed deadlines. This supersedes 005's reuse of the original
event time for evaluation on the new line only.
Ledger entries are append-only in sequence order. Use deterministic AttemptProto
for attempts and the recorded reason code for cancellation requests. Ordinary evidence holds raw provider bytes
and cannot authorize correction. A resolution references an input by ASCII ordinal.
For kind `receipt` the body Ref addresses deterministic Protobuf Receipt bytes.

```proto
message Receipt {
  string execution_id = 1;
  string operation_id = 2;
  string attempt_id = 3;
  string delivery_id = 4;
  string final_status = 5; // "success" or "failure"
  bytes provider_result = 6;
}
```

Require every identity and status exactly once, with nonempty strings. Use
the exact original provider bytes, including any authentication evidence.
Use canonical proto3 omission for an empty bytes value. Match the manifest,
ledger entry, recorded attempt and input before trusting a receipt. Commit
the verified receipt and its input reference together. Recheck the digest,
identities, status and adapter verification on restore. Refuse mismatches and
retain evidence. With a missing or different adapter do not convert, redispatch
or infer cancellation. Resume validation only with the pinned artifact. Persist evidence
before recording a verified resolution. Refuse counter overflow without wrapping.

For step executions atomically append each new Dispatch as a deterministic Protobuf
blob reference in creation order to the manifest outbox with the successful checkpoint.
Use increasing ordinals and unique operation IDs. Retain prior entries across checkpoint
replacement. Never merge them into the next response. The outbox is authoritative
for publication, even if a checkpoint still contains the original commands. Commit
provider acknowledgment by setting acknowledgedAt once, separately from workflow
completion. Recover unacknowledged entries with the original arguments and consult
attempts, outcomes and cancellation before sending under §9.2. A missing acknowledgment
alone never licenses a resend. Worker snapshots keep embedded intents, with an empty
manifest outbox. Both routes use the external ledger.

In worker 3 and step 4 the manifest owns mutable host state outside S. Require empty snapshot signals
and attempts and unset cancellation flags. Embedded revision and lifecycle describe
the checkpoint at commit only. Use the latest manifest revision for concurrency and
its lifecycle for closure, even when the last checkpoint predates cancellation.
On recovery join the ledger and inbox with the immutable checkpoint before scheduling.
Signal enqueue, attempt recording before send, reconciliation, and cancellation with
its required requests commit new manifests without rewriting a full checkpoint.
Enforce N and B before signal admission. Charge any resulting workflow snapshot
against S when evaluated. Provision and bound external storage separately.

Expose all active blockers via `describe`, keyed by stable distinct IDs. Require a
diagnostic for each resource blocker, with its original bound and available field
path or source span. Require only policy for InvalidPolicy, including family,
operation name, offending setting and available location even before ID allocation.
Require only diagnostic for ResourceLimit and neither for OutcomeUnknown, which
requires an operation ID. Return this detail on describe and blocked resume. Link retained inputs by operation and delivery ID. Revalidate
each independently. Clear resource blockers only through sufficient explicit migration,
uncertainty only under §9.2 and invalid policy through manual revalidation. Resume
only after all clear and the wait is satisfied. On closure archive diagnostics as
entries in the archived list, including late diagnostics for closed owners
(which never act as live blockers).

## Durable refusal and recovery

Reserve host storage outside S. Under the execution lock, fence writes by execution ID,
generation and expected revision. Commit an immutable start or checkpoint reference,
profile, codec, inbox cursor, delivery ledger reference and all blockers in one
versioned host manifest. Identify immutable blobs by length and digest. Flush referenced
data first, then fsync a temporary manifest, atomically replace the live pointer and
fsync its directory before acknowledgment or dispatch. Recover only the selected generation.
Keep the previous state intact on failure. If retention fails, withhold acknowledgment
and stop processing until storage recovers.

- Reject oversized starts before root creation and oversized signals before enqueue or ID
  consumption. Locate the field. A valid retry can use the same signal ID.
- For oversized action replies or child outcomes, durably retain the input or an immutable
  reference with its queue position and operation and delivery IDs. Deduplicate on those
  IDs. Commit retention and the block together before acknowledgment, even for a pending
  wait. Leave the handle unresolved. Preserve independent reconciliation evidence.
  For a closed owner retain evidence and diagnostic without reopening it.
- On evaluation or encoding exhaustion discard candidate changes and only
  those commands created by the rejected transition.
  Publish `Suspended(ResourceLimit)` against the last committed checkpoint or start,
  preserving pending input. Record kind, limit and available source location or field path
  without raw data. This is a host diagnostic outside Failure and panic. No automatic
  workflow retry or input consumption while blocked. Never redispatch an operation
  with a retained outcome. Previously committed independent intents remain eligible
  under §§6.7 and 9.1–9.2, including dispatch ordering, reconciliation and cancellation
  restrictions. Allow host cancellation to close the owner.
- Refuse unsupported profiles, incompatible builds, corrupt state or insufficient worker
  capacity before execution or dispatch. Preserve evidence and report the unmet requirement.
  A transient shortage permits placement elsewhere under the same profile.

## Proposed amendment to [10](../../specs/v0.1/contracts/10-runtime-compatibility.md)

Preserve the named entry descriptor and StepRequest arguments field 6 introduced by
decision 002 at `ae58cb35e50a150d1babee338efbf8c5e3292ae1`. Its module tag /4
belongs to the legacy line. A step checkpoint may lack a worker header. Isolate the exact line with a new module
tag `ReLang-step/7/truffle-25.6.5.1`, runner tag `ReLang-runner/5` and native ABI 2.
Require an exact handshake before decoding. Frame each new StepRequest and StepResponse
with ASCII `RLS2`, a four-byte unsigned big-endian payload length and exactly that many
Protobuf bytes. Require IntegerProfile on StepRequest field 12 and StepState field 12,
including terminal state. Add Tick as StepRequest event field 13,
with int64 fired_at = 1 and repeated string excluded_operation_ids = 2 derived from
the saved ledger prefix, sorted by ID without duplicates. Use now_millis for evaluation
time independently. Signal matching applies to worker ingress. The current step
transport has no signal ingress and requires separate qualification before enabling it. Preserve ordinary resume as field 4.
Match stored, requested and returned profiles. Count the
eight framing bytes in S for successful snapshots.

ABI 2 and the JVM expose EventRefused as exclusive StepResponse string field 5
(`event_refused`, values `INVALID_EVENT` or `REJECTED_COMPLETION`). Never translate
a generic ABI 1 code into this result. Negative transport or validation errors
preserve the input. For a deterministic runtime PROGRAM_FAILED (−4) after excluding invalid replies and language panics, persist the attempted
input or start reference and error code in an external fault record, stop automatic
replay and require operator intervention. This is a quarantined runtime fault,
outside language outcomes. A language panic must use the separately reviewed
terminal format. Set fault to PROGRAM_FAILED for −4 or INTEGRITY_FAULT
for local corruption of a pending reserved outcome (never merely conflicting
provider evidence), or TRANSPORT_LIMIT for −8. Use null ordinal for a start
fault. For live owners atomically set lifecycle to Suspended and retain the prior continuation.
Expose the code, ordinal and all blockers on describe and manual resume.
While fault is set process no pending input, start or dispatch, even after restart
or profile migration. Keep allocating ordinals for incoming evidence and commit it
before acknowledgment. Operators may inspect or cancel. Only cancellation ends
quarantine in this proposal. It commits Canceled and preserves the fault for audit.

For InvalidPolicy use exclusive StepResponse field 4 (PolicyError message with
string fields 1–4 in manifest order, location optional). Return its framed length
and store the policy blocker with no state change or commands.

Add `ResourceDiagnostic resource_limit = 3` to StepResponse. An ordinary execution response
requires state and forbids this field. A quota response requires this field alone,
without state or commands. Reject any other combination. Encode Diagnostic as four
Protobuf fields in the listed order (string kind = 1, uint64 bound = 2, optional
string location = 3, string disposition = 4). ABI 2 returns the positive framed
length for each response. Reserve a separate diagnostic buffer outside S and
support retrieval of a buffered response without repeating evaluation. Map the
same alternatives to the JVM step API. The runner rejects unadmitted starts or
signals on `reject`, retains oversized correlated outcomes on `retain` and commits
an evaluation or serialization block on `suspend`, keeping any triggering input.
Never map these to ABI 1 failure codes. Validate the bound against the request profile.
Refuse profiles exceeding the supported transport capacity before admission. Retain module digest and runtime provenance checks.

| Stored line | Legacy route | Exact route |
|---|---|---|
| Legacy, matching legacy build | Resume on retained worker | Refuse, even for small values |
| Exact, matching exact build and profile | Refuse before invoking legacy decoder | Validate then resume |
| Unknown, mismatched or missing identity | Refuse | Refuse |

Route by trusted store metadata before handing bytes to any old parser. Separate queues
and storage namespaces prevent legacy workers claiming exact work. Never rely on old
Protobuf readers rejecting unknown alternatives. Preserve the old route for surviving work.

## Rollout, migration and rollback

1. Deploy routing, retention and dual worker capacity first. Qualify both codecs and all
   transports below. Canary new roots only. Monitor refusals by reason and blocked owners.
2. Offer no automatic legacy conversion. The only proposed migration increases one or
   more limits without decreasing any, on the same exact build, codec and accounting
   version. Fence the owner. Validate the copy, identities, history, module requirements
   and executable checkpoint against the successor profile. For external retained
   inputs verify integrity, ordering and correlation independently of quota admission.
   Keep still-oversized inputs external, unconsumed and blocked with updated bounds.
   Permit a partial increase even if another blocker remains. Recheck newly affordable
   outcomes for validity before clearing any associated uncertainty. Retain child profiles
   already captured. Recompute integrity data. Clear a resource block only for an
   explicitly authorized sufficient profile. Consume retained input once via normal
   resolution after the atomic manifest switch. A further breach blocks again.
3. Before cutover a crash leaves the original authoritative. After cutover resume only
   the successor with its delivery history. Reject stale writers. Reconcile uncertain
   sends under their original IDs. Never repeat a send merely because a reply is absent.
4. To roll back, stop new exact admissions and migrations. Retain readers, workers,
   bindings and evidence for all live generations. Quarantine unsupported work until a
   compatible worker returns. Never restore an older pointer to undo a committed transition.

## Evidence and acceptance gate

On 2026-12-28 at baseline `6d438f1`, the following command passed 132 tests
(67 worker, 25 golden recovery, 40 step, none skipped).

```sh
./gradlew :relang-core:test --tests '*DurableWorkerTest' --tests '*GoldenRecoveryTest' --tests '*StepProgramTest'
```

Run `python3 -B development/decisions/007_snapshot_examples.py` from the root.
The nine [executable examples](007_snapshot_examples.py) passed. They check payload
vectors, correction eligibility, cancellation at S, overlapping blockers, spawn inheritance, event order, outbox retention, step response alternatives, a model of bidirectional refusal and fresh processes reading the two sides
of a file replacement for JSON and Protobuf operands. They simulate crash boundaries
with a fixed delivery record. They do not exercise production codecs, dispatch,
power loss or real migration.

Before accepting the implementation, attach passing results by revision for these cases.

- Send an action, retain a verified receipt and inject an invalid conversion.
  Repeat with a noncanonical integer (field 17 encoding one), with and without
  a verified receipt. Require OutcomeUnknown and reconciliation without proof.
  Refuse mismatched receipt IDs and retain raw evidence across restart. Crash before and after correctNext. Verify the same
  ordinal and acceptance timestamp, retained original, one consumption and one outbox batch.
  Refuse a changed head, stale writer, valid replay, panic, quota or generic −4.
  Deliver malformed duplicates during reservation and after correction. Retain
  evidence and process a valid unrelated reply after restart. Confirm the host
  filters competing deliveries before engine entry. Inject contradictory verified
  receipts before and after reservation, after settlement and after closure.
  Keep both receipts. Before reservation expect both rejected and the operation
  outstanding through cancellation. Otherwise preserve the durable outcome,
  including one without a receipt. Test re-signed equal values, differing success
  values and legitimate distinct repeatable attempts. Restart after Completed
  and send and settle an unrelated action. Verify describe in each case.
  Test success from a fenced attempt before and after a later settlement.
  For live and closed owners refuse a redelivery and a partial verdict, restart,
  then accept one verified verdict covering every conflicting receipt and fence.
  Replay it and verify exactly one outcome.
- Supersede a non-head invalid reply with a verified result, then separately
  a fenced no_effect and cancellation. Restart and drain past the retired input.
  Replay a tick and then a reply one day later. Check original firing time and
  fresh evaluation clocks for both. Refuse unsupported snapshotFormat before
  decoding. Test validation-only start success without state or commands, pre-admission rejection and conflicting legacy control fields.
- Attempt direct blocker removal, then migrate with a second blocker remaining.
  Restart both engines before and after cancellation at exactly S. Check unchanged
  checkpoint bytes, no resumed guest code and one durable cancellation per intent.

- Run old and new binaries in both directions, including small-only snapshots, mismatched
  modules, missing profiles, unknown tags, duplicate alternatives and checksum corruption.
  Expect zero execution and dispatch on refusal. Round-trip nested values and terminal results.
- Resume a pending command with one against saved 2⁶⁴ − 1 in a fresh process in both codecs.
  Expect 2⁶⁴ at B = 65 and a durable block at 64. Change worker defaults. Kill before
  and after cutover, race a stale writer and verify one intent and one reply consumption.
- Test B, N and S at the bound and one beyond, including separators, leading zeros,
  compact exponents, skipped folds, safe casts and exhaustion before first checkpoint.
  Retry invalid starts and signals, cancel blocked owners, inject failed retention and
  duplicate oversized outcomes before and after closure. Delay a 100-bit spawn through
  a default reduction from 128 to 64 bits. Migrate a parent from 64 to 128 after
  committing a spawn and verify delayed child admission still uses 64.
- At exactly S, commit attempt evidence, enqueue a signal, reconcile and cancel without
  growing the checkpoint. With A and B committed, block on A's oversized reply and
  dispatch eligible B once. Retain B's oversized input alongside A's magnitude breach
  and an independent unknown outcome. Raise only the magnitude limit and verify the
  other two blockers survive restart. Exercise all three diagnostic dispositions and
  mixed invalid responses through the runner and JVM step API.
- Block a step start before any checkpoint. Restart, reject a substituted library or
  module, migrate from 64 to 128 and retry the original event under the new bound.
  Restore an invalid deadline policy diagnostic without an operation ID.
- Force S exhaustion on the first of a tick and a reply in both orders. Restart and
  migrate. Preserve the original timer winner and deadline decisions. Commit A and B,
  then a response exactly at S after A resolves with B unpublished. Crash before
  publication and after acknowledgment. Verify B's original payload and one publication.
- Queue an uncertain charge's deadline tick while blocked, then verify success before
  migration. Replay through the recorded ledger prefix. Expect success without timeout.
  Resume a pending wait and reject a conflicting reply. After each restart a valid
  reply for pending work must progress. Refuse an invalid result for an uncertain
  charge, skip its timeout, then validate a corrected delivery. Repeat with a fenced
  no-effect proof after the deadline and expect one timeout. Crash after fencing
  for cancellation alone, elapsed deadline, exhausted attempts without a deadline,
  and cancellation plus expiry. Verify one ordered result with the priority above.
  Compare every declared failure field in both engines. Cancel after a safe return
  to dispatch and verify one cancellation and no send. Fence after Completed with
  budget left after restart just before the deadline and verify one retry.
  Repeat just after expiry and expect only a terminal timeout. Cancel before the
  first attempt and separately expire an unsent action after Completed. Crash just
  after each commit and verify one recorded outcome and no send. Fence after
  Canceled and check terminal ActionCanceled, reason owner and no outstanding action.
  Restart a live step with an unpublished action, fire its deadline and resume on
  one typed ActionTimedOut. Close as Failed and Completed separately, restart and
  verify the timeout remains the sole ledger outcome. Check overflow yields
  PolicyError and no handle. Round-trip both Action references, refuse a missing
  field or mismatched digest, and check dynamic names with and without overrides.
  Match action_name "pay" to the step name "pay" and reject a stored host/pay
  bindingId for that dispatch. Refuse a null actionName on either route.
  At exactly S accept a reply and a tick settling multiple discarded handles.
  On transport overflow restart, check the retained input and visible bound,
  verify no evaluation or dispatch and cancel successfully. Compare worker request timeout,
  cancellation and HostError fields before and after closure. Check invalid program
  arguments and deadline overflow separately from invalid deployment policy.
  For each of Completed, Failed, Canceled and Panicked, close with a verified
  success receipt awaiting conversion. Restart and expect one terminal success,
  no guest entry and no send. With a missing or substituted adapter retain
  evidence without conversion until the exact artifact returns.
  For each closure, confirm success after closure and separately close with a
  reserved success. Restart and expect one terminal result, no send, no outstanding
  operation and an unchanged owner outcome.
  Corrupt a checkpoint and verify a valid reply stays pending. Inject PROGRAM_FAILED
  and INTEGRITY_FAULT separately, deliver a later result, restart and verify durable
  retention, visible quarantine, no replay and successful cancellation.
- Buffer at t = 100, register a receive at 5000 and exhaust S during matching.
  Append a tick, restart a day later and migrate. Finish the match once before the
  tick. Verify new relative deadlines start at retry and committed deadlines stay fixed.
- Restore both time endpoints, refuse invalid stored times and verify strict overflow.
  Check computed 0.1 against provider decimal 0.1, insertion of restored infinity and
  optional record cast failure for `1.00000000000000001` into an Int before and after restart.

## Open decisions

Review the recovery amendment and qualify the manifest and ABI with maintainers. Define any new persisted terminal panic representation separately
before use. Contracts 08 and 10 still describe the earlier line. A separate maintainer
specification PR must reconcile them with the accepted design. This proposal changes
neither the runtime nor increment status.
