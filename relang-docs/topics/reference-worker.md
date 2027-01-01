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
