# 090 — Resume by ID with exclusive execution ownership

[Roadmap](../../ROADMAP.md#durable-local-runtime) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§3.4](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#34-code-and-snapshot-compatibility) · [§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)

**Requires** 089

**Inventory** [HOST, SAVE, STEP, WORK](../../LANGUAGE.md)

## Scope

Implement `relang resume ID` against the stored module and entry, including a committed start that has yet to run. Restore the exact input position and drive only that root and its owned work. Surface a durable waiting state until the relevant handler is available.

Resume the selected tree from its eligible continuation or parked wait. The catalog locates the run without maintaining a parallel checkpoint. See [increment 100](../100-continuation-envelope/README.md).

Acquire root ownership through the shared SQLite repository before enabling the SmallRye subscription. Follow the shared [extraction plan](../099-runtime-boundary/extraction.md).

## Acceptance

Delete the source and imports after suspension. Restart from another process by ID, preserving arguments and partially evaluated operands. Race two resumes. Only one can drive the execution. Kill the owner and recover with no lost or repeated transition.

## Consumers and existing evidence

Extend the [launcher tests](../../../relang-runner/src/test/java/com/relang/LauncherProcessTest.java)
and [WorkerTransitionTest](../../../relang-worker/src/test/java/com/relang/worker/WorkerTransitionTest.java).
Check the [CLI](../../../relang-docs/topics/reference-cli.md) and
[worker host](../../../relang-docs/topics/reference-worker.md) against the shared local runtime rules.
