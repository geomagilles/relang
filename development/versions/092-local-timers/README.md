# 092 — Drive local timers and deadlines automatically

[Roadmap](../../ROADMAP.md#durable-local-runtime) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§6.5](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#65-timers-and-deadlines) · [§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)

**Requires** 090, 106

**Inventory** [HOST, SAVE, STEP, WORK](../../LANGUAGE.md)

## Scope

Drive the local scheduler until completion or an external wait. Persist absolute deadlines and turn clock observations into explicit `TimerFired` or deadline `Tick` events, one per Core transition.

Use the shared scheduler for timers and retries. The foreground host handles sleeping and waking. See [increment 106](../106-runtime-scheduling/README.md).

Use the extracted wait and retry repositories with the embedded SmallRye SQLite channel. Follow the shared [extraction plan](../099-runtime-boundary/extraction.md).

## Acceptance

Start [the order script](../../../examples/order.re), kill the process during its one-second wait and resume after expiry. Obtain 42 once without another second of waiting. Resume early and wait only for the remaining duration.

## Consumers and existing evidence

Extend the [launcher tests](../../../relang-runner/src/test/java/com/relang/LauncherProcessTest.java)
and [WorkerTimerTest](../../../relang-worker/src/test/java/com/relang/worker/WorkerTimerTest.java).
Check the [CLI](../../../relang-docs/topics/reference-cli.md) and
[worker host](../../../relang-docs/topics/reference-worker.md) against the shared local runtime rules.
