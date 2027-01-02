# 098 — Qualify durable local execution across crashes

[Roadmap](../../ROADMAP.md#durable-local-runtime) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation) · [§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§9.4](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#94-runtime-diagnostics)

**Requires** 097

**Inventory** [HOST, SAVE, STEP, WORK](../../LANGUAGE.md)

## Scope

Qualify the installed local commands end to end on fresh stores. Compare uninterrupted and killed runs with the same committed event order through the direct step API and queue worker.

Extend shared recovery qualification with installed CLI lifecycle and ownership checks. See [increment 110](../110-runtime-qualification/README.md).

Qualify the identical shared database and messaging artifacts used by the distributed SQLite profile. Follow the shared [extraction plan](../099-runtime-boundary/extraction.md).

## Acceptance

Run two IDs of one script plus a different program in one local store. Force process loss at registration, claim, send, receipt, timer, child report, cancellation and terminal output. Remove the source. List, inspect and resume each ID independently.

## Consumers and existing evidence

Extend the [launcher tests](../../../relang-runner/src/test/java/com/relang/LauncherProcessTest.java)
and [WorkerRecoveryTest](../../../relang-worker/src/test/java/com/relang/worker/WorkerRecoveryTest.java).
Check the [CLI](../../../relang-docs/topics/reference-cli.md) and
[worker host](../../../relang-docs/topics/reference-worker.md) against the shared local runtime rules.
