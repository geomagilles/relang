# Step commands and execution identity

A step host runs a compiled program one event at a time. Use
`dispatch(action, argument)` to produce a command and a handle.
The host supplies the reply using the command's operation ID.
`bodySize(body)` returns the number of bytes in a `Bytes` value as an
`Int`. Both built-ins belong to the step compiler.

<code-block lang="text" src="../examples/step/byte-count.re"/>

The start event emits command 0 and saves a wait. The next event
returns 3 for that command, so the program finishes with 6. A transition
can emit several commands. Commit the state and the entire batch before
running effects. Deliver one completion at a time.

Use [`wait`](reference-awaitables.md#selecting-a-handle-or-reading-its-result)
to select the original dispatch handle. The host below delivers one
reply to command 0. Reading the selected handle with `await` returns
42 in that same transition.

<code-block lang="text" src="../examples/awaitables/step-selection.re"/>

## Multiple outstanding commands

`dispatch` takes a `String` named `action` and a transferable value
named `argument`. It returns a handle whose result is supplied by the
host. `bodySize(body: Bytes): Int` counts bytes locally without emitting
a command. Give a reply a concrete type before using operations that
need one, such as numeric comparison.

The program below sends two commands before its first wait. The host
completes command 1 first. The program still needs command 0, so that
event leaves the wait unchanged. Once command 0 completes, reading the
saved reply to command 1 takes no further transition.

<code-block lang="text" src="../examples/step/queued-replies.re"/>

The trace uses zero-based positions for readability. A real host sends
the operation ID from each command. Deliver replies against the most
recent state. Reusing the state from the start would lose the early reply.

## Deciding what to return

The final result and each command argument must be transferable.
Returning a handle directly would leave its operation table behind.
Wait for the result, or end with `unit` when the caller needs no value.
The compiler also checks explicit top-level returns.

### Reporting a provider error

A host can complete a command with a failure. Model that possibility
with `Int | Failure` when a provider normally returns an integer. A
`match` lets the program recover locally. Using `catch return` instead
propagates the failure. A reply with an incompatible data type is a
separate problem. The typed destination rejects it before code can
send a dependent command.

A step host encodes an `ActionFailed` reply in the `failure` field of
`LocalValue`. Use `ReLangFailure.dispatch` on the JVM with the execution ID,
command operation ID, observation time in milliseconds, action name and reason.
This produces the `dispatch` family with a `DispatchError`. Keep the same
reply for replay. A message alone cannot establish the origin.
See [failure validation](reference-state-format.md#failure-identity-and-causes)
and the [Python equivalent](reference-python.md#reporting-an-action-failure).

## Identifying the execution

`self.id` identifies the execution. `self.createdAt` stays fixed when
the event clock advances. A root has no parent, so `self.parentId` is
`none`. See [execution identity](reference-state-format.md#execution-identity)
for a module that returns its ID after a reply.

A resume event can advance a ready execution, but it does not supply a
missing reply. Here the host resumes once without satisfying the wait.
The final expression compares the original execution identity to the
values after the reply.

<code-block lang="text" src="../examples/step/identity.re"/>

## Choosing a host

The step interface has no worker timers, provider requests, signals or
composite waits. For those operations see [worker support](reference-operations.md). To try individual replies locally, use the [reference runner](reference-runner.md).
To supply events yourself, see [the CLI protocol](reference-cli.md#one-event-per-process),
[native embedding](reference-native-builds.md) or [Python](reference-python.md).
