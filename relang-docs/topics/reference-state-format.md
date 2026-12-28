# State formats

The same program can use different persistence protocols depending on its host.

## Worker snapshot version 1

The file launcher, compiled executable and `DurableWorker` use a worker snapshot.
JSON and Protobuf encode the same logical state. The file extension has no effect on the
chosen encoding. See the [launcher options](reference-cli.md).

| Data | Purpose |
| --- | --- |
| Format version, source digest, code version and backend | Reject incompatible execution before entering the program |
| Continuation frames, site IDs and typed live slots | Resume suspended calls with their earlier operands |
| Awaitable table, operation history and signals | Preserve outcomes, pending work and delivery information |
| Closed state and terminal result | Return a completed execution's result on subsequent loads |

Keep the exact source, runtime build and host bindings. Protect snapshots like application data.
A snapshot can include provider inputs and outcomes. Use the store's commit API for updates.
Manual edits can invalidate the saved state.

## Step protocol

A runner using `StepProgram` or the native step library persists a Protobuf `StepState`
and the immutable `.rbc` module. A checkpoint in this state identifies the module by
its digest. A step can also return commands, even when it reaches a final result.
Commit the consumed event, returned state and full command batch together
before dispatch. The operation table retains creation order and pending
arguments. After resolution it stores digests of the argument and reply.
The outbox keeps the original command until acknowledgement. Even compact
history grows with each operation and can exhaust the 16 MiB state limit. A late reply can settle a pending operation after the
owner finishes. The terminal result remains fixed.

The reference runner persists queued replies in arrival order. After a crash
it processes the oldest uncommitted reply before later inputs. Check delivery
eligibility for each command and deduplicate sends by operation ID.

A worker snapshot cannot be passed to the step API. Retain the original execution host
when recovering work. See [runtime versioning](explanation-runtime-versioning.md).
