# 002 — Named entry contracts

**2026-12-28 · Accepted by the maintainer after passing verification · [008](../versions/008-module-entry/README.md)**

The [pinned language](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#35-execution-lifecycle-and-host-operations)
requires the host to select a module and function and validate arguments
before execution. A script-only root and an execution ID cannot express this
contract. This decision adds a compiled entry descriptor and typed start
arguments. It preserves [001](001-typed-function-and-signal-compatibility.md)
numeric tags. The [RFC policy](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md)
and [runtime contract](../../specs/v0.1/contracts/10-runtime-compatibility.md)
govern review. A maintainer update to contract 10 remains pending.

## Artifact and wire format

- [ModuleFile](../../relang-core/src/main/java/com/relang/bytecode/ModuleFile.java)
  writes the exact UTF tag `ReLang-step/4/truffle-25.6.5.1`, then a Boolean.
  False selects the script root. True adds the module and function as two
  UTF strings, then a 32-bit parameter count. Each ordered parameter stores
  a default flag and length-prefixed ASCII binding descriptor. Each descriptor
  encodes the type and reachable record declarations. The existing source,
  roots and resume points follow. The digest covers all bytes. A different
  selected entry changes module identity even with identical source.
- [StepRequest](../../relang-core/src/main/proto/step.proto) adds repeated
  `LocalValue arguments = 6`. Only a named start may supply values.
  Parameters are positional. Omitted trailing defaults have separate presence
  flags. Reject ambiguous fields, non-transferable signatures and incorrect
  types before evaluating defaults or issuing any command. The loaded artifact
  selects the function. Allowing a different selector on each resume would
  undermine the module digest.
- The [worker snapshot](../../specs/v0.1/contracts/08-snapshot-v1.md) and
  StepState fields do not change. The outermost frame must match the selected
  function. Live arguments and presence flags follow existing slot rules.
  The file host hashes source including a generated comment that binds the
  qualified entry and the exact UTF-8 argument JSON. Treat that source as
  sensitive. The step host takes values on start and resumes from saved slots.
  Neither host executes incoming values as source.

## Admission and recovery

Use a fresh development store and catalog with the matching compiler, runner
and library. Reject a mismatched format tag before decoding the body. Reject
a different module ID before advancing state. Preserve the committed state
on rejection. To withdraw this experimental build, stop new starts and use
the matching artifact and runtime for any retained run. The maintainer
excluded migration and cross-release qualification during pre-release work.
No shared catalog or production compatibility claim is made.

## Verification

[008 evidence](../versions/008-module-entry/verification.md) records the
candidate and results. NamedEntryTest exercises a damaged tag, a different
selected entry, snapshot restoration with an omitted default, duplicate
wire fields and numeric tags. ModuleLauncherTest checks changed arguments
and entries before state publication. CheckReference restarts the external
consumer after deleting the source, delivers one reply and checks that a
rejected start leaves no execution. CompiledProgramTest exercises relocation
and restart of the standalone program.
