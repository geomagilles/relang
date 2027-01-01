# ReLang worker

The JVM adapter runs a compiled step program behind an application-owned
event loop. Load the module with `com.relang.worker.WorkerEngine.load(bytes)`.
Use `validate(StepState)` when reopening a checkpoint. Call `step(StepRequest)`
once per event and handle the entire `StepResponse`. The application owns
atomic persistence, delivery, deduplication and recovery.

See the [JVM worker reference](../relang-docs/topics/reference-worker.md),
[step messages](../relang-core/src/main/proto/step.proto) and
[checked byte count trace](../relang-docs/examples/step/byte-count.re).

## Choosing an entry point

| Use case | Entry point |
| --- | --- |
| Java host with its own store and explicit events | `WorkerEngine` over Core's `StepProgram` |
| File-backed JVM execution and CLI | [DurableWorker and the launcher](../relang-runner/README.md) |
| Native embedding | [Shared library](../relang-native/README.md#shared-library) |
| Python | [Module for direct steps or Runner for managed execution](../relang-docs/topics/reference-python.md) |

Keep compiled step state separate from managed snapshots. Core owns the
transition rules. The [worker roadmap](../development/ROADMAP.md#worker-and-messaging)
places database and queue coordination in this module and external
action execution in the runner. The adapter alone provides no storage,
broker connection or action handlers.

Run `./gradlew :relang-worker:test` from the repository root.

For a standalone terminal panic use `closePanic` with the prior admitted
position. For receipts on a previously closed execution use `settleClosed`.
Save the resulting state as described in
[Committing terminal evidence](../relang-docs/topics/reference-worker.md#committing-terminal-evidence).
