# ReLang for Python

Use [relang.core](examples/direct.py) to supply individual events to a compiled
program. Use [relang.runner](examples/managed.py) to drive a script with a
file-backed journal and async Python actions. Both use the same packaged
[librelang](../relang-native/README.md). No Java process runs in the host.

## Build and install

Use CPython 3.9–3.13 with venv and pip on macOS arm64 or Linux x86-64.
Build on the target platform with the [native toolchain](../CONTRIBUTING.md#building-native-executables).
The wheel targets the build platform. Linux wheels assume the same system
libraries as the build host. This is a local development build.

```sh
./gradlew pythonWheel
python3 -m venv .venv
.venv/bin/python -m pip install --force-reinstall "$(cat relang-python/build/wheel-path)"
.venv/bin/python relang-python/examples/direct.py relang-python/build/fixtures/queued.rbc
.venv/bin/python relang-python/examples/managed.py
```

Both examples print 705. The host needs only the matching wheel and its
protobuf dependency. Copy the wheel, examples and queued.rbc to run them
elsewhere. Reinstall after rebuilding because local wheels reuse a development
version. To compile another step script with the same build, run from the root
after building the wheel.

```sh
host=relang-python/build/compiler
"$GRAALVM_HOME/bin/java" -cp "$host:$(cat "$host/cp")" \
    com.relang.bytecode.Compile conformance/events/queued/program.re queued.rbc
```

Only load trusted programs, states and libraries. Pass `library=path` to
either constructor to replace the bundled binary explicitly. An override
never falls back to another library. Missing symbols, unsupported ABIs or
mismatched language identity raise `LibraryError` before dispatch.
`NativeError.code` carries the [API-specific error](../relang-native/README.md#managed-runner).
Use context managers to release handles and isolates. Reopen in each new
process. Do not share open handles across a fork.

## Choose execution limits

Both clients require step and managed ABI 3 and accept a `profile=` keyword.
The defaults are equivalent to the following settings.

```python
from relang.outcomes import IntegerProfile

profile = IntegerProfile(
    magnitude_bits=1_048_576,
    numeric_input_bytes=1_048_576,
    snapshot_bytes=16_777_216,
)
```

Use the same profile when reopening a store or resuming a step. The limits
apply to the magnitude of an integer, the original bytes of each numeric
input and the complete encoded snapshot, respectively. A resource limit
is a host diagnostic. A guest panic is terminal. Transport and compatibility
errors raise `NativeError` or its subclass `LibraryError`.

## Drive a step

Create `Module(bytecode, profile=profile)` on its owner thread. Supply arguments
only at start. Pass the original UTC event time as `now_millis` on every step,
including replay. Omitting it supplies epoch zero.

The [direct example](examples/direct.py) keeps state and commands in memory.
For a durable host, validate before admitting the unique execution ID with
`module.start(execution_id, arguments, validate_only=True)`. A `validated`
position runs no guest code. Record the validated arguments and event time
under the host lock before calling `start` with that input. A deferred start
requires a separate `resume`. For execution calls, pass `control=` with a
`relang.core.Control` built from the current locked manifest. The standalone
defaults use generation and revision 1. Cancellation, blocker changes and
dispatch belong to the host. A blocked or closed owner cannot enter guest code.

For the [linked payments example](../examples/bindings/checkout.relang),
save each command's `binding_version`, `max_attempts`, `delay_millis`,
`timeout_millis` and `deadline_millis` with its operation ID and argument.
The default allows one attempt. Repeating an attempt requires evidence
that the earlier attempt had no effect and cannot take effect later.
Return a `payments.Receipt` or `payments.Declined` record as data.
For a confirmed provider outage, pass
`values.Failure.payment(execution_id, command.operation_id, failed_at, command.action, reason)`
to `complete`. Use the same observation time and reply on redelivery.

For [HTTP GET](../relang-docs/topics/reference-step.md#http-commands),
save the same policy fields. Complete a successful GET with
`values.Record("http.HttpResponse", fields)`. Supply `status`, `statusText`,
`headers` as `values.Json` and `body` as bytes. For a final 404 pass a
`values.Record("HttpStatus", fields)` to
`values.Failure.http(execution_id, command.operation_id, failed_at, error)`.

For [compiled signals](../relang-docs/topics/reference-python.md#delivering-a-compiled-signal),
call `module.accept_signal(state, execution_id, signal_id, value, now_millis=t, control=control)`
with a tagged `values.Record`. Commit before returning `accepted_signal_id`.
Read `response.next_signal_match` and deliver one eligible pair with
`module.match_signal(state, signal_id, operation_id, now_millis=t, control=control)`.
Use the latest state and control on every call. Preserve `settled_signal`
for a terminal panic without replacement state.

For [reconciliation](../relang-docs/topics/reference-step.md#reconciling-lost-replies),
include the sorted tuple of pending `uncertain_operation_ids` in `Control`
before each transition. Include the operation being confirmed. A true
`response.reconciliation_ready` means the saved wait resolved while the
caller stayed blocked. Supply explicit `control=` on the next call.

For guest `tasks.cancel()`, set `Control.withdrawable_operation_ids` only for
unsent pending commands whose dispatch you can exclude under that lock.
Keep an uncertain send pending until you have evidence of its outcome.

For [list collection](../conformance/events/positional-await/program.re),
deliver one reply per distinct command. A repeated handle produces a
result at each position. Failures stay in the list. An active collection
reserves two additional nesting levels per path, so a flat step join in
the list allows up to 47 scalar operands.

For a [join](../conformance/events/direct-join/program.re), the response's
`awaited_handle_id` identifies the group. Complete each command using
its own `operation_id`. The first success may leave the group waiting.
The first failure decides the group without withdrawing pending work.
For a [race](../conformance/events/direct-race/program.re), the first
success selects its original handle. The other command remains live.
Keep it eligible for delivery after restart, even if the group has
already succeeded. An explicit cancellation can still request withdrawal.

Commit `response.state`, the ordered `commands` and `settled_actions` together
before publishing work. Retain the operation IDs and pending work across
restarts. Reload the matching bytecode, call `module.validate(state)`, then
supply one completion, timer firing or resume per call. `state` holds raw StepState bytes.
`wire` holds the entire RLS3-framed response. [Restart tests](tests/test_restart.py)
show recovery in another process.

For [step timers](../relang-docs/topics/reference-step.md#delivering-a-timer),
commit `response.timers` and `response.withdrawn_timer_ids` with the
state. Schedule each `operation_id` at its original `deadline_millis`.
Call `module.fire_timer(state, operation_id, fired_at, now_millis=event_time)`
for one due timer. Use UTC milliseconds for both the observed firing and
the emission time. Retain `response.settled_timer` if a terminal panic
reports the firing separately.

Inspect `response.position` before using the returned state.

- `result` can contain Python None. `done` also covers cancellation and panic.
- `panic` provides a stable `response.panic.panic_id`, code, module and half-open
  UTF-16 source span. If the terminal snapshot exceeds the limit, `state` is None.
  Commit the terminal record and settlements, fence the prior checkpoint and
  stop dispatching. Preserve `join_resolution_time` when supplied with those
  settlements, including zero, so the join ledger uses the original clock.
  For example, `1.5 as Int` returns a terminal
  `INVALID_NUMERIC_CAST` panic. With `1.5 as? Int`, execution completes
  successfully and `response.result` is Python `None`.
- For `INVALID_RECORD_CAST`, read `panic.record_error` on either client.
  A value like `$.items[0].id expected Int observed string` describes
  a mismatch without including the input. Other panic codes leave it
  as Python `None`. A failed `as?` conversion returns absence.
- `resource_limit`, `invalid_policy`, `event_refused` and `invalid_reply` each
  expose a field of the same name and return no new state. Preserve any prior
  checkpoint. Follow the diagnostic disposition or refusal reason. The SDK
  never automatically resubmits the event.

For a [compiled child](../relang-docs/topics/reference-python.md#running-a-compiled-child),
save `Response.spawns` with the parent state. Serialize `module.start_child`
with cancellation in your store. Send the terminal outcome with
`module.report_child`. For [timed children](../relang-docs/topics/reference-python.md#scheduling-a-compiled-child-deadline),
pass `child_timeouts=` on the module and call `module.tick` explicitly.
Recover `module.child_cancellation_ids(state)` even for resolved operations.
The managed runner rejects spawn operations.

## Drive a managed execution

Open `Runner(source, path, bindings)` in an async context. Use an absolute
writable path per execution and a stable identifier for your action contracts.
The native runner owns event time, revision checks and the journal. Keep the
checkpoint, `.inbox` journal, `.blobs` directory and lock together. Managed ABI 3 accepts scripts, without
named module starts or signal ingress.

Register an async handler by name. Call `start()` once or `status()` on restart.
Pass a current status and one of its requests to `deliver`. Only newly polled work
invokes a handler. Deduplicate externally with `request.command_key`. Record
`attempt_id` and a durable receipt at the provider. A terminal result can
coexist with outstanding work. Closing the context releases resources.
Use `cancel(state)` to cancel the execution. Inspect `state.blockers` and
`state.archived` for current and past diagnostics. A `PANICKED` status carries
`state.panic` and cannot resume. Any remaining requests require evidence
for an earlier attempt. Never invoke a handler again for those requests.

- Return a value for success. Raise `ActionFailure` only for a definitive
  failure. For a generic `dispatch` step reply, use
  `values.Failure.dispatch(execution_id, command.operation_id, failed_at, command.action, reason)`.
  Pass the observation time in milliseconds and retain the same reply for replay.
  In a child, pass `parent_execution_id=` with the parent's ID to the dispatch,
  payment or HTTP helper. Preserve existing metadata on forwarded failures.
  Decoded failures expose their variant and metadata through `failure.message` as a
  structured record. A plain string cannot identify the failed operation.
  Managed success rejects failures even inside collections. Raise
  `ActionFailure` or call `runner.failure` with evidence. Unexpected exceptions,
  encoding errors, failed confirmations and task cancellation can leave
  delivery uncertain. Check status and the provider receipt before recovery.
- After interruption, read status. For a request with an attempt ID, use
  `success` or `failure` with the recorded evidence. Use `reconcile` only with
  proof of no effect and a fence against delayed sends. Never rerun an action
  to discover what happened.
- Follow `state.recovery` first. Use `start` for START, `resume` for RESUME and
  `cancel` for CANCEL. After a guest failure (−6) inspect status. If a failed
  start left no execution (−4), report the original error.
- When `next_wake_at` is set, `wake(state)` asynchronously waits for this
  deadline and resumes once. Keep servicing competing timers during a slow
  action. Refresh status after a stale revision. Run native calls through
  the runner's dedicated thread and keep blocking provider I/O off the event loop.
  If a timer or cancellation advanced the revision during a handler, the SDK
  retries the receipt or pre-send expiry proof once for the same outstanding
  attempt. It never repeats the handler to resolve a conflict.

## Values and verification

Use Python bool, arbitrary-precision int, float, str, bytes, None, list and tuple
(exactly two elements per product). Use nested tuples to preserve grouping. For example,
`((1, 2), 3)` differs from `(1, (2, 3))`. [relang.values](src/relang/values.py)
also provides UNIT, Duration and Timestamp in signed 64-bit milliseconds, Json text,
Record and Failure. Managed output may contain an opaque HandleRef local to
that execution. It cannot be supplied as an argument or reply.

Use `values.Map(int, {1: None})` or `values.Map(str, {"1": 42})` for typed
maps. Read `.entries` for the ordered, read-only mapping and `.key_type` for
the declared key type, including on an empty map. A missing key differs
from an entry whose value is `None`. Both guest lookups produce `none`.

Each list or product level costs two nested protobuf messages. Each record
field or map entry costs three. Encoding an input beyond its limit raises `ValueError`.

| Input | Message depth | Example maximum around an integer |
| --- | --- | --- |
| Direct start argument, immediate or deferred, and direct completion | 94 | 47 lists or 31 linked records |
| Managed success before accounting for joins and positional collection | 96 | 48 lists or 32 linked records |

For managed delivery, each pending join reserves two more messages per pair
above the reply, even after a successful owner returns. A three-way join
reserves four levels for the first two children and two for the last.
An active list collection reserves two further levels per path. This leaves
room for 47 nested lists around a scalar, or 46 through one pair. A reply
that exceeds this remaining budget is refused with code −2. An encoding
or confirmation error can leave the attempt uncertain. Keep its provider
receipt and inspect status before resolving it.

For direct steps the output limit depends on where a value appears.
A pending step join reserves two levels per enclosing product pair.
A flat join allows up to 48 scalar operands. Count repeated handles
at their deepest position when budgeting for a structured reply.
With protobuf 6.33.5 the SDK can read an integer inside 49 nested lists
in a terminal result, 48 in a new command argument and 47 in a saved local.
The state stores a second copy of each new command inside its operation list.
The deepest copy determines whether the whole response can be read.
Guest code can exceed that limit by wrapping a valid input. If reading
the response raises `LibraryError`, keep the last accepted state and
publish no commands from the failed step. Retrying the same event with
unchanged inputs will encounter the same depth limit.

`./gradlew pythonTest` exercises Python logic without a native image.
`./gradlew pythonNativeTest` builds and installs the wheel in a temporary
environment outside the checkout, removes Java from the host environment
and runs the whole suite and both examples. These run under `verifyFast`
and `verifyNative` respectively.

### List bounds

A strict access such as `[7][1]` closes the execution with `LIST_BOUNDS`.
The UTF-16 span points to the second opening bracket. Reopening the store
returns the same panic. Use `[7]?[1] ?? 0` to return zero for a missing item.

## Action admission

The [dispatch limit example](../relang-docs/examples/step/dispatch-limit.re)
creates three handles and admits two actions. Publish only admitted work.
A free slot can admit a queued action after restart or successful closure.
An uncertain attempt still owns its slot. See the [recovery contract](../development/decisions/039-dispatch-limits.md).
