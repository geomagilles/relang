# 086 — Create and recover child executions

[Roadmap](../../ROADMAP.md#worker-and-messaging) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§6.7](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#67-ownership-cancellation-and-observation) · [§6.3](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#63-startup-and-identity) · [§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)

**Requires** 085, 042, 043

**Inventory** [CALL, WORK, SAVE, STEP](../../LANGUAGE.md)

## Scope

Drive spawn from a committed parent intent. Use the operation ID as child ID, maintain independent checkpoints and send ChildReported from the durable terminal outcome.

## Acceptance

Race creation with cancellation on different workers. Recover either one child or durable proof of prevented creation. Crash after child completion before reporting and replay the report without changing the winner.

## Lemline reuse

Evaluate Lemline ParentRepository and fork correlation patterns against SpawnWorkerTest and ChildDeadlineWorkerTest. Preserve the existing creation fence.

Apply the [shared worker constraints](../../ROADMAP.md#worker-and-messaging) to this increment.
