# 096 — Make SQLite the default for JVM script runs

[Roadmap](../../ROADMAP.md#durable-local-runtime) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§9.3](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#93-policy-visibility) · [§9.4](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#94-runtime-diagnostics)

**Requires** 095

**Inventory** [HOST, SAVE, STEP, WORK](../../LANGUAGE.md)

## Scope

Make `relang program.re` create a new durable run and drive it automatically. Accept `--id ID` for a caller-assigned ID. Keep terminal records available for later inspection. Use the same store for resume, list, inspect and cancel.

Run one foreground tree through the embedded worker. Keep `relang-worker` listening for multiple roots. See [increment 109](../109-runtime-worker/README.md).

Bootstrap the SQLite-only SmallRye profile and shared database manager for foreground execution. Follow the shared [extraction plan](../099-runtime-boundary/extraction.md).

## Acceptance

Run a script twice from the same directory while the first run is suspended. Verify separate IDs and outputs. Resume the first by ID after renaming its file. A new invocation never guesses which run to resume.

## Consumers and existing evidence

Extend the [launcher tests](../../../relang-runner/src/test/java/com/relang/LauncherProcessTest.java)
and [WorkerEngineTest](../../../relang-worker/src/test/java/com/relang/worker/WorkerEngineTest.java).
Check the [CLI](../../../relang-docs/topics/reference-cli.md) and
[worker host](../../../relang-docs/topics/reference-worker.md) against the shared local runtime rules.
