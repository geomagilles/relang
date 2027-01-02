# 097 — Package the durable runtime for the native interpreter

[Roadmap](../../ROADMAP.md#durable-local-runtime) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§3.4](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#34-code-and-snapshot-compatibility) · [§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation) · [§9.4](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#94-runtime-diagnostics)

**Requires** 096, 064

**Inventory** [HOST, SAVE, STEP, WORK](../../LANGUAGE.md)

## Scope

Bring the same default and management commands to the native `relang` executable. Keep SQLite and scheduling in the host. Preserve Core, standalone compiler, shared library and managed ABI boundaries.

Package the embedded loop, runner and SQLite adapters independently of broker clients. See [increment 101](../101-runtime-sqlite/README.md).

Include the extracted SQLite database layer, connector and SmallRye runtime in the local image. Follow the shared [extraction plan](../099-runtime-boundary/extraction.md).

## Acceptance

Install the native distribution in a clean directory. Run a timer and configured action, kill the process, remove the source and resume by ID. Compare output, events, list, inspect and cancellation with the JVM.

## Consumers and existing evidence

Extend the [launcher tests](../../../relang-runner/src/test/java/com/relang/LauncherProcessTest.java)
and [WorkerStoreTest](../../../relang-worker/src/test/java/com/relang/worker/WorkerStoreTest.java).
Check the [CLI](../../../relang-docs/topics/reference-cli.md) and
[worker host](../../../relang-docs/topics/reference-worker.md) against the shared local runtime rules.
