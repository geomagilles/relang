# 076 — Define the worker boundary and Lemline reuse

[Roadmap](../../ROADMAP.md#worker-and-messaging) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§6.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#61-effect-boundary) · [§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries)

**Requires** 044, 063, 075

**Inventory** [HOST, STEP](../../LANGUAGE.md)

## Scope

Introduce a buildable relang-worker module with a Core adapter and a test host. Map the existing DurableWorker, CLI, JVM, native and Python entry points before moving responsibilities. Keep action execution in relang-runner.

## Acceptance

Run a start and an explicit reply through the adapter and the existing JVM path. Compare state, IDs and commands. Reload alone emits nothing. Check Core has no worker, database or broker dependency.

## Lemline reuse

Inventory Lemline queue clients, connectors, SQL repositories, request handling and tests by revision. Record reusable dependencies, extraction candidates, adaptations and exclusions. Resolve licensing and Kotlin, Quarkus and native constraints before importing code.

Use this starting inventory for the extraction review.

| Lemline source | ReLang consumer | What to check first |
| --- | --- | --- |
| `lemline-runner-common` | 077, 078, 083 | Separate transaction, repository and outbox code from workflow instance models. |
| `lemline-runner-messaging-sqlite` and `lemline-runner-messaging-pgmq` | 079, 080 | Reuse queue SQL, visibility and settlement tests. Check whether a caller can supply the transaction. |
| `lemline-runner` messaging and integration tests | 081, 082 | Assess the SmallRye connectors, topology, shutdown and redelivery fixtures. |
| `lemline-runner-waits`, `-retries`, `-parents` and `-listeners` | 084–087 | Retain scheduling and correlation mechanisms that preserve Core decisions. |
| `lemline-core` HTTP processor | 085 | Isolate request execution from workflow evaluation. Keep provider calls in the action runner. |

Apply the [shared worker constraints](../../ROADMAP.md#worker-and-messaging) to this increment.

See the [component assessment](reuse.md) for reuse decisions and transaction constraints.

Before persistence in 083, project standalone panics from the prior admitted position with `closePanic` and detached settlements on closed owners with `settleClosed`. The host commits the resulting state with the input.
