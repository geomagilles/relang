# Runtime Versioning and Compatibility

An order is waiting for payment when you deploy a new release. Can the new runtime
finish the order? First check which program the order started with. Then check
which runtime can read its saved state and continue from the same wait.

## What must stay the same?

In ReLang v0.1, `codeVersion` identifies the exact set of compiled modules,
including the signatures of linked actions. If you change a compiled module,
the program needs a new `codeVersion`. Keep the original build available for
orders already in progress, even if you still have their source code.

Before running workflow code or dispatching outstanding work, the runtime checks
the code version and snapshot format. A different code version causes
`IncompatibleCode` under the portable v0.1 rules. An unsupported snapshot format
also blocks recovery. In both cases the original state stays intact.

A runtime can offer explicit migration as an extension. It must validate the
converted state separately before switching versions. Installing a patch does
not migrate a workflow to new code.

## How to read a runtime version

The native runtime uses `generation.family.patch`. In `0.1.1`, each number
answers a different question.

| Part | Meaning | When it changes |
|---|---|---|
| Generation (`0`) | Which runtime formats and execution machinery are compatible? | A breaking runtime change requires a new generation in production. During development, generation stays at zero and incompatible experiments use separate stores and catalogs. |
| Language family (`1`) | Which ReLang releases share compatible execution semantics? | A language change that breaks those semantics starts a new family and resets the patch to zero. Several language releases can share a family. |
| Patch (`1`) | Which compatible fix is installed? | A higher patch must read earlier modules and saved states on the same line and preserve results, operation IDs and observable effects. |

The runtime version is independent of the ReLang language release and the
application's `codeVersion`. The native calling interface (ABI), compiled module
format and snapshot format also have separate compatibility checks. For example,
two libraries can both implement ABI 1 while only one can load your compiled
`.rbc` file.

## Which runtime resumes the order?

The following behavior is implementation-defined. Identify the component that
saved the execution before choosing a recovery procedure.

**Durable worker.** A version 1 worker snapshot requires the matching runtime
build, source, execution backend, bindings and frame layout. Keep that worker
available until its workflows finish. A higher patch number alone cannot satisfy
the build check.

**Native step runner.** The prototype archives the original module and runtime
library by SHA-256 digest. Its workflow record tracks both the original and the
last-used runtime. For a resume, it selects the highest installed patch above
the last-used version with the same generation, language family and ABI.
Otherwise it keeps the exact last-used binary.

Suppose the order started on `0.1.0` and the operator makes `0.2.0` the default
for new orders. Assume the libraries share the same ABI.

| Change | What happens to the waiting order |
|---|---|
| Only the default changes | It stays on `0.1.0`. The new default belongs to a different family. |
| The operator installs a qualified `0.1.1` | The next resume uses `0.1.1` with the original module and saved state. |
| The operator installs a different binary also labeled `0.1.1` | The first registered digest remains the automatic upgrade target. An execution already on either build keeps its exact binary. |
| The selected `0.1.1` library is missing | Resume stops. Restore the exact archived library. Reinstalling `0.1.0` cannot force a downgrade. |

## Operating a rollout

- **Before installation**, test the exact candidate library against archived
  modules and suspended executions from each supported release. Installing a
  patch makes it eligible for existing workflows immediately. An incompatible
  patch can block every older workflow on its line.
- **After a restart**, reopen the original store and read the last committed
  record. Reconcile outstanding commands with the delivery system. Use each
  operation ID to deduplicate publication, then acknowledge durable delivery.
- **If recovery fails**, preserve the record and restore missing artifacts by
  digest. Recompiling the source or editing the saved version can invalidate
  the meaning of saved variables and resume points.
- **If a patch is faulty**, stop affected writers and route new starts to a
  separate known-good store. Restore the previous catalog offline only if all
  saved binaries remain available and no record names the faulty build as its
  original or last-used runtime. Include orders started on the patch that have
  never resumed. If any record names that build, retain the binaries and
  qualify a higher corrective patch.

## See Also

- [How to Suspend and Resume Execution](howto-suspend-resume.md)
- [State Format Reference](reference-state-format.md)
- [Native runner recovery tests and compatibility matrix](https://github.com/geomagilles/relang/blob/specs/experiments/native-runtime/qualification/README.md#recovery-matrix)
- [Proposed runtime compatibility contract (RFC 10)](https://github.com/geomagilles/relang/blob/specs/specs/v0.1/Plan/Governance/10-runtime-compatibility.md)
