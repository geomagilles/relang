# JVM worker adapter

Use `com.relang.worker.WorkerEngine` from `relang-worker` when a Java
application owns the event loop for a compiled [step program](reference-step.md).
The adapter takes typed protobuf messages. Your application supplies
the clock, stores state and delivers each event. It also runs or routes
the work requested by the program.

## Loading and validating

Compile a script with `com.relang.bytecode.StepProgram.compile(source)`.
For a named entry use `StepProgram.compileModule(module, source, entry)`
or `StepProgram.compileModule(bundle, entry)` for a bundle with imports.
Use the same build for the compiler and worker.

Pass the compiled module bytes to `WorkerEngine.load(compiledModule)`.
Keep those bytes with the execution. After a restart, load the same
module and call `validate(savedState)` with its `StepState`.
Validation checks that Core can restore the position. It returns no
commands and consumes no event, even if a timer is overdue.
If the Core build fingerprint has changed, `load` throws an `IOException` before validation.
Recover the original Core build and compiled module to resume saved executions.
Recompiling with the new build cannot restore their identity. See
[Runtime compatibility](explanation-runtime-versioning.md).
If the module loads but the state belongs to another module,
`validate` throws a `StepException`.

A [managed worker snapshot](reference-state-format.md) uses a different
format. Use [DurableWorker](reference-recovery.md) for a file journal
or a program that calls `request`.

## Sending one event

In the [byte count example](reference-step.md), the host makes two calls
to `step(StepRequest)`. Each returns a `StepResponse`.

1. At 100 ms send a start request with a fresh execution ID. Save the
   suspended state and the `echo` command together. Only after commit
   should the host send the argument 3 to the handler.
2. At 200 ms send the saved state and a completion carrying the command's
   operation ID and the integer 3. The program returns 6. Save the
   terminal state with the record of the consumed event.

A saved state alone is an invalid step request. Use `validate` to check
it and wait for an explicit event to continue. Keep the last committed
state if a request throws `StepException`. Check response diagnostics
before using a returned state. For example, an invalid policy requires
[repair](reference-step.md#payment-commands) before retrying.

For other ways to deliver events see the [CLI](reference-cli.md#one-event-per-process),
[native shared library](reference-native-builds.md#shared-library)
and [Python SDK](reference-python.md).

## Committing terminal evidence

When a start can panic before yielding its first state, use a deferred
start and save that admitted position before sending the resume event.
If the response carries a standalone terminal panic, call
`closePanic(previous, response)` with the admitted position or the last
committed checkpoint. Save the returned state.

For an already closed execution with new `settled_actions`, call
`settleClosed(previous, response)` before committing. A response can
carry the previous state alongside separate receipts to fit the size
limit. Saving only that state would lose the receipts. Persist the
updated ledger with the consumed event and keep the original outcome.

## Storing a step in SQLite or PostgreSQL

Use `WorkerStore` to save a compiled execution across process restarts.
Provide a JDBC `DataSource` for one deployment with auto-commit enabled
on checkout. Use a persistent SQLite file and a connection that unwraps
to Xerial’s `org.sqlite.SQLiteConnection`. Create a `WorkerDatabase` with that data source and call
`migrate()` before serving traffic. This initializes the schema and rejects
unknown versions. Pass the database to the `WorkerStore` constructor.

### Keeping inputs before execution

Call `store.admit(executionId, input, receivedAt)` before evaluating an
event. Pass the receipt time in UTC milliseconds. A new input returns
`true`. Wait for durable admission before acknowledging transport delivery.
A duplicate with the same ID and bytes returns `false`. It keeps its
original time and position if pending. Changed bytes for that ID fail.

Use `store.admitControl(executionId, input, receivedAt)` only for
trusted host controls such as cancellation, resume or blocker changes.
Control admission requires a committed start. The first admission sets the class. Pending controls precede ordinary
inputs. Both classes retain their own arrival order. If a reply is
blocked, leave it pending, admit the control that clears the blocker
and commit that control first. Recheck the pending head after any
competing write and discard an uncommitted result if the head changes.

For a permanently invalid input such as a malformed start,
`store.reject(executionId, input)` removes the exact pending head from
delivery and keeps its identity for deduplication. It returns false if
the head differs. Submit a corrected start under a new ID. Keep
temporarily blocked replies available for retry.

After restart, read `store.pending(executionId)` in delivery order, even when
the start has no checkpoint yet. Before first delivery to Core,
the host must separately persist the emission time with the event ID
and bytes. The inbox records receipt only. If an event arrives at 100 ms
and first reaches Core at 500 ms, set `nowMillis` to 500, including on
a retry after a crash. Commit its exact entry with the resulting state. The transaction
removes that pending entry and stores its receipt together. A rollback
leaves it pending. Direct commits without prior admission are available
when the inbox is empty and the caller already retains the event.

### Recording a transition

Build a `WorkerStore.Commit` from the following fields in order.

| Field | What to supply |
| --- | --- |
| `expectedRevision` | Zero to create an execution or the revision you read before the step |
| `module` | The trusted compiled bytes as a protobuf `ByteString` |
| `state` | The resulting `StepState`, including any terminal evidence |
| `input` | An `Entry` identifying the consumed event and its exact bytes |
| `evidence` | A list of entries for operation evidence such as a provider receipt |
| `intents` | Entries for work to publish, in command order |

Each `WorkerStore.Entry` pairs a stable string ID with a `ByteString`
payload. Use nonblank Unicode execution and record IDs without NUL or unpaired
surrogates. Each ID must fit in 1024 UTF-8 bytes on either database. Record IDs are local to the execution and category. The application
encodes the entries and supplies the complete lists. The store cannot
infer a missing command from the state.

For the byte count example, commit the start input, waiting state and
outgoing `echo` intent together at expected revision zero. After commit,
deliver the command using its operation ID. Save the reply input and
terminal state at expected revision one. The second commit has no new
intents.

Use `store.commit(change)` for a single transaction. To include other
database writes, call `database.transaction(work)` and pass the supplied
connection to `store.commit(connection, change)`. Let failures propagate
out of the callback so all its writes roll back. The callback's return
value alone does not commit the transaction. Wait for the outer call
to succeed before acknowledging input or publishing any work.
Keep provider calls outside the transaction.

### Recovering a lost acknowledgment

If the process stops after the database commits, retry the same input
ID and bytes. A new commit returns `true`. An identical input returns
`false` without advancing the revision. Skip dependent writes on that
path. A conflicting payload or stale revision for a new input raises
`SQLException`. Reload before deciding whether the input still applies.

Use `store.load(executionId)` to read an optional snapshot containing
the revision, module and state. Read the corresponding entries with
`store.records(snapshot, kind)` to exclude later commits by other workers.
Use `store.records(executionId, kind)` for the latest history. Select the
category with `WorkerStore.Kind.INPUT`,
`EVIDENCE` or `INTENT`. A stored intent records requested work. It
does not prove delivery. Reconcile uncertain outcomes before retrying
an external action. See [lost replies](reference-step.md#reconciling-lost-replies).

The store retains records after closure. Back up the entire database
and matching application build together. Stop writers before restoring
a backup.
