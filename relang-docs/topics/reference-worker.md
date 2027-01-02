# JVM worker adapter

Use `com.relang.worker.WorkerEngine` from `relang-worker` when a Java
application owns the event loop for a compiled [step program](reference-step.md).
The adapter takes typed protobuf messages. Your application supplies
the clock, stores state and delivers each event. It also runs or routes
the work requested by the program. For a database-backed event loop
with signals, child executions, timers and action providers, use [WorkerLoop](reference-worker.md#running-the-worker-loop).

With a [batch limit](reference-step.md#dispatch-admission), enqueue only
the returned commands. The database worker adds an outbox entry at
admission, even when the handle was committed in an earlier transition.
The original deadline also applies to a queued action.

## Queue worker command

Build from the repository root and submit the order example to SQLite.
Start a listener in the foreground. Stop it with Ctrl+C and repeat the
`run` command to recover. Use another terminal for inspection.

```bash
./gradlew :relang-worker:installDist
worker=./relang-worker/build/install/relang-worker/bin/relang-worker
"$worker" start examples/order.re --id order-1 --database sqlite:orders.db
"$worker" run examples/order.re --database sqlite:orders.db
```

```bash
./relang-worker/build/install/relang-worker/bin/relang-worker inspect order-1 --database sqlite:orders.db
```

The result is `long_value: 42`. Inspection requires a committed revision
or a retained rejection and never advances the execution. The listener scans deadlines and enqueues explicit
`TimerFired` inputs. Use `--once` to poll once and exit on SQLite, PGMQ or RabbitMQ, even if execution
is still pending. Kafka requires a continuous listener to join its consumer group. Repeating a start with the same ID retries that start.

Use the same trusted program, database and queue settings for every
process. Use `--root` and `--entry` for module selection. Keep a dedicated
database and destinations per deployment. The default destination names
are `relang_events` and `relang_commands`. Replace `relang` with
`--prefix NAME` on both start and run. Use a lowercase letter followed
by up to 37 lowercase letters, digits or underscores.

| Database option | Queue option | Connection settings |
| --- | --- | --- |
| `--database sqlite:PATH` | `--queue sqlite` (default) | Local file |
| `--database postgresql` | `--queue pgmq` (default) | Set `RELANG_POSTGRES_URL` to a JDBC URL with credentials and install PGMQ |
| `--database postgresql` | `--queue kafka` | Also set `RELANG_KAFKA_BOOTSTRAP` and provision the topics. Each group uses its topic name. |
| `--database postgresql` | `--queue rabbitmq` | Also set `RELANG_RABBITMQ_URI` |

For unbound dispatch, only `echo` accepts direct completion events.
An external handler can consume echo commands and publish replies, or
add `--echo` to `run` for an echo-only queue. Linked HTTP and payment
commands require the Java provider integration below. Never send their
completions directly. Child creation stays local to the worker.

An unsupported action rejects a start or stalls a later transition.
The listener reports the input and reason on standard error. Use
`relang-worker inspect ID --database DB` to see rejected inputs even
before the first checkpoint or a stall alongside the last committed state.
Admission failures without an inbox row appear on standard error by
quarantine digest. Version 3 UUIDs are reserved for child IDs.

A resource limit can also stop progress. Check the listener and `inspect`
for a saved `ResourceLimit` blocker at start or an active limit with
its kind, bound and disposition on a later input. The checkpoint stays
at the last committed revision. This worker cannot raise the limit for
a saved execution. To [cancel the execution](reference-worker.md#handling-a-stalled-execution),
submit a cancellation through the Java API with `loop.control`, then
call `advance`. The queue CLI has no cancellation command.

To try again, check for earlier external effects before starting a new
execution ID. A corrected program needs its own database and destinations
because each deployment binds one module.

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

## Running the worker loop

Use `WorkerLoop(db, module)` after [migrating the database](reference-worker.md#storing-a-step-in-sqlite-or-postgresql).
Supply the same trusted compiled module bytes to every worker in a
deployment. The loop requires schema version 5. If the schema or
deployment settings differ, drain and recreate the deployment or
restore matching application and database backups. The application polls the queues and calls the loop methods.
Loading a checkpoint or receiving a delivery alone never advances Core.

Choose separate event and command destinations. Use [SQLite](reference-worker.md#running-a-local-sqlite-queue)
for an embedded deployment. With PostgreSQL, choose
[PGMQ](reference-worker.md#running-a-postgresql-queue-with-pgmq),
[Kafka](reference-worker.md#delivering-through-kafka) or
[RabbitMQ](reference-worker.md#delivering-through-rabbitmq).

### Following an echo request

The loop supports an explicit start and replies to `echo` commands.
Use this deterministic handler to exercise delivery and recovery.
For linked payments and HTTP GET, follow the
[provider protocol](reference-worker.md#running-linked-actions) instead.
The worker refuses direct completion events for those commands.

1. For the [byte count example](reference-step.md), build a `StepRequest`
   with start ID `job`. Omit the state and clock. Call
   `WorkerLoop.event("job", "start-1", request)` and publish the
   [encoded envelope](reference-worker.md#publishing-a-frame) to the event destination.
2. Poll that destination and call `loop.receive(delivery, receivedAt)`
   with the receipt time in UTC milliseconds. This records the input
   durably before acknowledging it. The program has yet to run.
3. Call `loop.advance("job", 100)`. A successful transition commits
   the consumed input, the waiting checkpoint and the outgoing intent
   together. It returns a `StepResponse` inside an `Optional`. An empty
   result means no transition committed. The inbox may be empty or
   the execution may be blocked.
4. Call `loop.relay("job", commands, nowMillis)` to publish the earliest
   pending command. Each successful call publishes one envelope of kind
   `COMMAND` containing a serialized `Dispatch`. Use the relay as the
   publisher even when the response lists commands. Publishing those
   commands separately would duplicate the work.
5. Poll the command destination, decode the envelope and call
   `WorkerLoop.echo(command)`. Publish the returned reply envelope to
   the event destination. Wait for publication confirmation before
   acknowledging the command. A repeated echo produces the same reply ID.
6. Receive the reply and call `loop.advance("job", 200)`. The reply
   carries 3. Core resumes and returns 6.

Use `loop.control(envelope, receivedAt)` for trusted blocker changes,
resume and cancellation after start. The public delivery path quarantines
these controls. A blocked completion keeps its original position. A start
that produces an unsupported command goes to quarantine before checkpoint
creation. The loop also rejects a failing or unsupported resume, including
the first evaluation of a deferred start. The host can still cancel
the execution. An unsupported command, permanent program failure or
transport size breach while processing an ordinary reply or match
leaves the input pending. Inspect `worker_stalled` for its record ID
and reason. The worker suspends automatic attempts and continues
accepting signal offers in order. While stalled, `control` refuses
`SetBlockers` and `Resume` with `SQLException` without storing them.
New provider attempts, command relays and child creation stop. Continue
reconciling earlier attempts. Cancel the execution to close it
without rerunning the failing continuation.

### Accepting an early signal

In the [approval example](reference-operations.md#waiting-up-to-a-day-for-approval),
the sender can submit a decision before the program registers its
receive. Keep three IDs distinct.

| ID | Purpose |
| --- | --- |
| Execution ID | Targets a stored execution. Use the same ID in the envelope and `SignalAccepted`. |
| Message ID | Identifies a transport handoff. Keep it and the exact frame bytes on redelivery. |
| Signal ID | Identifies one decision within the execution. Keep it across sender retries. |

1. At 100 ms commit a deferred start for `approval.decide` with
   `defer_start` set. The execution exists and has no receive yet.
2. Build a `StepRequest` with `SignalAccepted`. Set signal ID `A`, type
   `Approval` and the tagged value `Approval(true, "Sam")`. For a linked
   signal, use the [declaring module's channel](reference-step.md#delivering-a-signal).
   Publish the encoded result of `WorkerLoop.event(executionId, messageId, request)`.
3. Poll and call `loop.receive(delivery, receivedAt)`. The transport
   acknowledgment confirms durable handoff or quarantine. Wait for
   the acceptance receipt before acknowledging the decision to the sender.
4. Call `loop.advance(executionId, 101)`. After the acceptance commits,
   the returned `StepResponse` carries `accepted_signal_id` equal to `A`.
   The decision is buffered. The program has yet to read it.
5. Submit a trusted `Resume` through `loop.control` and call
   `loop.advance(executionId, 102)`. The program registers the receive
   and the timer and suspends.
6. Call `loop.enqueueMatch(executionId, 103)` to queue a local
   `SignalMatched` event. Call `loop.advance(executionId, 103)` to
   consume the decision. The program returns `"approved"` and withdraws
   the timer.

### Recovering a signal receipt

Read `loop.signalReceipt(executionId, "A")` after a crash. The optional
response contains the original acceptance when committed, even after
consumption and closure. Read the current checkpoint from the store
separately. Redelivering the original transport message creates no
second input. Sending the identical signal under a fresh message ID
lets `advance` return the original receipt without buffering another
decision.

A conflicting reuse of A, a mismatched payload type or a new signal
after closure goes to quarantine. When `advance` rejects such an input,
it returns an empty result. Check the original receipt and quarantine
record before retrying. Correct a rejected payload under a new message
ID. A rejected first submission leaves its signal ID available.
A message sent before the execution exists stays rejected even if the
broker redelivers it after start. Offer it under a new message ID once
the target exists. A parked timer or reply can delay matching while
the worker still accepts offers in order. Each retry with a new message
ID retains another complete frame, so reuse the same ID for redelivery.

### Scheduling a signal match

Check `loop.pendingExecutions()` for eligible matches, including after
restart. Each `enqueueMatch` queues at most one pair. It returns
`false` if no pair is eligible or a match is already pending.
Within a channel, the oldest buffered signal goes to the oldest
eligible receive. Recheck after each transition because another event
can withdraw a receive. A canceled receive consumes no signal.

If an uncertain provider attempt blocks a ready continuation,
[reconciliation](reference-recovery.md#signals-during-reconciliation)
delays matching across all channels. Keep the buffered signal and
its receipt. After resolving the uncertainty, let the ready caller
run before selecting the next pair.

### Running a child execution

For [`spawn`](reference-spawn.md), the database worker coordinates the
parent and child locally. Reserve version 3 UUIDs for child execution
IDs. Use a different kind of ID for top-level starts. Keep both
checkpoints and their inboxes in the same worker database.

In the [argument capture example](reference-spawn.md), the parent calls
`spawn double(count)` while `count` is 21. The parent then changes
`count` to 30. The child still receives 21.

1. Call `loop.advance(parent, nowMillis)` for the start. Read the
   operation ID of the committed spawn command. This is the child ID.
   The worker handles the spawn locally. Never publish it through the
   command relay or send it to an action provider.
2. Call `loop.children().create(parent, operationId, nowMillis)`.
   Creation saves a deferred child checkpoint and queues a `Resume`
   in the child's inbox. It leaves the function body for a later step.
3. Call `loop.advance(operationId, nowMillis)` to run the child.
   Here the child finishes with 42. A child that suspends receives
   subsequent events under its own ID.
4. Call `loop.children().report(parent, operationId, nowMillis)` to
   queue a local `ChildReported` event from the committed child outcome.
   Then call `loop.advance(parent, nowMillis)` to process the report.
   The parent reads 42.

Both `create` and `report` return `false` for duplicate or ineligible
work. For example, a suspended child has no terminal outcome to report.
To drive the same sequence without tracking individual operation IDs,
call `loop.children().poll(parent, nowMillis)` for one creation or report
at a time. Revisit `loop.pendingExecutions()` and advance executions
with pending input. If the worker stops between steps 3 and 4, polling
the parent recovers the report from the saved outcome.

An omitted argument can [suspend in the parent](reference-spawn.md#which-arguments-reach-the-child).
In that case, finish evaluating the argument before looking for a
committed spawn. A successful parent can leave a child running. Keep
polling after parent completion.

If the first child evaluation fails permanently, inspect
`loop.children().failures(childId)`. For a rejected child report,
inspect `loop.children().failures(parentId)`. Each entry gives the
inbox record ID, the child ID and a reason such as `UNSUPPORTED_COMMAND`,
`PROGRAM_FAILED` or `TOO_LARGE`. A result can fit the child's own
state and still exceed the nesting limit of the parent report.

The worker quarantines the input once and retains the prior checkpoint.
It never invents a child outcome. Check these diagnostics when a parent
is waiting with no runnable child. Cancel a stalled child through
`loop.control`, advance it and report its cancellation. If a terminal
child's report was rejected, cancel the waiting parent or process its
configured deadline. The rejected input does not hold up the deadline.

### Canceling a child and setting a deadline

If cancellation prevents creation, the worker prevents later starts
and queues cancellation evidence for a still-pending handle. Call `advance` on
the parent to process it. For an existing live child, the worker queues
a priority cancellation marked `canceledByParent`. Advance the child
to process it. Report the resulting outcome only if the parent's handle
is still pending. If a deadline already won, no report or extra parent
step is needed. A cancellation request alone cannot establish that
the child stopped.

If a child step or parent report exceeds the pinned resource profile,
inspect `loop.resourceLimit(executionId)` on the receiving execution.
The worker retains the diagnostic and original input without retrying
on each poll. The host can cancel the execution. A child can also
receive cancellation from its parent. Changing deployment defaults
does not repair the saved profile.

By default a child has no deployment timeout. To configure one, pass a
list of `ChildTimeout` entries as the fifth argument to
`WorkerLoop(db, module, 0, List.of(), childPolicies)`. Each entry names
a function and a positive timeout in milliseconds. Core checks that
the function is eligible for a deadline. Use the same configuration
across restarts.

Use [the timer scan](reference-worker.md#scheduling-timers) and advance
the parent to process a due deadline. If the [deadline wins](reference-spawn.md#when-a-child-has-a-deadline),
the parent records `FunctionTimedOut` and requests cancellation together.
A late report cannot change that resolution. For a child that started,
inspect its independent outcome with `store.load(operationId)`.

### Running linked actions

For a [payment](reference-step.md#payment-commands) or an
[HTTP GET](reference-step.md#http-commands), supply an
`com.relang.nodes.ActionRunner.Provider` from the JVM application. The runner invokes
your provider. The worker keeps the attempt history, schedules eligible
work and delivers verified outcomes to Core.

Implement `send(request)` to issue the authorized operation and
`reconcile(request)` to look it up without issuing another request
for the effect. Each request carries the execution ID, command key,
attempt ID and dispatch. For HTTP, `ActionRunner.http(transport)`
adapts an application-supplied `HttpGet`. A final 404 produces a
typed `ActionFailed`. A lost response leaves the attempt uncertain.
Supply a reconciliation implementation to recover it. The default
HTTP lookup returns `Unknown`.

Return an `ActionRunner.HttpResponse` from `HttpGet.send` with these fields.

| Field | Required value |
| --- | --- |
| `status` | HTTP status from 100 through 599. Only 200 through 299 indicate success. |
| `statusText` | A non-null string. Use an empty string if no reason phrase is available. |
| `headersJson` | A JSON object with strings or arrays of strings as values. Use `{}` for no headers. |
| `body` | Bytes. Return an empty byte array for a 204 or any other empty success. Only a non-2xx response permits `null`. |
| `observedAt` | UTC milliseconds when the response arrived. This sets the failure time. |
| `evidence` | Nonblank receipt text without NUL characters. |

Malformed response fields such as missing success bytes or invalid
headers produce a final `ActionFailed` with `InvalidResponse`. Throwing
`IOException` or failing to provide valid evidence after a send leaves
the attempt uncertain and requires reconciliation.

Use `WorkerLoop(db, module)` for the default action policies. To override
them, pass a list of `ActionTimeout` entries as the fourth argument of
`WorkerLoop(db, module, echoTimeoutMillis, policies)`. The third argument
controls only the echo fixture. Keep the module and policies identical
on every worker. Each committed command retains its effective timeout,
maximum number of attempts and retry delay.

1. Publish a committed dispatch with `loop.relay`. Poll the command
   destination and inspect `Dispatch.action` in the envelope payload.
   Route `echo` to [the echo handler](reference-worker.md#following-an-echo-request).
   For linked commands call `loop.actions().receive(delivery, nowMillis)`.
   Passing a committed echo here requests redelivery and throws `IOException`.
   The worker checks the delivery against the committed command and
   records admission before acknowledging it. Receiving a command
   alone never calls the provider.
2. Call `loop.actions().run(executionId, provider, System::currentTimeMillis)` to
   perform at most one send or reconciliation. Before sending, the
   worker commits a fresh attempt ID and marks the outcome uncertain.
   It releases the database lock before invoking the provider.
3. When the worker records a verified outcome, it queues the event in
   the execution's local inbox. Call `loop.advance(executionId, nowMillis)`
   to process the next input. Do not send a second completion over
   the public event transport.

### Recovering an uncertain request

Suppose a provider accepts a charge and the connection fails before
the reply arrives. The provider call can propagate `IOException`.
After restart, call `run` again for that execution even if the command
queue is empty. The worker asks about the outstanding attempt. Pass
the stable command key to a provider that deduplicates requests and
can recover their original outcomes. Retain the attempt ID as well.

| Provider result | What the worker can do |
| --- | --- |
| `Confirmed` | Validate the typed result or failure and retain the evidence. |
| `Unknown` | Keep the attempt outstanding and reconcile again later. |
| `Fenced` | Consider a new attempt only after the provider proves no effect occurred and prevents every delayed sender for that attempt from acting. |

A lookup that finds no payment cannot by itself justify `Fenced`.
An earlier sender might still reach the provider. Pass nonblank evidence for both `Confirmed` and `Fenced`.
A broker redelivery or an expired relay lease never grants another attempt.

For example, set a budget of two attempts, a delay of 5 ms and a
deadline at 200 ms. If the provider fences the first attempt at 122 ms,
the earliest eligible retry is at 127 ms. The worker samples the
supplied UTC clock again after the provider returns. The command key stays the
same and the attempt ID changes. If the second attempt is also fenced
before cancellation or expiry, the budget is exhausted and the action
fails with `ActionFailed`. If the first attempt remains uncertain at
200 ms, keep reconciling. A later fence allows the worker to report
`ActionTimedOut`.

Continue reconciling uncertain work after cancellation, timeout or
closure. Retain late evidence without reopening a terminal execution.
See [lost replies](reference-step.md#reconciling-lost-replies).

### Scheduling timers

Call `loop.enqueueDue(observedAtMillis, limit)` periodically, including
after a restart. Supply the scheduler's observation in UTC milliseconds
and a positive batch limit. The method queues at most one due event
per execution in the durable inbox and returns the number queued.
It leaves guest execution to `advance`. Visit the pending executions,
advance each by one event and scan again for more due work.

For example, run the [clock program](reference-time.md#reading-the-clock-after-a-restart)
with execution ID `clock`.

1. Advance the start at 1000 ms. The worker commits a timer due at
   61000 ms. Stop the worker and reopen the same database after that
   deadline. Inspecting the checkpoint still shows a wait.
2. Call `loop.enqueueDue(62000, 1)` to queue a `TimerFired` event.
   If the worker stops here, the queued firing survives. Scanning
   again at 63000 ms keeps the original observation.
   Call `loop.advance("clock", 63000)`. The timer returns the observation
   time 62000. The resumed code reads 63000 from `now()` and registers
   a second timer with the past deadline 1000.
3. Call `loop.enqueueDue(64000, 1)` and then
   `loop.advance("clock", 64000)`. The second firing completes the
   program with `true`.

Within an execution the scheduler selects timers by deadline, breaking
ties by creation order. A canceled timer cannot wake the execution.
Repeated delivery of the same firing cannot resolve a timer twice.
If an external scheduler supplies the firing, put the timer operation ID
and observation time in the [timer event](reference-step.md#delivering-a-timer).
Use `WorkerLoop.event(executionId, messageId, request)` to wrap it and
deliver it through `receive`. Keep the same message ID on redelivery.

### Setting an echo deadline

Use `WorkerLoop(db, module, echoTimeoutMillis)` to apply a deployment
timeout to new `echo` commands. The database pins this configuration
with the module. Keep it identical across workers and restarts. Zero
disables the timeout. Poll `enqueueDue` even when no language timer is
pending. The loop queues a local `Tick` for due action or child deadlines.
Only the local scheduler supplies this event. A tick cannot fire a
timer, and a timer firing cannot double as a tick. Give each event
its own call to `advance`.

If adding the deployment timeout would overflow, `advance` returns
the `InvalidPolicy` diagnostic. The worker preserves the triggering
input and first emission time without committing any new operation.
Inspect `loop.invalidPolicy(executionId)` after restart. While blocked,
`loop.control` accepts only cancellation. A `Resume` or `SetBlockers`
raises `SQLException` with the message `Repair the policy or cancel`.
The worker discards that control without quarantining it. Submit it
again after repair. To repair,
call `loop.resumePolicy(executionId, correctedEchoTimeoutMillis)` and
then `advance`. For a linked policy, pass the complete corrected list
as a third argument to `resumePolicy`. Omitting it preserves the current
linked policies. For a child policy, supply the corrected list of
`ChildTimeout` entries as the fourth argument to `resumePolicy`.
The override applies only to new operations in that
execution. Previously committed deadlines stay fixed. A trusted cancel
can close the suspended execution without retrying the failed step.

### Handling a stalled execution

An empty result can also mean another worker won the transition.
Check `store.pending(executionId)` and the current checkpoint before
retrying. Inspect the `frame` and `reason` columns in `worker_quarantine`
for malformed or rejected inputs such as unknown operations. The
worker skips rejected entries. Submit corrected input with a fresh ID.

If initial execution exceeds a resource limit with a suspension
diagnostic, `advance` returns the diagnostic and commits the start
position with a `ResourceLimit` blocker, without outgoing commands.
Read that position from the store. The host can cancel it. Avoid
automatic retries under the same profile. A start too large to admit
or retain goes to quarantine. Correct it and use a fresh message ID.

A size or resource limit can leave a reply pending with no change to
the checkpoint. Repeating the same oversized input cannot clear that
limit. A control that exceeds the limit goes to quarantine so it cannot
block a later cancel. Avoid a tight retry loop. Investigate the profile and payload,
or submit a trusted cancel for a live execution. Isolate `SQLException`,
`StepException` (including `PROGRAM_FAILED`) and transport `IOException`
per execution so other IDs can progress. Retry transient storage errors
after recovery. Investigate persistent program errors before retrying.

### Restarting after interruption

Keep the deployment's data directory on persistent storage. For SQLite,
reopen the same absolute database path and retain its journal files.
For PostgreSQL, reconnect to the same database and schema. Preserve
the broker data and reuse the original destinations and Kafka group IDs
where applicable. A new empty database has no record of acknowledged
inputs. Check the [module, schema and deployment settings](reference-worker.md#running-the-worker-loop)
before resuming traffic.

Test recovery with the largest frames and longest outage you expect.
For 64 MiB frames, allow [65 MiB Kafka batches](reference-worker.md#delivering-through-kafka)
or configure the [RabbitMQ message limit](reference-worker.md#delivering-through-rabbitmq)
to allow 67108864 bytes. Check retention and delivery timeouts separately.
An outage can outlast the broker's retention period even when worker
checkpoints remain intact.

Run [the timer scan](reference-worker.md#scheduling-timers) and check
`loop.pendingExecutions()` on restart and periodically alongside
broker polling. For example, a host can acknowledge a start and crash
before calling `advance`. Even if the event queue is empty, the scan
returns the execution ID. Revisit `advance` and `relay` for each ID.
Check for [eligible signal matches](reference-worker.md#scheduling-a-signal-match).
For a parent, also [poll for child creation and reports](reference-worker.md#running-a-child-execution).
For linked actions also revisit [provider work](reference-worker.md#running-linked-actions).
Include other executions between attempts because blocked inputs and
leased commands can remain in the scan without making progress.

Cancellation prevents a first claim on the affected operation. Core
can withdraw an unclaimed operation with no queued outcome. A claim
that won before cancellation may already have published. Replay that
same pure echo command until confirmation to recover its outcome.
After a cancellation request, Core excludes that operation from deadline
ticks. Recovery of a previously claimed echo can therefore continue
past its original deadline. This never authorizes a new provider attempt.
For an uncanceled echo at or after expiry call `enqueueDue` and
`advance` to process the deadline instead of retrying the relay.
Successful completion leaves eligible background commands available.

Receipt time and delivery time to Core can differ. The loop records
the first emission time before invoking Core. For example, receive an
event at 100 ms and call `loop.prepare("job", 500)`. If preparation
succeeds and the process stops, `loop.advance("job", 700)` still supplies
500 ms to Core for that input. Normally `advance` performs preparation
itself. Retrying an uncommitted step uses the original input and time.

A relay claims work for 30 seconds. A crash after publication but before
recording confirmation can cause the relay to send the same message
again after the lease expires. Keep polling and deduplicate by message
identity. Publication alone never resolves a command. Deliver the reply or a due
deadline event explicitly.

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
the start has no checkpoint yet. For inputs saved by `Handoff.admitEvent`,
[decode the stored frame](reference-worker.md#reading-an-admitted-event).
When using the store directly instead of `WorkerLoop`,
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

## Delivering events and commands

Use separate transport destinations for events and commands and isolate
each deployment. For the byte count example, the worker publishes the
committed `echo` command. The handler returns a separate event carrying
the reply. Both messages refer to the same operation. Give each message
its own stable ID.

### Publishing a frame

Build an `Envelope` with the following fields in order.

| Field | Value |
| --- | --- |
| Kind | `Envelope.Kind.EVENT` or `Envelope.Kind.COMMAND` |
| Execution ID | The execution that owns the operation |
| Message ID | A unique ID for this message within that execution and channel |
| Operation ID | The correlated operation or an empty string for an uncorrelated event such as start |
| Payload | The application's immutable `ByteString` |

Call `encode()` and pass the resulting frame to
`transport.publish(executionId, frame)`. Use the same execution ID
for routing and for the envelope. Keep the entire encoded frame within
64 MiB. Keep delivery attempts, broker offsets and lease tokens outside
the frame.

A successful return confirms publication. The consumer may still see
duplicates. If confirmation is lost, retry with the same ID and exact
frame. A transport retry gives no permission to repeat a provider call.

### Receiving a delivery

Call `transport.poll(timeout)` with a nonnegative `Duration`. An empty
result can mean the timeout elapsed or the in-flight limit was reached.
Pass a delivery to
`Handoff.receive(delivery, expectedKind, sink)`. The host supplies
a `Handoff.Sink` with two responsibilities.

- In `accept(envelope)`, durably record the message before returning.
  For an ordinary event, use the [worker inbox](reference-worker.md#keeping-inputs-before-execution)
  through `Handoff.admitEvent(store, envelope, receivedAt)`. It saves
  the message ID and full frame and maps `WorkerStore.InputConflict`
  to `Handoff.Conflict`. Other SQL failures become `IOException`. An identical duplicate succeeds
  without adding a second input. Report an ID reused with different
  bytes as `Handoff.Conflict`. Keep the original input intact.
- In `quarantine(frame, reason)`, retain the original bytes and reason
  durably. This handles malformed frames, an unexpected kind and
  conflicting message IDs.

Handoff acknowledges only after one of these writes succeeds. If the
store is unavailable, throw `IOException` so Handoff requests redelivery.
If acknowledgment fails after a write, the next attempt must recognize
the duplicate. Make quarantine writes safe to repeat as well. A delivery
attempt is single-use. After a failed acknowledgment, wait for a new
delivery instead of calling `ack()` or `retry()` again on that attempt.

Suppose the transport delivers B, A and a second copy of A for the same
execution. If the inbox first accepts B and then A as ordinary inputs,
process B before A. The second copy of A keeps the first copy's
position. Use durable acceptance order even if the broker later
redelivers the messages in another order.

### Reading an admitted event

For each pending entry saved by `Handoff.admitEvent`, call
`Envelope.decode(pending.input().payload())`. Use the decoded envelope's
`operationId()` and application bytes from `payload()` to build the event
for the `StepRequest`. For example, parse a byte count reply from those
application bytes alone.

Pass the unchanged `pending.input()` to `WorkerStore.Commit`. The inbox
checks the entire encoded frame against the pending head. It rejects a
replacement entry containing only the application bytes.

### Testing redelivery

`MemoryTransport(capacity)` is an in-process test queue. Capacity limits
the number of deliveries held by consumers. Queued frames can still
accumulate. With capacity one, publish A then B and poll A. Calling
`retry()` on that delivery moves A to the tail, so the next poll can
return B. Call `expire()` to release outstanding deliveries and test
that a stale consumer cannot acknowledge a new attempt.

Close the transport when finished. Its contents do not survive a process
restart. The application supplies durable storage and recovery separately.

## Running a local SQLite queue

An embedded application can keep its checkpoints and queued messages in
the same SQLite file. Start with a [migrated database](reference-worker.md#storing-a-step-in-sqlite-or-postgresql).
Create a `SqliteTransport(db, queue, visibility, capacity)` for each
destination. For example, use separate queues named `events` and
`commands` in the same deployment. The constructor initializes
the queue schema on first use. If the schema is incompatible, restore
the matching database and application together.

Choose a positive `Duration` in whole milliseconds for visibility.
It determines how long a claimed frame stays hidden from other
consumers. Set a positive capacity to bound the number of attempts
the transport can hold at once. Both `ack()` and `retry()` require a
matching, unexpired lease.

### Saving a checkpoint and a command together

In the byte count example, the `echo` command should become visible
only if the waiting checkpoint commits. Prepare the command's encoded
envelope and include the intent in the [transition](reference-worker.md#recording-a-transition).
Then use one `db.transaction` callback.

1. Call `store.commit(connection, change)` on the supplied connection.
   If it returns `false`, the input was already committed. Skip the enqueue.
2. On `true`, call `commands.enqueue(connection, executionId, frame, availableAtMillis)`
   on the same connection. Use UTC milliseconds since the Unix epoch
   for the earliest delivery time. A future value delays delivery.
3. Let any exception escape the callback so both writes roll back.
   Wait for the outer transaction to succeed before acknowledging input.

Use `publish` for a standalone send. Calling it inside this callback
would open a separate transaction and compete for the SQLite writer.
Run the external action only after the committed command is delivered.

### Recovering a claim

Use `poll(Duration.ZERO)` for a single attempt. A busy database can
produce an empty result even when a frame is due. Try again later.
Pass each delivery to [Handoff](reference-worker.md#receiving-a-delivery)
to acknowledge it after durable acceptance. A retry becomes eligible
one millisecond later so other ready executions can proceed.

Suppose a consumer claims a frame with five seconds of visibility,
records it in the inbox and stops before acknowledging it. Reopen
the same file and queue name. The frame remains hidden until its lease
expires, even if the original consumer closed its transport. Another
consumer can then claim the frame. The old attempt cannot acknowledge
the new claim. Keep the original message ID so the second handoff
recognizes the existing inbox entry.

## Running a PostgreSQL queue with PGMQ

Use `PgmqTransport` when the worker and queue share a PostgreSQL 17
database. Have the database administrator install the PGMQ 1.8.1
extension files on the server and run `CREATE EXTENSION pgmq VERSION '1.8.1'`
in the worker database. The test image is `ghcr.io/pgmq/pg17-pgmq:v1.8.1`.

An administrator can provision a queue with `pgmq.create`. To create
a missing queue at startup, the worker needs creation rights in the
`pgmq` schema and access to update PGMQ metadata.

For an existing queue, the worker can run without table ownership or
schema creation rights. In addition to worker database permissions,
grant schema `USAGE`, execution of the PGMQ functions, sequence `USAGE`
and `SELECT`, `INSERT`, `UPDATE` and `DELETE` on `pgmq.q_<queue>`.
The worker reads and locks rows directly with `SELECT FOR UPDATE`.
PostgreSQL 17 is the tested server version. Startup checks the extension version.
Set finite connection and socket timeouts on the data source. Polls use
a short database lock timeout and can return empty under contention.

### Choosing a destination

Call `db.migrate()` on the [worker database](reference-worker.md#storing-a-step-in-sqlite-or-postgresql)
before creating `PgmqTransport(db, queue, visibility, capacity)`.
The constructor initializes the queue. If startup reports a missing or
incompatible extension, check the installed version in the database
used by the worker's data source.

PGMQ shares the `pgmq` schema across worker schemas in a database.
Give each deployment and destination a dedicated queue name, such as
`orders_prod_events` and `orders_prod_commands`. Use 1 to 47 characters.
Start with a lowercase ASCII letter, then use lowercase ASCII letters,
digits or underscores. Use durable, nonpartitioned queues. Stop every
producer and consumer before truncating a queue, replacing it or
resetting its sequence.

### Committing a send

For each new command, encode its [envelope](reference-worker.md#publishing-a-frame).
Inside a single `db.transaction` callback, call
`store.commit(connection, change)`. Only if that returns `true`, call
`commands.enqueue(connection, executionId, frame)` for each command in
order on the same connection. Let SQL failures propagate. A rollback
leaves both the checkpoint and queue unchanged. Use `publish` only for
independent sends. The adapter stores each frame as a JSON string
containing standard padded Base64. Pass the original frame to the
adapter to avoid encoding it twice.

### Recovering an interrupted consumer

Set visibility to a positive `Duration` in whole seconds. Set capacity
to a positive limit on outstanding deliveries. Each `poll` returns at
most one delivery. Pass it to [Handoff](reference-worker.md#receiving-a-delivery)
to record it durably before acknowledgment. Acknowledge or retry each
delivery before its lease expires on the database clock. A retry
delays the next attempt by one second.

Suppose a consumer claims two messages in successive polls, acknowledges
the first and closes before acknowledging the second. The second message
stays hidden until its visibility deadline. Another consumer can then
claim it. The original delivery cannot settle the new claim. If the
first consumer already saved the second message, deduplicate it by
message ID and bytes on redelivery.

## Delivering through Kafka

Use `KafkaTransport(bootstrap, topic, group, capacity)` with a
comma-separated list of bootstrap servers, a precreated topic, a
stable consumer group ID and a positive capacity. The adapter uses
Kafka clients 4.1.1 and plaintext connections. Use it only on a trusted
network. The test broker uses `apache/kafka:4.1.1`.

To carry 64 MiB frames, allow at least 65 MiB (68157440 bytes) for
the record batch including the key and metadata. Set broker
`message.max.bytes` or topic `max.message.bytes` accordingly.
Allow at least that much in `replica.fetch.max.bytes`,
`replica.fetch.response.max.bytes` and downstream consumers' fetch limits.
The adapter sets its producer request and consumer fetch limits to 65 MiB.
Keep the broker request limit above the batch size.

Create a dedicated, non-compacted topic for each deployment and destination.
For production, use a replication factor of three, set
`min.insync.replicas=2` and disable unclean leader election.
The producer waits for all in-sync replicas. Without a minimum of two,
a single copy can satisfy that acknowledgment and loss of its disk can
lose a confirmed command. With these settings, if too few replicas
remain in sync and publication fails, keep the intent pending and retry.
The single-broker test fixture has no replica redundancy.

For example, publish commands to `orders-prod-commands` and replies to
`orders-prod-events`. Give the consumers of each destination their
own group. Reopen with the same group ID to resume from committed
offsets. A new group starts at the earliest available records.
Allow enough retention for outages and retries. Monitor group expiry
as well. Once Kafka removes a record, resetting the offset cannot
recover it.

### Publishing committed work

Save the outgoing intent with the [checkpoint](reference-worker.md#recording-a-transition).
Only after that database transaction commits, call
`publish(executionId, frame)`. Kafka receives the UTF-8 execution ID
as the record key and the encoded envelope bytes as the value.
The producer uses idempotent sends and waits for all in-sync replicas.
Keep the intent available for recovery until Kafka confirms the send
and the application records that confirmation. The database commit
and broker publication are separate operations. A crash between
publication and recording confirmation can lead to a duplicate.
Republish with the original message ID and bytes.

### Tracking offsets during handoff

Serialize consumer operations, including polling, acknowledgment,
retry and shutdown. Poll regularly even at capacity so the consumer
can handle partition reassignments. Each poll returns at most one
delivery. Use [Handoff](reference-worker.md#receiving-a-delivery) to
retain each message or quarantine it before acknowledging. A Kafka null
value reaches quarantine as an empty malformed frame.

The adapter commits offsets independently for each partition. Suppose
the committed offset is 10 and the consumer holds offsets 10 and 11
from one partition. The sink durably accepts 11 first. Acknowledging 11 leaves the commit position at 10
until the consumer settles 10. Both deliveries still count toward
capacity. After successful handoff and acknowledgment of 10 the
consumer can commit 12, the next offset to read.

If the consumer retries 10, it rewinds that partition and invalidates
later attempts there. If it closes or loses the partition while 10 is
outstanding, 11 also remains uncommitted. Expect another delivery
of 11 and recognize it by its message ID and bytes. Never use Kafka
offsets as workflow identities.

A group rebalance can invalidate every outstanding delivery, even on a
partition the same consumer gets back. For example, when a second worker
joins, the first can lose its attempts on both partitions while keeping
one partition after reassignment. If settlement reports an inactive
delivery, poll for a replacement and deduplicate any repeated handoff.

## Delivering through RabbitMQ

Use `RabbitTransport(uri, queue, capacity)` with a RabbitMQ connection
URI, a dedicated destination and a prefetch limit from 1 to 65535. The worker
tests use RabbitMQ 4.2.3 and the Java AMQP client 5.25.0.

### Setting up the queues

Use a separate queue for each deployment and destination. Choose 1 to
200 ASCII letters, digits, underscores or hyphens. The adapter declares
two durable quorum queues. For example, choosing `orders-prod-events`
creates the main queue and `orders-prod-events.dead`. Reserve the second
queue for deliveries that exhaust their retries. Give the worker
permission to declare, publish to and consume from its queues.

Both queues use `x-delivery-limit=-1`. Repeated channel losses can
cause repeated broker redelivery without consuming the adapter's
explicit retry budget. Monitor redelivery rates as well as queue depth.
If a queue already exists, its declaration must match the adapter's.

Set `max_message_size` to 67108864 bytes (64 MiB) so every producer
respects the [envelope limit](reference-worker.md#publishing-a-frame).
An oversized body from another producer can disconnect consumers before
they can quarantine it. The adapter rejects oversized sends locally.

RabbitMQ 4.2.3 defaults to a 30-minute acknowledgment timeout
(`consumer_timeout`). This includes frames already prefetched into
the adapter that the host has yet to poll. If a delivery times out,
the broker closes the channel and requeues outstanding deliveries.
Choose a prefetch limit you can settle well within the timeout,
including time spent waiting for storage and retrying earlier frames.

### Confirming a publication

A publisher can keep its connection open without taking messages
from the receiving worker. Only the first `poll` starts a subscription.
After that, the broker can prefetch until the instance closes. Keep
polling and settling deliveries on any instance used for consumption.

Commit the checkpoint and outgoing intent in the database first.
Call `publish(executionId, frame)` after commit. The adapter sends a
persistent message through the default exchange using the queue name
as the routing key. Mandatory routing lets it detect an unroutable
message. Keep the intent pending if routing fails or confirmation
is lost. Republish the same frame and message ID after recovery.

Database commit and broker publication are separate operations. The
broker may accept a send even if the publisher loses the confirmation.
Use [durable handoff](reference-worker.md#receiving-a-delivery) to
recognize a duplicate before acknowledging the delivery.

### Handling retries and disconnects

Suppose the worker saves an event in PostgreSQL and loses the channel
before acknowledging it. After a transport I/O failure, close the
instance and construct a new one for the same destination. Discard
handles from the old channel. When the broker redelivers the event,
the inbox recognizes the original ID and bytes. Acknowledge the new
delivery after checking that receipt.

If the sink cannot retain a message, `Handoff.receive` requests a retry.
The caller waits 250 ms before the first retry. Each successive wait
doubles up to 16 seconds. The adapter republishes the unchanged frame
with an incremented `relang-retries` header and waits for confirmation
before acknowledging the old delivery. A crash can leave two copies.
The first eleven retries target the main queue. The twelfth sends the
message to `.dead` after 111.75 seconds of cumulative delays.

Monitor dead letters and correct the underlying failure. To replay,
pass the original execution ID and unchanged frame bytes to `publish`.
This resets the retry counter to zero. If using another tool, remove
`relang-retries` or the next failure may go straight back to `.dead`.
Acknowledge the dead copy only after confirmed publication. Redelivery
never authorizes another provider attempt.

A malformed envelope that the sink successfully quarantines requires
no retry. The dead queue handles repeated failures to retain a delivery,
including failures of the quarantine store itself.
