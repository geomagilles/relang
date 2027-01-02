# 094 — Recover child executions and external waits locally

[Roadmap](../../ROADMAP.md#durable-local-runtime) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§6.6](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#66-signals) · [§6.7](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#67-ownership-cancellation-and-observation) · [§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)

**Requires** 093, 108

**Inventory** [HOST, SAVE, STEP, WORK](../../LANGUAGE.md)

## Scope

Drive child creation, reports and signal matching within the selected root. Persist external waits when there is no local progress. Define how a trusted host supplies explicit typed input to the local inbox.

Drive shared branch, child and signal coordination within the selected root. See [increment 108](../108-runtime-correlations/README.md).

Use shared fork, parent and listener repositories with root-scoped SQLite delivery. Follow the shared [extraction plan](../099-runtime-boundary/extraction.md).

## Acceptance

Spawn a child, accept approval before the receive, then kill the host after child completion. Resume the parent with no source. Apply one report and one matching event, keeping the original approval receipt.

## Consumers and existing evidence

Extend the [launcher tests](../../../relang-runner/src/test/java/com/relang/LauncherProcessTest.java)
and [WorkerChildTest](../../../relang-worker/src/test/java/com/relang/worker/WorkerChildTest.java).
Check the [CLI](../../../relang-docs/topics/reference-cli.md) and
[worker host](../../../relang-docs/topics/reference-worker.md) against the shared local runtime rules.
