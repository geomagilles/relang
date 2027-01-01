# 077 — Persist worker transactions in SQLite and PostgreSQL

[Roadmap](../../ROADMAP.md#worker-and-messaging) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§3.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#32-execution-state) · [§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)

**Requires** 076

**Inventory** [SAVE, HOST](../../LANGUAGE.md)

## Scope

Persist execution identity, pinned code, checkpoint, revision, inbox, operation evidence and outgoing intents in both databases. Provide transactional access for worker clients.

## Acceptance

Race two writers on one revision. Exactly one commits. Crash before commit and after commit, reopen in another process and verify all records agree. Reject incompatible code without changing state.

## Lemline reuse

Evaluate DatabaseConfig, MigrationManager, column bindings and repository operations in lemline-runner-common. Separate reusable SQL from InstanceMessage fields.

Apply the [shared worker constraints](../../ROADMAP.md#worker-and-messaging) to this increment.
