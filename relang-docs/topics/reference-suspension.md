# Suspension and recovery

A program can stop in the middle of an expression and finish in another
process. A worker saves enough information to continue at the unresolved
wait. The program does not need to reconstruct the call stack itself.

## Which parts run again?

Suppose a price is available now but shipping takes an external call.
The worker's echo provider returns the amount passed to it.

<code-block lang="text" src="../examples/suspension/saved-operand.re"/>

| Transition | What runs | What remains to do |
| --- | --- | --- |
| Start | Call `charge(20)` and wait | Obtain the first value, evaluate the right operand and add |
| First reply | Return 20 and call `charge(3)` | Keep 20 while the second call waits |
| Second reply | Return 3 and add | Return 23 |

The second restart continues inside the second call. Repeating the
first call would send an extra request. If both requests should start
before either wait, create both handles first and [join them](reference-coordination.md).
To keep each outcome even when one fails, [await a list](reference-list-await.md).

A [random draw](reference-random.md#following-the-sequence-across-a-restart)
in the left operand survives a wait in the right operand. Restoring that
value leaves the next draw available.

Every unfinished caller resumes with its own local values and pending
operations. This also applies when [functions call each other](reference-functions.md#a-wait-in-a-fallback)
and a wait occurs several calls deep.

## Waiting for a backup

A backup request inside `catch` starts only after the primary result is a
failure. Here the worker reports that the stock service is unavailable.
Its echo provider then returns an estimate of 20.

<code-block lang="text" src="../examples/suspension/backup.re"/>

At the first restart the worker receives the failure and starts the estimate.
It saves the earlier operand 3 and the wait inside `estimate`. The second
restart resumes that wait without calling `price` again. The estimate succeeds,
so the final fallback of zero is skipped. A successful primary would skip
both backups and need just one reply. See the [two runs of a stock check](tutorial-failures.md#try-a-backup-only-on-failure).

A [named handler](reference-failures.md#naming-a-failure) also keeps the
original failure across its own waits. With `await stock catch return`,
a failed wait exits the enclosing function before any later request starts.

## What survives?

The saved execution includes live locals, earlier operands, pending
operations and recorded outcomes. Several names can refer to one operation.
A value already read from that operation stays fixed even when its state
changes. A new read sees the current outcome. A [saved selection](reference-awaitables.md#saving-a-selection)
from `wait` also survives a restart. Collect it with `await` to read the original result.

<code-block lang="text" src="../examples/suspension/saved-alias.re"/>

A branch that never runs cannot suspend. For example, a present value
skips the right side of [`??`](reference-optionals.md#when-a-fallback-suspends).
The same rule applies to Boolean short-circuiting. By contrast, safe
arithmetic evaluates both operands even if one is absent.

## What the host must do

A worker must persist the state before dispatching effects and supply the
next event. An unresolved wait can survive many restarts. Restarting alone
cannot invent a provider reply. A due timer can advance when the worker
delivers its firing.

- With the [file launcher](howto-suspend-resume.md), start with `--input`
  and `--state-out`. On each subsequent invocation supply `--event`,
  `--state-in` and `--state-out`. Keep the checkpoint, journal and blob
  directory together. Leave the
  lock file in place. A suspended run exits with status 75. To see which
  operation woke the program, [trace the execution](reference-cli.md#tracing-a-saved-execution)
  across both processes.
- With a [step host](reference-step.md), save the response and command batch
  together. Include new timer registrations and withdrawals. Supply one
  event against the latest state. Use [an explicit firing](reference-step.md#delivering-a-timer)
  for each due timer.
- With either host, keep the same program and compatible runtime identity.
  Follow the [compatibility checks](explanation-runtime-versioning.md) if
  recovery refuses the saved code.

A terminal panic cannot be resumed as a pending wait. A resource limit may
leave a worker suspended with its input retained. See [state formats](reference-state-format.md)
for the saved information and [failure handling](reference-failures.md)
for outcomes the program can inspect. For a retained input, follow the [host recovery rules](reference-recovery.md#resource-limits-and-panic).
