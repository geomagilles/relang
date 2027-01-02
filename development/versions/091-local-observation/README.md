# 091 — List and inspect local executions without advancing them

[Roadmap](../../ROADMAP.md#durable-local-runtime) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§9.4](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#94-runtime-diagnostics) · [§6.3](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#63-startup-and-identity) · [§9.3](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#93-policy-visibility)

**Requires** 090, 073, 072

**Inventory** [HOST, SAVE, STEP, WORK](../../LANGUAGE.md)

## Scope

Complete `relang list`, add `relang inspect ID` and correlate `--trace` across start and resume. Separate owner activity from committed lifecycle, waiting reason and surviving obligations.

Expose the last committed status through a read-only local projection. See [increment 109](../109-runtime-worker/README.md).

Query shared repositories through a read-only database session without starting messaging. Follow the shared [extraction plan](../099-runtime-boundary/extraction.md).

## Acceptance

List concurrent runs of one program in stable creation order with ID, program label, creation time and status. Inspect a stopped execution with an overdue timer twice. No timer is queued and no revision, lease or receipt changes.

## Consumers and existing evidence

Extend the [launcher tests](../../../relang-runner/src/test/java/com/relang/LauncherProcessTest.java)
and [WorkerLoopTest](../../../relang-worker/src/test/java/com/relang/worker/WorkerLoopTest.java).
Check the [CLI](../../../relang-docs/topics/reference-cli.md) and
[worker host](../../../relang-docs/topics/reference-worker.md) against the shared local runtime rules.
