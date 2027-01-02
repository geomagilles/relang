# Python SDK

Use `relang.core.Module` when you own the event loop and persistence.
Use `relang.runner.Runner` when you want a file-backed worker that calls
async Python actions. Both use the [native library](reference-native-builds.md)
bundled in the wheel.

## Build and install

Use CPython 3.9 through 3.13 on macOS arm64 or Linux x86-64. Build on
the target platform with the native toolchain. From the repository root, run

```bash
./gradlew pythonWheel
python3 -m venv .venv
.venv/bin/python -m pip install --force-reinstall "$(cat relang-python/build/wheel-path)"
```

The installed wheel requires a matching system environment. The Python
host does not need a Java process.

## Drive compiled code

```bash
.venv/bin/python relang-python/examples/direct.py relang-python/build/fixtures/queued.rbc
```

The [direct example](https://github.com/geomagilles/relang/blob/main/relang-python/examples/direct.py)
opens the compiled bytes with `Module`, calls `start` with an execution ID
and passes each echo reply to `complete` with the latest state and the
operation ID. It prints `705`. Supply the UTC event time in milliseconds
on every step. For durable execution, save the state, commands and settled
actions together before sending work. Validate restored state with the
matching module before continuing.

For a [limited batch](reference-step.md#dispatch-admission), send only
`Response.commands`. Persist each response with its commands before
dispatch. A reply can release a slot and add another command even after
the program has returned successfully.

## Reconciling direct commands

Build `Control.uncertain_operation_ids` from the locked attempt journal
before each call. Pass a sorted tuple of unique pending IDs, including
the operation whose result you are submitting. Keep these IDs separate
from `withdrawable_operation_ids`.

If `Response.reconciliation_ready` is true, the saved wait has resolved
but the caller has yet to run. Commit the state and supply the current
`control=` on the next call. The default control cannot reconstruct
unknown attempts after restart. See the [two-command example](reference-step.md#reconciling-lost-replies).

## Firing a compiled timer

Commit `Response.timers` with the returned state. Each new timer has
an `operation_id` and an absolute UTC `deadline_millis`. Remove each
ID in `withdrawn_timer_ids` from the schedule.

When a timer fires, call
`module.fire_timer(state, operation_id, fired_at, now_millis=event_time)`
with the latest state. Supply both times in UTC milliseconds. The
[clock example](reference-time.md#reading-the-clock-after-a-restart)
shows why these readings can differ. Keep `settled_timer` when a
terminal panic reports the firing separately.

## Delivering a compiled signal

For the [approval example](reference-operations.md#waiting-up-to-a-day-for-approval),
construct `value` as `values.Record("Approval", {"approved": True, "reviewer": "Sam"})`.
With the current state and locked control projection, call
`module.accept_signal(state, execution_id, "A", value, now_millis=101, control=control)`.
Persist the new state before acknowledging `response.accepted_signal_id`.
A rejected input has no acknowledgement. Keep the prior state and
follow the [admission rules](reference-step.md#delivering-a-signal).

For a deferred start call `resume` and commit the returned state first.
Read `pair = response.next_signal_match` from the latest response.
When a pair is available, call
`module.match_signal(state, pair.signal_id, pair.operation_id, now_millis=103, control=control)`.
Update the state and control for each call. Check again after committing.
If a terminal panic has no replacement state, retain `settled_signal`
with the panic. The managed script API below has no signal ingress.

## Running a compiled child

Save the parent state after every transition. `Response.spawns` lists
only newly emitted intents. Read `module.pending_spawns(parent_state)`
after each commit and on restart to find unresolved intents.
Each `Spawn` exposes
`operation_id`, `function`, `arguments`, `profile`, `ordinal` and
`cancellation_requested`. Keep these separate from provider commands.

Follow the [creation and cancellation rules](reference-step.md#starting-a-child)
in your store. While holding both locks, use a module matching the
captured profile and call
`module.start_child(parent_state, operation_id, now_millis=now)` for a
new child. Pass `defer_start=True` to persist a start before entering
the body. Recover an existing child from its own state.

If `cancellation_requested` is true, prevent a new start. For an existing
live child, call `module.cancel_child(child_state, now_millis=now)` on its
own module and save the result. A request leaves the parent handle pending.
A child report or a configured deadline can settle it.

After saving the terminal outcome, use the parent module to call
`module.report_child(parent_state, operation_id, value, now_millis=now)`.
Pass exactly one outcome. An explicit `None` counts as a value.
For panic or cancellation omit the value and supply `panic_id=`
or `canceled_at=`. Both calls accept `control=`.

For an action failure inside the child, pass `parent_execution_id=` with
the parent's ID to `values.Failure.dispatch`, `values.Failure.payment`
or `values.Failure.http`. Preserve the original metadata when forwarding
an existing failure.

The managed `Runner` uses ABI 3 and rejects spawn operations.

### Scheduling a compiled child deadline

Open `core.Module(artifact, child_timeouts={"double": 10})` to give
new calls to `double` a 10 millisecond timeout. For a timed `Spawn`,
save `timeout_millis` and `deadline_millis` with the parent state.
Both fields are `None` on an ordinary spawn.

Send `module.tick(state, fired_at, now_millis=now)` with the observed
time and delivery time in milliseconds. Use `control=` and
`excluded_operation_ids=` for the current host decisions. Follow the
[step deadline rules](reference-step.md#delivering-a-child-deadline).
Supply unique operation IDs from this execution in ascending UTF-16
code unit order. An invalid exclusion list rejects the whole tick.
After the owner fails, panics or is canceled, child deadlines become
inactive. An explicit cancellation request on a live owner's child
can still lose to a deadline.

Read `response.child_cancellation_ids` after every transition and
`module.child_cancellation_ids(state)` on recovery. A timeout removes
the spawn from `pending_spawns` while keeping the cancellation request.
Track delivery by ID so a restart can finish cancellation safely.
Persist the response's cancellation IDs with any standalone panic or
settlements that did not fit in the returned state. In those cases the
previous state alone cannot recover the new requests.

## Run a script with actions

```bash
.venv/bin/python relang-python/examples/managed.py
```

The [managed example](https://github.com/geomagilles/relang/blob/main/relang-python/examples/managed.py)
registers an async echo action and starts two requests. It delivers the
second reply first. The script reads both results in program order and
prints `705`. The example discards its temporary store on exit.

For recovery use a persistent path. Keep the same source, bindings identity,
limits and library build. Open a new context in each process. The managed
API supports [timers and requests](reference-operations.md) and rejects
`receive` when opening a script. See the [SDK reference](https://github.com/geomagilles/relang/blob/main/relang-python/README.md)
for limits and recovery.

## Reporting an action failure

For a generic `dispatch` in a compiled step, create the reply with
`values.Failure.dispatch(execution_id, command.operation_id, failed_at, command.action, reason)`.
Use the observation time in milliseconds. Retain the same reply for replay.
In Python, `failure.message` is a structured record with the variant and
metadata. A string alone cannot identify the failed operation.

For a compiled [linked payment](reference-step.md#payment-commands),
read `binding_version`, `max_attempts`, `delay_millis`, `timeout_millis`
and `deadline_millis` on the command. Report an outage with
`values.Failure.payment(execution_id, command.operation_id, failed_at, command.action, reason)`.
Return a decline as data, for example
`values.Record("payments.Declined", {"reason": "refused"})`.

For [HTTP GET](reference-step.md#http-commands), save the same command
fields. A successful result uses `values.Record("http.HttpResponse", fields)`
with a 2xx integer `status`, a string `statusText`, `values.Json` for
`headers` and Python `bytes` for `body`. A final 404 uses
`values.Failure.http(execution_id, command.operation_id, failed_at, error)`
where `error` is a `values.Record("HttpStatus", fields)` carrying the
status, status text, headers and optional body.

For a managed action, return ordinary data for a successful business reply.
Report a definitive service failure with `ActionFailure` or `runner.failure`
and the provider evidence. The managed success path rejects failure values
even inside collections. This check is separate from the [root outcome](reference-failures.md#root-outcomes)
of a ReLang program that collects failed requests into a list.

## Recovering an interrupted action

Suppose an external provider completed an action, but the Python task was
canceled before it recorded the response. Open the same persistent store and
await `runner.status()`. Keep the returned `Status` as `state`.
Each successful update returns a new state. Use its revision for the next call.

Check `state.recovery` first. For `START` await `runner.start()` with the same
configuration. For `RESUME` await `runner.resume(state)`. For `CANCEL` inspect
the parked input and use `runner.cancel(state)` to close the execution.
A failed guest call can still leave a committed receipt.

The runner's `cancel` method acts on the entire execution. A
[ReLang cancellation request](reference-cancellation.md#checking-an-external-action)
can target one operation while the program continues. In either case,
keep the original operation ID when reporting a late provider receipt.

### Using a provider receipt

Find the request in `state.requests` by operation ID. Pass `request.command_key`
to a provider that can deduplicate attempts. An existing `request.attempt_id`
means delivery may already have happened. Calling `deliver` again in that state
is rejected.

| What the provider can establish | Method to await |
| --- | --- |
| It completed the action and stored the value | `runner.success(state, request, value, evidence=receipt)` |
| It recorded a definitive failure | `runner.failure(state, request, message, evidence=receipt)` |
| It proves no effect occurred and delayed sends are fenced off | `runner.reconcile(state, request, evidence=proof, no_effect=True, fenced=True)` |

A timeout, unexpected exception or canceled task is insufficient proof.
Leave the attempt unresolved until evidence is available. If no attempt is
outstanding and the request is eligible, `runner.deliver(state, request)`
polls and runs the registered handler only for newly committed work.
A handler can raise `ActionFailure` to report a definitive failure.

### Waiting for a timer

When `state.next_wake_at` is present, await `runner.wake(state)`. It waits
asynchronously until that UTC millisecond deadline and resumes once with
the same revision. Without a scheduled wake-up the method raises `ValueError`.
Keep timers serviced while an action is awaiting I/O. If another task advanced
the execution, refresh status and recompute the next action. Repeating a
provider call to resolve a stale revision can duplicate its effect.

See [managed recovery](reference-native-builds.md#recovering-a-managed-call)
for the underlying deadline and receipt rules.
