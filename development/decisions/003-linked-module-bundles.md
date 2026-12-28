# 003 — Linked module bundles

**2026-12-28 · Conditional maintainer approval, pending verification · [009](../versions/009-module-graph/README.md)**

The [module rules at 2f7998c](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#53-modules)
allow separate files with private names and re-exports. [002](002-named-entry-contracts.md)
bound a start to one module. A root-only digest could accept the wrong dependency
after restart. Absolute paths would prevent relocation. Looking up imports at
resume time would depend on mutable files and make recovery after source deletion unsafe.

## Decision

Resolve the reachable files before executing a public entry. Keep single-file
declarations unqualified. Link multiple files by the defining module and name.
Aliases refer to that identity. Use a single allocation sequence for resumable
sites in the closure and store the qualified caller and callee with each point.
Check host values against the linked declarations, including record field types.

[ModuleFile](../../relang-core/src/main/java/com/relang/bytecode/ModuleFile.java)
uses the exact tag `ReLang-step/5/truffle-25.6.5.1`. Write the selected public name between the
root module and the resolved function in the entry header. Two aliases for the
same function have distinct digests. Retain the parameter descriptors. Replace the single source with a 32-bit file count followed by entries
sorted by relative path. Each entry has a Java UTF path and 32-bit byte length
followed by UTF-8 source bytes. Scripts use the single path `module.re`. Source
constants reference a UTF path. Source sections include this path before the
UTF-16 start and length. Reject unknown paths and invalid ranges on load.
The module digest covers the complete artifact. Only load trusted compiler output.

The interpreter and standalone host carry a canonical source bundle with the
root name and sorted module names paired with base64-encoded UTF-8 text. Launch
identity includes the selected entry and arguments. Any source edit, including
a comment in a dependency, changes the identity. Checkpoint fields, step request
fields and the native ABI stay unchanged.

## Recovery and rollout

Publish the compiler, runtime and matching bundles together. Reject an unknown
artifact tag or mismatched module before consuming an event or dispatching work.
Retain the original checkpoint and restore its matching executable and artifact.
Never relabel a checkpoint. The [verification record](../versions/009-module-graph/verification.md)
covers two suspended private helpers, mismatched source rejection, restart,
relocation and native consumption. [010](../versions/010-build-identity/README.md)
owns broader build identity and outbox admission.

The [snapshot policy](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md) and
[runtime contract](../../specs/v0.1/contracts/10-runtime-compatibility.md) apply.
The canonical contract 10 update remains pending in a separate maintainer PR.
