# 095 — Cancel a running or interrupted execution by ID

[Roadmap](../../ROADMAP.md#durable-local-runtime) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§6.7](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#67-ownership-cancellation-and-observation) · [§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§9.4](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#94-runtime-diagnostics)

**Requires** 094, 091

**Inventory** [HOST, SAVE, STEP, WORK](../../LANGUAGE.md)

## Scope

Implement `relang cancel ID` through durable host control. A concurrent caller can request cancellation without taking over a live execution. A stopped execution can process the request without restarting its ordinary work first.

Submit cancellation through the same ordering mechanism as distributed controls. See [increment 108](../108-runtime-correlations/README.md).

Route cancellation through shared database admission and SmallRye control delivery. Follow the shared [extraction plan](../099-runtime-boundary/extraction.md).

## Acceptance

Cancel while the owner sleeps, then repeat against a crashed owner. Kill the process between durable request and application. Recover a single cancellation and distinguish accepted, pending and terminal outcomes in inspection.

## Consumers and existing evidence

Extend the [launcher tests](../../../relang-runner/src/test/java/com/relang/LauncherProcessTest.java)
and [WorkerChildPolicyTest](../../../relang-worker/src/test/java/com/relang/worker/WorkerChildPolicyTest.java).
Check the [CLI](../../../relang-docs/topics/reference-cli.md) and
[worker host](../../../relang-docs/topics/reference-worker.md) against the shared local runtime rules.
