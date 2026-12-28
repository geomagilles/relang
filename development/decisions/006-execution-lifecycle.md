# 006 — Execution lifecycle

**2026-12-28 · Approved subject to verification · [012](../versions/012-execution-lifecycle/README.md)**

[§§3.2, 3.5, 6.7 and 9.4 at 3195b86](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#35-execution-lifecycle-and-host-operations)
require a restartable root even before its first checkpoint. Reconstructing the
start from the current host clock or asking the caller to resend arguments
could change the execution. A single status flag would lose simultaneous blockers.

Extend [005](005-event-commit.md). Managed JSON and protobuf snapshot version 2
retain the root creation clock and add the selected entry, checked argument
array and host blockers (SnapshotHeader fields 13–15). Bind recovery to the
same checked module closure. A root has no parent.
For named worker starts, the private recovery hash still includes arguments.
The code identifier in the public description excludes argument data.
Keep the original validated JSON text so the same CLI invocation can resume it.
Named workers accept the host clock and binding version at creation and recovery.

Use `ReLang-runner/4` with step snapshot format 3. Keep the module envelope
`ReLang-step/6` and library ABI 1. In [step.proto](../../relang-core/src/main/proto/step.proto)
add start and canceled positions (8, 9), required UTC creation milliseconds (10)
and host blockers (11). The start carries checked positional arguments.
Reserve space in each live step state for both host suspension reasons.
The resource limit remains until cancellation in this increment. A compatible
profile migration is a later capability.
The selected entry is already pinned by the module digest. StepRequest adds
cancel (7), initial blockers (8), deferred execution (9) and replacement of
host blockers (10). Record pending operation cancellation requests (field 8)
with closure. Retain the immutable outcome while reconciling late replies.

Serialize decisions under the existing writer and revision guards. Persist a
blocked start before exposing its ID. Revalidation only clears the relevant
blocker. Host blockers suspend the continuation. They leave previously committed
eligible external sends and deadlines active. The worker records their outcomes
and the reference runner queues replies until the continuation can proceed.
A provisional intent withdrawn by its own sender before invocation consumes
no attempt budget. A canceled or failed owner fences sends. On success retain eligible
work independently of the continuation. Describe operation IDs, decisions
and outstanding work without command arguments, results or failure payloads.

Deploy matching writer, reader and runtime together in a fresh store. Reject
unknown versions and malformed state before effects. Roll back binaries and
their corresponding store together. No historical conversions during development.
See [verification](../versions/012-execution-lifecycle/verification.md),
[snapshot policy](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md) and
[runtime contract](../../specs/v0.1/contracts/10-runtime-compatibility.md).
Canonical updates remain with the maintainer.
