# RFC 002 — Preserve exact integers and execution limits across recovery

**Proposed · 2026-12-28 · [Increment 013](../versions/013-integer-panic/README.md)**

The [language at 3195b86](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#integer-snapshot-compatibility)
§§3.4–3.5, 4.1, 4.3, 4.7 and [§9.3](../../specs/v0.1/relang-spec-v0.1-canonique.md#integer-resource-limits)
and [ADR 10.6](../../specs/v0.1/design-decisions.md#adr-106--separate-integer-precision-from-time-bounds)
govern this proposal. ADR approval leaves the wire design open.
Under [policy 05](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md), require maintainer
review before merging any implementation. Baseline for the contract amendments below
is `6d438f1f8908b72c299d20b7d3f4650908c9481f`.

## Why gate even small snapshots?

A suspended addition can have two small operands and still change its next command.
Adding one to the signed maximum could wrap on a legacy build, panic under checked
arithmetic or succeed under exact arithmetic. Reading every byte successfully proves
nothing about that next transition. Assign a new `codeVersion` for the numeric and time
semantics even with unchanged source. Keep exact module, binding, backend, layout,
continuation and execution identity checks independent of format admission.

## Proposed amendment to [08](../../specs/v0.1/contracts/08-snapshot-v1.md)

Use worker `snapshotVersion = 2`. Preserve existing numbers and meanings except for
the widened domain of source Int. Add these fields to the baseline schema.

```proto
// LocalValue, inside the existing oneof
bytes big_integer_value = 17;

// SnapshotHeader
IntegerProfile integer_profile = 13;

message IntegerProfile {
  uint32 accounting_version = 1;
  uint64 magnitude_bits = 2;
  uint64 numeric_input_bytes = 3;
  uint64 snapshot_bytes = 4;
}
```

All four fields are mandatory by validation. Use accounting version 1 and positive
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
| S | Entire uncompressed encoded snapshot in the pinned codec, including framing within the snapshot, header, checksum and embedded commands. For the step store count the whole persisted StepResponse including outbox. Exclude external delivery logs and host control records. |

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
Use that profile on delayed admission and every retry. A worker unable to honor it
retains the intent for compatible placement. A default change affects new roots only.

## Durable refusal and recovery

Reserve host storage outside S. Under the execution lock, fence writes by execution ID,
generation and expected revision. Commit an immutable start or checkpoint reference,
profile, codec, inbox cursor, delivery ledger reference and optional block reason in one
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
- On evaluation or encoding exhaustion discard candidate changes and unsent commands.
  Publish `Suspended(ResourceLimit)` against the last committed checkpoint or start,
  preserving pending input. Record kind, limit and available source location or field path
  without raw data. This is a host diagnostic outside Failure and panic. No automatic
  retry, consumption or redispatch while blocked. Allow host cancellation to close the owner.
- Refuse unsupported profiles, incompatible builds, corrupt state or insufficient worker
  capacity before execution or dispatch. Preserve evidence and report the unmet requirement.
  A transient shortage permits placement elsewhere under the same profile.

## Proposed amendment to [10](../../specs/v0.1/contracts/10-runtime-compatibility.md)

A step checkpoint may lack a worker header. Isolate the exact line with a new module
tag `ReLang-step/4/truffle-25.6.5.1`, runner tag `ReLang-runner/2` and native ABI 2.
Require an exact handshake before decoding. Frame each new StepRequest and StepResponse
with ASCII `RLS2`, a four-byte unsigned big-endian payload length and exactly that many
Protobuf bytes. Require IntegerProfile on StepRequest field 6 and StepState field 6,
including terminal state. Match stored, requested and returned profiles. Count the
eight framing bytes in S. Retain module digest and runtime provenance checks.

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
   version. Fence the owner, validate the entire copy including pending inputs, history,
   identities and module requirements under the new profile. Retain child profiles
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

Run `python3 -B development/decisions/002_snapshot_examples.py` from the root.
The three [executable examples](002_snapshot_examples.py) passed. They check payload
vectors, a model of bidirectional refusal and fresh processes reading the two sides
of a file replacement for JSON and Protobuf operands. They simulate crash boundaries
with a fixed delivery record. They do not exercise production v2 codecs, dispatch,
power loss or real migration.

Before accepting the implementation, attach passing results by revision for these cases.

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
  a default reduction from 128 to 64 bits.
- Restore both time endpoints, refuse invalid stored times and verify strict overflow.
  Check computed 0.1 against provider decimal 0.1, insertion of restored infinity and
  optional record cast failure for `1.00000000000000001` into an Int before and after restart.

## Open decisions

Confirm field and tag availability after increments 010–012 and qualify the host manifest
and ABI with maintainers. Define any new persisted terminal panic representation separately
before use. Contracts 08 and 10 still describe the earlier line. A separate maintainer
specification PR must reconcile them with the accepted design. This proposal changes
neither the runtime nor increment status.
