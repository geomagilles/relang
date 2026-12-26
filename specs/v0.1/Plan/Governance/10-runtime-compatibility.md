# RFC 10 — Runtime compatibility and release qualification

**Proposed for review** under the [snapshot RFC policy](05-snapshot-rfc-policy.md)
for [#23](https://github.com/geomagilles/relang/issues/23). Approval is pending.
This proposal changes no persisted field, tag, encoding, identifier or version.
It defines when a build may share a catalog with suspended workflows.

A successful load alone cannot establish compatibility. The #21 integration changed
Truffle instructions while preserving the C interface. With the old format string,
a loader could accept the header and then misinterpret the stream. The integrated
build uses format 3. Separately, a readable continuation can still produce a duplicate
effect if a patch changes how it allocates operation IDs.

## Independent contracts

| Surface | Current discriminator and checks | Direction of support |
|---|---|---|
| [Native ABI](../../../../relang-native/README.md#shared-library) | Resolve isolate functions from the selected library. On isolate creation require ABI 1, read the embedded runtime version and bind the required symbols. Handles are local to the isolate. | A newer library must serve existing hosts on its ABI, preserving signatures, ownership, error codes, limits and short-buffer behavior. A newer host must check every required symbol before use. An old binary may lack an extension such as relang_last_error. A breaking change requires a distinct ABI. |
| [Compiled module](../../../../relang-core/src/main/java/com/relang/bytecode/ModuleFile.java) | Exact initial UTF string `ReLang-step/3/truffle-25.6.5.1`. Reject mismatch before reading roots or instructions. Check roots, site references, lengths and trailing data before returning a handle. SHA-256 covers the entire original file. | New patches must load all earlier modules on the admitted line. Only emit the same tag for the same instruction, constant, source mapping and resume layout contract. New compiler output on an older reader needs explicit qualification. No cross-tag loading in either direction. |
| [Step protocol](../../../../relang-core/src/main/proto/step.proto) | No independent wire version field today. Protobuf field numbers, oneofs and meanings form the contract. StepState binds module digest, execution ID, operation counter and checkpoint or result. Bytecode frames carry layout marker -2 and a logical site. | New readers must handle older requests, state and replies. Old readers may consume additions only when ignoring them is proven safe. Reserve removed tags. A required semantic change needs an explicit new discriminator and isolated rollout before writing it. |
| [Runner record](../../../../experiments/native-runtime/WorkflowStore.java) | Exact `ReLang-runner/1`, execution ID, original and last ABI/version/library SHA-256, module SHA-256 and length-delimited StepResponse including the outbox. Check header, identifiers and lengths on read. | Preserve v1 reads and writes across patches. Unknown formats fail closed in either direction. No inference from the module tag. |
| [Worker snapshot v1](08-snapshot-v1.md) | JSON or Protobuf header and checksum, exact source and runtime build fingerprint, backend, binding version, layout, execution identity and revision. Verify before running or dispatching. | Only matching workers resume. Unversioned inspection grants no resume rights. No cross-build upgrade or downgrade, even for an admitted step patch. |

Shared Protobuf value definitions do not make a worker file a StepState. Neither the
local store nor module loader provides authentication. Use trusted compiler output,
catalogs and storage. A matching digest establishes byte identity only.

## Which releases can share a catalog?

The [runtime label](../../../../relang-native/README.md#runtime-versions) is
`generation.family.patch`, independent of Gradle and language release numbers.
A generation groups compatible runtime formats and execution machinery. A family
groups language releases with compatible semantics. Multiple language releases
can share one family. Change family and reset patch for incompatible language
semantics. Change generation for incompatible runtime formats in production.
Hold generation at zero until the production decision. During development, give
incompatible experiments distinct format tags and **separate stores and catalogs**.
A label alone cannot isolate them. Never register such a build as the next patch.

A patch must preserve the observable trace for the original module, initial state,
ordered events and host clocks. Preserve logical resume sites, caller/callee chains,
suspension reasons, slot keys and indices, saved operands and evaluation order.
Preserve typed values including dynamic slots, nested aliases, failure identity,
record fields and byte strings. Preserve compiler-generated operation order and the
runtime's ID allocation from execution ID and persisted sequence, including allocations
for failures. A patch must agree on actions, argument values, order, early replies,
duplicate and conflicting replies, effect count, result and terminal behavior.
Never substitute recompiled source for archived bytecode.

## Selection, failure and recovery

1. Before admission, build independent revisions, retain their digests and qualify
   **each** supported older writer against the candidate. Verify the reverse direction
   before advertising forward reads. A failing pair blocks admission for that line.
   Qualification applies to the exact library digest. The first digest admitted
   for an ABI and runtime label remains the automatic upgrade target until a higher
   patch is admitted. A different build with that label can be archived and chosen
   explicitly for new starts, but registration cannot replace the catalog target.
   Give a rebuild a higher patch number and qualify it before rolling it out to
   older workflows. The prototype trusts the first installation and has no
   format-aware catalog filter.
2. [WorkflowRunner](../../../../experiments/native-runtime/WorkflowRunner.java)
   archives artifacts by digest. New starts use the default as baseline. Resume
   validates original and last ABI and requires identical identity or strictly
   increasing patch on the original line. Select the highest installed patch for
   that ABI, generation and family above the last pin. A workflow already pinned to that
   label keeps its exact binary. An older installation cannot lower the high-water mark.
   With no catalog entry or no newer patch, use the saved pin.
3. On cache miss verify artifact digests before loading. Match the library version
   to the selected identity. Check response execution ID, module ID and position
   on read and before save. [StepProgram](../../../../relang-core/src/main/java/com/relang/bytecode/StepProgram.java)
   checks event shape, module binding and counter, restores the handle graph and
   validates saved frames before advancing. Reject missing or corrupt selected
   artifacts, wrong identities, incompatible formats or invalid events without
   committing a replacement. A missing selected binary blocks resume even if an
   older binary exists. Restore its exact bytes. Never silently retry a lower patch.
4. Commit state, identities and outstanding commands atomically before publication.
   After a crash reopen the store under its writer lock, read the last committed
   record, redeliver outstanding commands using operation IDs for deduplication
   and acknowledge durable publication. An early reply cannot advance another
   wait. Reconcile external effects before repeating work.
5. On a bad rollout stop admissions and affected writers. Preserve records and
   artifacts. Route new starts to a separate known-good store. Restore the prior
   catalog offline only after checking every record. Neither the original nor the
   last-used identity may name the bad build, and all saved pins must remain
   available. This includes workflows started on the bad build that have never
   resumed. Restoring a catalog alone leaves those workflows pinned to it.
   If any record names the bad build, retain all used builds and ship a qualified
   higher corrective patch. Never rewind committed state or edit a pin. No automatic
   migration exists. Drain incompatible workflows on the original stack, compile
   fresh modules for new executions and require a separate approved RFC for conversion.

## Review evidence

The [recovery matrix and commands](../../../../experiments/native-runtime/qualification/README.md)
record passing backward resume, reverse format refusal, crash, missing artifact,
downgrade and catalog recovery cases. [Recovery.java](../../../../experiments/native-runtime/qualification/Recovery.java)
compares all seven responses with the old control. The [shared runtime measurements](../../../../experiments/native-runtime/UNIFIED.md)
also check the old compiler's two body programs and nested loop on the patch.
[CheckVersions](../../../../experiments/native-runtime/tests/CheckVersions.java)
covers simulated routing separately.

At runtime revision `c744aecec65d371bff3a0d3a0b7915bdf454e0bc`, `./gradlew :relang-core:test`
passed 1,213 tests including [StepProgramTest](../../../../relang-core/src/test/java/com/relang/bytecode/StepProgramTest.java),
[DurableWorkerTest](../../../../relang-core/src/test/java/com/relang/nodes/DurableWorkerTest.java)
and [GoldenRecoveryTest](../../../../relang-core/src/test/java/com/relang/nodes/GoldenRecoveryTest.java).
The evidence supports the listed pairs only. Require new evidence and RFC approval
before merging any persisted schema change.
