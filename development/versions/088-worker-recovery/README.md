# 088 — Qualify worker recovery across all four transports

[Roadmap](../../ROADMAP.md#worker-and-messaging) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation) · [§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§9.4](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#94-runtime-diagnostics)

**Requires** 086, 087

**Inventory** [HOST, SAVE, STEP, WORK](../../LANGUAGE.md)

## Scope

Ship a repeatable deployment and recovery suite for the four supported database and messaging pairs. Compare against direct JVM transitions using identical committed event order.

## Acceptance

Run a parent that spawns a child, waits for approval and issues a timed action. Interrupt each commit and publication boundary, restart and compare terminal results, command identities, receipts and surviving work.

Repeat the [045](../045-immediate-map/README.md) fourth-item crash and reply redelivery on each transport. Require the saved result prefix and exactly one update to the shared total.

## Lemline reuse

Reuse Lemline integration fixtures, broker startup tests and shutdown scenarios. Publish one backend matrix with exact versions and reproducible commands.

Apply the [shared worker constraints](../../ROADMAP.md#worker-and-messaging) to this increment.
