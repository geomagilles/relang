# Runtime Versioning and Compatibility

An order is waiting for payment when you deploy a new release. Can the new
runtime finish the order? Start by identifying what saved the execution.

| How you run the program | Where to look | What can resume it |
|---|---|---|
| The JVM launcher `relang-core`, the native interpreter `relang`, an executable built by `relangc`, or a host using `DurableWorker` | A JSON or Protobuf checkpoint, sibling `.inbox` journal and `.blobs` directory | A worker with the matching build, source and bindings |
| The `WorkflowRunner` prototype in `experiments/native-runtime` | A store directory containing `runtimes/`, `modules/` and `executions/` | The last-used shared library or a compatible higher patch, with the original compiled module, language identity and action signatures |

The next section covers the portable ReLang v0.1 rules. The worker and native
step runner sections describe implementation-defined behavior.

## What must stay the same?

In the portable ReLang v0.1 model, `codeVersion` identifies the exact compiled
module set, including linked action signatures. Changing a compiled module
requires a new identifier. An implementation can also include the runtime
build in that identifier, so unchanged source alone cannot guarantee recovery.

Before executing workflow code or dispatching outstanding work, the runtime
checks the code version and snapshot format. The specification calls a code
mismatch `IncompatibleCode`. An unsupported snapshot format also blocks
recovery. Both refusals preserve the original state.

Cross-version migration is an optional extension. It requires separate
validation of the converted state. Installing a patch does not migrate an
order to new application code.

## Upgrading a durable worker

The current worker computes `codeVersion` from the runtime build fingerprint,
source digest and binding version. A runtime source change can therefore
invalidate an existing checkpoint even if the order program and release label
stay the same. The [worker checkpoint and journal](reference-state-format.md) must
belong to the same execution. The worker also checks the backend and frame layout.

Send new orders to the new build. Keep the original build, source and bindings
available for existing orders until they finish. The worker has no automatic
patch selection. If resume fails, check the diagnostic before retrying.

- `[RL3006] IncompatibleCode: compiled build changed` means the worker needs
  the original runtime build.
- `[RL3006] IncompatibleCode: host bindings changed` means the worker needs
  the original binding version.
- `[RL3006] IncompatibleCode: Source code has changed since suspension` means
  the worker needs the original source and imports. For modules, restore the
  same entry and exact `--args` JSON, including whitespace.

After a crash, check the operation history before sending a payment request.
The worker records its intent before dispatch, so a missing reply can mean
the payment already went through. If the outcome is unknown, the host must
reconcile the attempt through the worker API.

- Call `confirm` with the result and a verified provider receipt.
- Call `invalidate` only with evidence that the payment had no effect and a
  provider guarantee that delayed or stale requests can no longer take effect.

Without either form of evidence, leave the attempt unresolved. Reusing the
operation ID alone does not make another payment attempt safe.

## How the native step runner selects a library

The prototype loads a shared step library. The library's
`generation.family.patch` label is separate from the language release and
the application code identity. For example, `0.1.1` has three parts.

| Part | Meaning | When it changes |
|---|---|---|
| Generation (`0`) | Which runtime formats and execution machinery are compatible? | A breaking runtime change requires a new generation in production. During development, generation stays at zero and incompatible experiments use separate stores and catalogs. |
| Language family (`1`) | Which ReLang releases share compatible execution semantics? | A language change that breaks those semantics starts a new family and resets the patch to zero. Several language releases can share a family. |
| Patch (`1`) | Which compatible fix is installed? | A higher patch must read earlier modules and saved states on the same line and preserve results, operation IDs and observable effects. |

The native calling interface (ABI), compiled module format and snapshot format
have separate compatibility checks. Two libraries can both implement ABI 2
while only one can load your compiled `.rbc` file.

`WorkflowRunner` derives its own `codeVersion` from the SHA-256 digest of
the original `.rbc` file, the language identity and the host's action signatures.
Change the binding manifest whenever a signature changes. The store archives
modules and libraries by digest and records the original and last-used runtime
for each execution. Its catalog tracks the highest registered patch separately
for each generation, language family, ABI and exact language identity.
A host with a different language identity can register a patch in the same store
without changing which library the original host selects.

On resume, the runner selects that patch if it is newer than the last-used
version. Otherwise it keeps the exact last-used binary.

Suppose the order started on `0.1.0` and the operator makes `0.2.0` the default
for new orders. Assume the libraries share the same ABI and language identity.

| Change | What happens to the waiting order |
|---|---|
| Only the default changes | It stays on `0.1.0`. The new default belongs to a different family. |
| The operator installs a qualified `0.1.1` | The next resume uses `0.1.1` with the original module and saved state. |
| The operator installs a different binary also labeled `0.1.1` | The first registered digest remains the automatic upgrade target. An execution already on either build keeps its exact binary until a higher patch is installed. |
| The selected `0.1.1` library is missing | Resume stops. Restore the exact archived library. Reinstalling `0.1.0` cannot force a downgrade. |

## Operating a native step runner rollout

1. **Test the exact library** in a separate store with a suspended execution,
   its original module and its binding manifest. Registering a higher patch
   makes it immediately eligible for workflows with the same language identity
   on its line.
2. **Before installation**, stop the runner and back up the catalog files
   (`runtimes/*.latest`). Record which files exist. Registration replaces the
   entry for the affected line, and the runner keeps no catalog history.
3. **After a restart**, reopen the original store and call `ready(id)` before
   publishing a pending command. Use `read(id)` only for inspection. Reconcile
   outstanding commands with the delivery system. Use each
   operation ID to deduplicate publication, then acknowledge durable delivery.
4. **If artifacts are missing**, preserve the record and restore the exact
   module or library by digest. Recompiling the source can change the meaning
   of saved variables and resume points.

If a patch is faulty, stop affected writers and route new starts to a separate
known-good store. Resetting the default to `0.1.0` in the same store still
selects a registered `0.1.1` for new orders on that line.

Restore the affected catalog entry from the backup offline only if all saved
binaries remain available and no record names the faulty build as its original
or last-used runtime. Check orders started on the patch even if they have never
resumed. If any record names that build, retain the binaries and qualify a
higher corrective patch.

## See Also

- [How to Suspend and Resume Execution](howto-suspend-resume.md)
- [State Format Reference](reference-state-format.md)
- [Historical runner/1 recovery matrix](https://github.com/geomagilles/relang/blob/specs/experiments/native-runtime/qualification/README.md#recovery-matrix)
- [Proposed runtime compatibility contract (RFC 10)](https://github.com/geomagilles/relang/blob/specs/specs/v0.1/contracts/10-runtime-compatibility.md)
