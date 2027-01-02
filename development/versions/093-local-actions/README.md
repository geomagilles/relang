# 093 — Run configured actions and reconcile uncertain attempts

[Roadmap](../../ROADMAP.md#durable-local-runtime) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§6.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#61-effect-boundary) · [§6.10](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#610-limiting-action-dispatch) · [§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation) · [§9.3](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#93-policy-visibility)

**Requires** 092, 105

**Inventory** [HOST, SAVE, STEP, WORK](../../LANGUAGE.md)

## Scope

Connect committed local commands to the echo handler and configured linked action runners. Feed replies and deadlines through the same durable inbox. Preserve group limits, retry policy and provider evidence.

Bind local providers to the shared in-process action path. See [increment 105](../105-runtime-activities/README.md).

Use the extracted activity adapter and the same SmallRye completion channel contract as the distributed worker. Follow the shared [extraction plan](../099-runtime-boundary/extraction.md).

## Acceptance

Run an echo of 41 followed by a timer and return 42 without manually delivering events. Then kill a payment fixture after the effect and before receipt commit. Resume by ID and reconcile the same attempt with exactly one observed payment.

## Consumers and existing evidence

Extend the [launcher tests](../../../relang-runner/src/test/java/com/relang/LauncherProcessTest.java)
and [WorkerActionTest](../../../relang-worker/src/test/java/com/relang/worker/WorkerActionTest.java).
Check the [CLI](../../../relang-docs/topics/reference-cli.md) and
[worker host](../../../relang-docs/topics/reference-worker.md) against the shared local runtime rules.
