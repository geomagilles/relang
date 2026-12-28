# 004 — Matching-build recovery

**2026-12-28 · Conditional maintainer approval for runner/2 and step/6, verification pending · [010](../versions/010-build-identity/README.md)**

[§3.4 at 2f7998c](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#34-code-and-snapshot-compatibility)
requires a binding between saved state, language semantics, compiled modules
and linked actions. A library version alone says nothing about a particular
action signature. [003](003-linked-module-bundles.md) identifies every file
and the selected entry, but the original reference host could invoke handlers
before detecting an unavailable build. A cached handle could bypass archive
checks entirely.

## Host contract

For the runner, use the module SHA-256, generated compiler/runtime identity and host binding
manifest to derive `codeVersion`. Hash the UTF-8 bytes of `relang-code/1:`
followed by the two fixed-width lowercase hex digests and the binding manifest,
separated by colons. The host supplies the exact versioned signature manifest
of its handlers. It must change that manifest when a binding changes. The
reference host supplies its own default for echo, fail and external commands.

Keep both runtime pins for deployment routing. Require ABI 1, the runtime's
reported version and an exact language identity before accepting a patch.
Partition the catalog by ABI, generation, family and semantics digest. Each
`abi-<abi>-<generation>.<family>-<semantics>.latest` file holds one runtime
record in the encoding below. This lets two hosts retain their own patch
selection without a catalog rollback. A newer patch on the same line may
resume only when it accepts the same
artifact and snapshot. Validate the archived bytes again on warm caches.
Use `relang_runtime_semantics` to identify the library and `relang_validate`
to check the serialized state without executing an event. These C exports
extend the library while retaining the existing step entry points.

## Compiled modules

The maintainer approved extending this decision to the compiled artifact.
Supersede the tag in [003](003-linked-module-bundles.md) with
`ReLang-step/6/truffle-25.6.5.1`. Immediately after the tag, write the
compiler's 64-character language identity as a second modified UTF-8 string.
The remaining fields follow 003. A runner record cannot establish provenance
at first load because it exists only after start. Both JVM and native loaders
compare the embedded identity with their own before reading the entry or
instructions. A mismatch raises `IncompatibleCode` before any effects.
The module digest includes this header. Restore the original matching
compiler output and runtime together. Checkpoint fields and ABI 1 stay unchanged.

## Stored representation

[WorkflowStore](../../experiments/native-runtime/WorkflowStore.java) writes
big-endian Java data streams. Strings use modified UTF-8 with a 16-bit length.

| Field in wire order | Representation | Meaning |
| --- | --- | --- |
| Runner format, execution ID | Two strings | `ReLang-runner/2` and the requested workflow |
| Origin, last runtime | Two records of int32 ABI, version string and library SHA-256 string | Original deployment and latest committed runtime |
| Module | SHA-256 string | Exact compiled bytes including dependencies |
| Snapshot format | int32, currently 1 | Independent reader version for the step state |
| Semantics, bindings, codeVersion | Three strings | Generated language identity, action manifest and combined identity |
| Response digest | SHA-256 string | Accidental corruption check covering the entire response and outbox |
| Response | int32 byte count and exact bytes | [StepResponse](../../relang-core/src/main/proto/step.proto) with one suspended continuation or terminal value and unacknowledged commands |

The worker uses its existing [snapshot header](../../relang-core/src/main/proto/resumable_state.proto)
and two codecs. JSON must use the exact supported version token. A worker
checkpoint and a runner execution file have independent readers.

## Refusal, recovery and rollout

Validate format independently. Reject unsupported formats before interpreting
state. Report code, binding and missing artifact errors as host diagnostics
outside the language's Failure channel. Before handling the outbox, check
the stored identity, selected library and module, then validate the suspended
frames or immutable result. A refusal leaves the committed bytes intact.

Deploy matching readers, libraries and handler manifests together. Retain the
original store and artifact archive. Recovery consists of restoring the exact
inputs and retrying the pending event. Never rewrite a rejected record. Check
[010 evidence](../versions/010-build-identity/verification.md) for missing
artifacts, unchanged state, crash recovery and current-build patch routing.
Relabeled test builds demonstrate routing only. Pre-release policy excludes
cross-release migration and legacy reader support.

The [snapshot policy](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md)
and [runtime contract](../../specs/v0.1/contracts/10-runtime-compatibility.md)
apply. The canonical contract update remains with the maintainer.
