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
Persist the returned state and pending commands together before dispatch.

A worker snapshot cannot be passed to the step API. Retain the original execution host
when recovering work. See [runtime versioning](explanation-runtime-versioning.md).
