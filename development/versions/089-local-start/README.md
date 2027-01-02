# 089 — Register durable local executions in SQLite

[Roadmap](../../ROADMAP.md#durable-local-runtime) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§3.4](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#34-code-and-snapshot-compatibility) · [§6.3](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#63-startup-and-identity)

**Requires** 110, 075

**Inventory** [HOST, SAVE, STEP, WORK](../../LANGUAGE.md)

## Scope

Offer an opt-in local start for simple scripts. Reserve the ID, immutable compiled bundle, entry, arguments, clock, matching build and binding identities, policy and recoverable Start before dispatch. Include a minimal read-only `relang list` so a crash before printing the ID is recoverable.

Commit the catalog entry, immutable module reference and root-scoped SQLite start message together. See [increment 101](../101-runtime-sqlite/README.md).

Register the local catalog through the extracted database and SQLite queue modules. Follow the shared [extraction plan](../099-runtime-boundary/extraction.md).

## Acceptance

Run the same script twice without an ID and observe distinct UUIDv7 roots. Race two starts with `--id order-123` and accept exactly one. Reject reuse even after closure. Crash before and after registration and before output. Discover every committed start and no partial rows.

## Consumers and existing evidence

Extend the [launcher tests](../../../relang-runner/src/test/java/com/relang/LauncherProcessTest.java)
and [WorkerStoreTest](../../../relang-worker/src/test/java/com/relang/worker/WorkerStoreTest.java).
Check the [CLI](../../../relang-docs/topics/reference-cli.md) and
[worker host](../../../relang-docs/topics/reference-worker.md) against the shared local runtime rules.
