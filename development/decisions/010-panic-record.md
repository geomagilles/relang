# 010 — Terminal panic and retained host diagnostics

**2026-12-29 · Accepted for 013 after the [required crash recovery tests](../versions/013-integer-panic/verification.md) passed**

Follow v0.1 [§§3.2–3.6, 4.1, 6.7 and 9.1–9.4 at 3195b86](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#36-panic), [the snapshot policy](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md) and [007](007-arbitrary-integer-snapshots.md).
Amend [contract 08](../../specs/v0.1/contracts/08-snapshot-v1.md) and [contract 10](../../specs/v0.1/contracts/10-runtime-compatibility.md) for the exact-integer line only. Keep the module /7, worker 3, step snapshot 4, ReLang-host/1, runner /5 and ABI 2 allocations from 007. Checked at 065 commit `a98a20f`. Current worker 2, step snapshot 3, module /6, runner /4 and both version 1 APIs precede these allocations. LocalValue ends at 16, StepState at 11 and SnapshotHeader at 15. Reserve the profile fields in 007 first.

## Terminal outcome

Use one panic per execution. Its durable identity is scoped by runner namespace and execution ID. Define panicId as the string p1. followed by unpadded base64url of the UTF-8 execution ID within that namespace. The engine can reproduce it without a clock or random input. Keep execution IDs non-reassignable. Derive a deterministic record from the checked source and the actual failing operator.

- Add PanicRecord with string panic_id = 1, string code = 2, string module = 3, optional uint32 start_utf16 = 4 and optional uint32 end_utf16 = 5. Require presence even at offset zero. Use canonical relative module identity and zero-based half-open spans on the checked source. Reject inverted or out-of-range spans, absolute paths and unknown codes. Initial codes are INTEGER_ZERO_DIVISOR, TIME_ZERO_DIVISOR, TIME_OVERFLOW, INVALID_REQUEST and NONFINITE_JSON. Locate invalid request arguments, deadline overflow and nonfinite insertion at the call or insertion expression. Use the operator token for arithmetic. Exclude operands, host exception text and stack traces.
- Add PanicRecord panic = 13 to the StepState position oneof and PanicRecord panic = 17 to SnapshotHeader. Use header.panic with matching camelCase names in worker JSON. Require PANICKED lifecycle exactly when the panic is present. Forbid a result, live frames, resumable start, active wait and active guest blockers. Keep execution metadata, creation time, original build and profile, operation records, cancellation and evidence. A step panic is a terminal state in the ordinary successful framed response. An ABI error cannot stand in for panic.
- Add a required nullable panic key of the same shape to the host manifest. Use Panicked in the manifest and PANICKED in the worker and managed response. Require a non-null panic exactly in this lifecycle. It must match the terminal record when one is stored. Reserve bounded terminal control storage outside S to close even when the previous checkpoint fills S. If an ordinary terminal image cannot fit, use the manifest as authoritative with the last committed checkpoint reference and terminal ledger, as for cancellation in 007. Never resume that checkpoint. Verify the execution and the stored panic identity together.
- If the ordinary framed terminal state exceeds S, use StepResponse field 9 (PanicRecord terminal_panic) with no state or commands. The sole permitted companion is settled_actions at field 7 under 007. Field 8 remains reserved for the 007 correction decision. This is a successful terminal response. Bound this separate RLS2 control response by preflighting all source identities, execution ID and worst-case encoded lengths before admission. Refuse admission if the largest such frame cannot fit the transport. Keep the 007 cap. Reserve space for its control record independent of S. Use the same rule for an initial transition with no prior checkpoint. Account for settlements separately under the 007 transport bound. Validate and record all settlements in resolution order, including timer-driven timeouts, before deriving cleanup from the committed ledger. Acknowledge any verified triggering receipt, cancel remaining unsent intents, retain uncertain sends and enqueue cancellation requests atomically with the panic. No speculative command survives. A direct caller must persist the terminal record and fence the old state before acting.

## Commit and recovery

Evaluate only reached operators. On panic discard speculative dispatches and close inline callers. Commit consumption, panic, already verified evidence, releases and required cancellation requests with one fenced manifest replacement. Cancel unsent intents. Continue reconciling uncertain attempts without new sends or changing the terminal outcome. Under concurrent cancellation or completion, only the winning revision commits. Reopening or resuming reports the same ID. Treat typed Failure as data and internal engine faults using the fault protocol of 007. Neither grants permission to replace a panic-triggering reply.

Retain the exact 007 Blocker, Diagnostic and PolicyError schema outside S, including original limit, kind, disposition and available location. Associate blockers with execution and input. Retain the delivery identity and first emission time under 008 even after revalidation. A quota breach creates no panic. Preserve specific diagnostics across repeated resumes and restarts, including before the first checkpoint. Archive them on closure. Use existing 007 rules for explicit resource profile changes.

## Managed recovery and host interfaces

Amend [008](008-unified-execution.md) and [009](009-native-runner.md) only on the exact integer line. Keep two modules, runner depending on core, one library and two independently callable APIs. The original emission time of the same event survives every retry, including profile changes. A new event has its own identity and time. This supersedes any fresh retry clock in 007.

- Extend the closed 007 Input with eventId (string) and emittedAt (signed UTC milliseconds as a decimal string), separate from deliveryId and acceptedAt. Add startEventId and startEmittedAt with the same types to the manifest. Commit these before evaluation, including a start without a checkpoint. Preserve them on replay or explicit correction of an unconsumed event. A replacement provider delivery after a definitive rejection receives a fresh identity and emission time. Retain the rejected evidence. Pass emittedAt as now_millis and keep observed timer firing time separate.
- Change the managed journal tag to ReLang-managed-inbox/2. Keep Inbox fields 1–7. Add required bytes manifest_sha256 = 8 and optional uint64 manifest_size = 9 (presence required). Together they encode the 007 Ref with exactly 32 digest bytes and the byte count referencing the immutable 007 manifest. The journal replacement is its atomic pointer update. Validate the manifest and referenced blobs before use. Keep the existing previous and prepared evidence under the journal checksum. The referenced manifest decides the committed revision even without a checkpoint. Do not infer completion from an orphaned checkpoint. Reject inconsistent identity, position, checksum or version before effects. Reclaim unreferenced blobs only after all readers release them.
- Use step ABI 2 and its framing from 007. Managed ABI 2 retains the separate JSON handle interface. Require abi 2 and integerProfile on open with the 007 profile object. Match the stored profile on recovery. Use the same canonical LocalValue encoding for all argument and result bytes. Add required blockers and archived arrays to status and operation responses with the 007 shapes. Add panic exactly for PANICKED, matching the manifest. No work, result, nextWakeAt or automatic recovery on panic. Report uncertain requests for evidence only. Suppress automatic guest re-entry and slot refill while blocked. Preserve eligible committed sends, deadlines, reconciliation and cancellation. Reads preserve the previous response until the next call or close.
- Both Python clients check the versions before execution. Use exact Python integers and preserve boolean identity. Expose panic and diagnostics as structured data. Never resubmit a blocked event or start a replacement execution implicitly. Keep transport errors distinct from guest outcomes.

Test each API against incorrect versions and mismatched builds. Exercise lost writes around the manifest pointer, malformed references, receipt replay after panic, first-step blocks without a checkpoint and a repeated status read after restart.

## Alternatives and qualification

A catchable Failure would change language control flow. A process-local exception loses identity on restart. A separate unfenced log permits disagreement with the committed outcome.

Test strict division, remainder and time bounds, unexecuted branches, inline calls and post-wait failures. Check JSON, protobuf, step, managed JVM, native and Python results, both queued orders and late evidence. Force exit before and after the terminal commit, including a full S, blocked first step, uncertain send and competing cancellation. Verify one immutable outcome, identical ID, accurate operator location and zero new dispatches. Test missing and incompatible versions in both directions and malformed terminal combinations before effects. Validate current build, reject mismatches and roll back matching stores and binaries together. No automatic migration or panic repair.

## Numeric casts in 023

2026-12-29 · Accepted by delegation after [023 recovery checks](../versions/023-numeric-casts/verification.md).
Under [§4.7 at 3195b86](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#47-equality-and-conversions),
extend the initial code set with `INVALID_NUMERIC_CAST` for a reached strict conversion
from a fractional or nonfinite Float to Int. Record the two UTF-16 units of `as`.
A generic fault would incorrectly allow retry. Optional conversion yields absence
on these value failures. A magnitude limit remains a host diagnostic in either form.

Use the current 015 formats and existing string fields. Validate the code in the worker,
step API and SDK. Reject unknown codes and unsupported compiled operations.
Qualify both checkpoint codecs, the standalone and shared runtimes, reopening a terminal
worker with the same panic ID and resuming a blocked optional conversion. Deploy and
roll back matching binaries, SDK, artifacts and stores together under 004.

## List bounds in 020

2026-12-30 · Accepted by delegation after [020 recovery checks](../versions/020-list-access/verification.md).
Under [§4.3](../versions/020-list-access/README.md), a reached invalid strict
list index or slice records `LIST_BOUNDS` at the single UTF-16 unit of the
opening `[`. This closes the execution once, even after a suspended selector.
Optional access returns `none` for an invalid position. A panic evaluating a
selector keeps its original code and location.

Reuse the existing string field and formats. Validate the code in the worker,
step API and SDK. Reopen both checkpoint codecs and check the same terminal
identity and absence of speculative commands. Qualify native consumers in 025.
Deploy and roll back matching builds and stores together under 004.

## Record decoding in 024

2026-12-30 · Accepted by delegation after [024 recovery checks](../versions/024-record-decoding/verification.md).

Apply [§4.7 at 3195b86](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#47-equality-and-conversions)
and the [snapshot policy](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md).
Extend the implementation of [08](../../specs/v0.1/contracts/08-snapshot-v1.md)
and [10](../../specs/v0.1/contracts/10-runtime-compatibility.md). Canonical
references remain a separate maintainer change.

A strict mismatch needs a useful diagnostic even when reopened after
a crash. A code alone loses the field path. Saving the payload exposes
data and makes the terminal reservation unbounded. Add optional string
`record_error = 6` to PanicRecord, `recordError` in JSON. Require it
exactly for `INVALID_RECORD_CAST`. Use the two UTF-16 units of the strict
`as` token. Keep panic identity and the winning terminal revision stable.
Optional mismatch returns `none` without a panic or diagnostic.

Encode `$.items[0].id expected Int observed number` using only declared
field names, zero-based indices, the expected type and an observed kind
(object, array, string, number, boolean, null, missing or malformed).
Bound the entire field to 512 UTF-8 bytes and reserve the maximum before
commit. For oversized paths use `$...` and, if needed, `...` for an
oversized type. Never copy input values or unrecognized key names.
Reject missing, unexpected or malformed details before treating a panic
as closed. An ambiguous repeated declared field fails conversion.
Extra fields remain ignored. A required Json field preserves JSON null.

Keep the existing framing, ABI and outer layouts. The module uses existing
operator descriptors. The new decode operands store target fields in
declaration order. Existing binding types and the declaration table keep
the sorted field order specified in [012](012-ordered-products.md). Require the exact build identity before dispatch.
Readers without the new code reject it. Reject incompatible identities,
unsupported operators and unknown panic fields. Deploy compiler, hosts and
library together. Roll back with their own matching store and catalog.
Verify current-build success, mismatches, missing or foreign details, and
recovery around terminal writes in both worker codecs. Exercise the
installed wheel and external consumer in 025.

## Absent optionals in 026

**2026-12-30 · Accepted by delegation under [RFC 014](014-runtime-failures.md) after [026 recovery checks](../versions/026-runtime-failures/verification.md).**
An absent value of optional type at postfix unwrap produces ABSENT_OPTIONAL.
Preserve the single UTF-16 code unit for the bang and reject a different
token or width on restore. Omit recordError. A failure already present in
a fallible value keeps its metadata. A None-only operand is rejected by
the checker. Apply the same rollout and recovery gates as RFC 014.
