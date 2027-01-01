# RFC 025 — Named child executions

Accepted 2027-01-01 for [042](../versions/042-spawn/README.md) under its
pinned §§5.1, 6.7 and 9.2, contract 05 and RFCs 004, 005 and 007.

Capture evaluated arguments and IntegerProfile on the SPAWN operation
and corresponding dispatch. The operation ID is derived from parent ID
and creation ordinal. It also names the isolated child. Persist the
parent ID, child target and fully bound inputs with the child start.
Keep the original profile during placement and parent migration.
Do not rerun defaults in the child. Validate the selected function
and transferred values against the same compiled source.

Commit intent with the parent before creation. Serialize creation and
pre-creation cancellation by child identity. Recover an existing child
or a durable absence fence. Keep ambiguous creation pending. Report a
terminal outcome in a separate event and retain oversized evidence.
An inline call would share frames and lose the isolation guarantee.

Extend protobuf operation and step records, managed journal, runtime
tags and compiled metadata. Deploy matching compiler, engine, worker,
SDK and store as one build. Reject unknown versions in either direction.
Drain active parents and children or roll back the entire family with
its original store. No migration between builds. Keep canonical updates
separate. Native verification is deferred to 044.

## Wire contract and recovery

- ReLang-step/17 stores a typed private entry for each referenced spawn target.
  The child start selects the target and supplies all arguments with no omissions.
  The parent evaluates defaults, so reject omitted defaults that could exit
  before the call. A raw host must lock the parent and child during admission,
  persist the captured profile and correlate ChildReported with terminal evidence.
  A provider Completion cannot settle that operation.
- Retain the operation profile, child ordinal, entry, parent ID and evaluated
  arguments through JSON and protobuf recovery. RLE1 adds ChildReported (12)
  and cancellation by parent (13). RLC1 adds Spawn (6). The manifest captures
  ReLang-child-result/1 with the intent. Match each family to its original
  deployment. The managed worker stores child checkpoints next to the parent
  and disallows copying an individual family member.

Preserve the parent and each child's sibling checkpoint file
`.relang-child-UUID`, journal `.relang-child-UUID.inbox`, directory
`.relang-child-UUID.blobs/` and lock `.relang-child-UUID.lock` in one
backup. Restore them together. Losing both mirror and journal looks
like a child that never started and risks repeating its effects.
- A child forwarding a Failure preserves its original execution metadata.
  FunctionFailed identifies the reporting child separately. Keep validating
  the origin of local causes against durable resolutions.
- The provider-only reference outbox and managed ABI 3 cannot fence child
  creation. Reject these workflows there. The compiled step API and Python
  raw bindings require the embedding scheduler to provide the fence.
