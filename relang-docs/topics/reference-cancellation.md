# Canceling work

If a reminder is no longer needed, call `cancel()` on its timer.
The worker withdraws the timer immediately. Anyone holding a copy of
the handle sees the same [failure](reference-failures.md#failure-variants).

<code-block lang="text" src="../examples/cancellation/timer.re"/>

The alias exposes only the result type. It still refers to the same
timer. Here `ActionCanceled` tells you that the request took effect.
Its `reason.code` is `"requested"` because the program asked to stop it.

## Canceling several operations

Both `handle.cancel()` and `tasks.cancel()` take no arguments and
return `Unit`. Use a handle or a list of handles as the receiver.
Passing a list of delays or identifiers produces `RL2010`.

<code-block lang="text" src="../examples/cancellation/invalid.re"/>

Keep the handles when you start the work. The worker evaluates the
list elements from left to right before making any cancellation requests.

<code-block lang="text" src="../examples/cancellation/timers.re"/>

The compiler infers `Unit` for `stopped`. Each distinct pending
operation receives one request. Repeating the call or including the
same handle twice preserves the first reason and any settled result.
For an empty list, declare the element type, for example
`let tasks: [*Int] = []`. Calling `tasks.cancel()` then has no work to do.
The handles can have different result types. Every element must be a
handle, so remove absent values before canceling a list.

If a canceled handle occurs twice in a list, [collecting the list](reference-list-await.md#collecting-a-cancellation)
returns its recorded failure in both positions.

## Canceling an optional handle

For an optional handle, `handle?.cancel()` returns `Unit?`. If the
handle is absent, the expression returns `none` and skips the call.

<code-block lang="text" src="../examples/cancellation/optional.re"/>

Once the receiver is available, cancellation itself never suspends.
The helper `stop` is [impure](reference-functions.md#purity-and-snapshot-reads)
because it can cancel work.

## Reaching a losing branch

Calling `cancel()` on a [join or race](reference-coordination.md)
follows its operands recursively, even after the group has resolved.
It requests cancellation of every pending primitive it finds.
A primitive shared with another group receives the same request.
Each pending group still settles by its usual rules.

<code-block lang="text" src="../examples/cancellation/race.re"/>

After restart the worker fires the first timer. The race succeeds
and the losing timer stays live. Canceling the race reaches that timer
without changing the winner. To stop only one branch, call `cancel()`
on that branch directly.

A [failed join](reference-coordination.md#inspecting-a-failed-group)
leaves its other operands eligible. Call `cancel()` on the individual
handles you no longer need to avoid withdrawing shared work.

## Keeping the next signal

Both the JVM worker and a [step host](reference-step.md#delivering-a-signal)
can withdraw a pending receive after saving the subscription. A withdrawn receive cannot take a later signal.

<code-block lang="text" src="../examples/cancellation/approval.re"/>

The first restart fires the timer. The program cancels both the saved
receive and one it has just created. After the second restart the host
delivers `Approval(42)`. Only the new receive can take it.

### Withdrawing a receive with two messages queued

The host has accepted A and B before delivering either. Each channel
matches its oldest message to its oldest eligible receive. Even with
two messages available, the host must deliver one and recheck the waits.

<code-block lang="text" src="../examples/signals/withdraw.re"/>

Matching A wakes the program. It withdraws the second receive and
creates a third. The host commits these changes with the delivery of A.
After a restart B still belongs to the queue. Its match goes to
receive 2, counting from zero. Canceling the first receive at this
point could not put A back in the queue.

## Checking an external action

A provider may already have acted by the time you call `cancel()`.
If the host can prove the action is still unsent and prevent delivery,
it records `ActionCanceled`. Otherwise the operation can remain pending.
Use `await` when you need the outcome. It can suspend, and a success
already queued by the host can still arrive after restart.

This [step program](reference-step.md#withdrawing-a-command) cancels
a dispatch before the first transition ends. The host receives no
command. The wait reads the failure immediately.

<code-block lang="text" src="../examples/cancellation/dispatch.re"/>

Now the host receives two commands. When the first reply arrives,
the program asks to cancel the second command. The host cannot rule
out a send. The program waits for the receipt and receives 42.

<code-block lang="text" src="../examples/cancellation/late-reply.re"/>

## Canceling a child

A [spawned function](reference-spawn.md) can finish before cancellation
takes effect. Keep waiting for the host report. Effective cancellation
resolves the handle to `FunctionCanceled`. If the child itself returned
a canceled action's failure, the handle resolves to `FunctionFailed`
with that `ActionCanceled` as its cause. See
[worker recovery](reference-recovery.md#managing-a-child).

A [child deadline](reference-spawn.md#when-a-child-has-a-deadline)
resolves the handle to `FunctionTimedOut` and requests cancellation
in one transition. A timer winning a race leaves the child eligible.

## When the execution ends

The execution owns its operations. Leaving a block or returning from
a helper keeps them alive. When the execution completes successfully,
the worker releases pending timers and receives. An external action
can still run. In the previous example the final transition produces
both the result and a `notify(42)` command. The host can deliver
that notification even after a restart.

If the execution fails, panics or the [host cancels it](reference-runner.md#blockers-and-cancellation),
the host prevents new sends and requests cancellation of outstanding
work. A late reply can update operation history. It cannot reopen the
execution or replace its final result.
