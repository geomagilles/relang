# Local reference runner

Use `ReferenceRunner` to drive a compiled [step program](reference-step.md)
one event at a time across Java processes. This local host stores the compiled
module, runtime, commands and replies. It supplies three deterministic handlers.
`echo` returns its argument and `fail` uses its string argument as the reason for an
`ActionFailed` with a [dispatch error](reference-step.md#reporting-a-provider-error). For `http.get`, the URL selects
a [local reply](reference-runner.md#local-http-replies). A command with
no local handler stays outstanding.

The example `WorkflowRunner` handles provider commands and rejects
spawn operations. Use the [JVM worker](reference-recovery.md#managing-a-child)
to manage child checkpoints.

A [limited batch](reference-step.md#dispatch-admission) can contain
more handles than outstanding commands. Only admitted commands have
provider work. A late reply can admit another action after a successful
return. Keep processing these commands until they settle.

## Starting and inspecting a run

The two dispatches below start before the first wait. The test trace uses a
fixed clock and numbers commands from zero in emission order. The runner
uses operation IDs and supplies its own clock.

<code-block lang="text" src="../examples/runner/orders.re"/>

From the repository root with the [native toolchain](reference-native-builds.md),
build the Java host and library together. Run the following in one shell on
Linux or macOS. Keep the temporary directory path to inspect the execution later.

```bash
./gradlew :relang-native:runnerBuild
cd experiments/native-runtime
store=$(mktemp -d)
echo "$store"
library=$(find ../../relang-native/build/native/stepLibrary \( -name librelang.dylib -o -name librelang.so \))
reference_runner() {
    "$JAVA_HOME/bin/java" --enable-native-access=ALL-UNNAMED \
        -cp "build/runner:$(cat build/cp)" ReferenceRunner "$store" demo "$@"
}
reference_runner create ../../relang-docs/examples/runner/orders.re "$library"
reference_runner describe
reference_runner resume
reference_runner status
reference_runner next
reference_runner next
```

The shell function selects the same store and execution ID (`demo`) each time.
Use one writer at a time. Each process performs at most one transition.

| Command | What to look for |
| --- | --- |
| `create` | A checked start is saved. Neither action has run. |
| `describe` | A JSON summary shows the identity, suspension reasons and outstanding work without the payloads. |
| `resume` | The saved entry runs and emits both commands. The first wait needs the quantity. |
| `status` | Inspect the stored Protobuf text response, including command arguments and operation IDs. Restrict this output to trusted callers. |
| First `next` | The quantity is 3. Execution now waits for the price. |
| Second `next` | The price is 7. The result is 21. |

Use `start` instead of `create` followed by `resume` to run the entry immediately
on a fresh ID. For a module, append the source root, qualified entry and positional
JSON argument array after the library path. The module and its imports are compiled
at launch. Keep the original artifacts for subsequent events.

## Selecting a reply

On another fresh run, read the second operation ID from `status` after the two
commands appear. Pass that ID to `next OPERATION_ID`. The price becomes available
but the quantity wait remains pending. A plain `next` then supplies the quantity.
The saved price is ready, so the same transition returns 21.

If a reply is already queued, use plain `next` to consume the oldest one first.
Selecting another operation cannot bypass that queue. With no eligible local
reply, plain `next` can leave the response unchanged. `resume` alone supplies no
missing reply.

## Scheduling a timer

For a [timer wait](reference-step.md#delivering-a-timer), use `describe`
to find the operation ID and absolute deadline in `timers`. Inspect `firedTimers` for the deadline, firing time and resolution order of each delivered timer. Rebuild the
schedule on restart, skipping registrations marked `queued`.

Use `fire OPERATION_ID FIRED_AT NOW_MILLIS` to queue a firing under the
original ID. Both times are UTC milliseconds. Omitting `NOW_MILLIS` uses
the current clock for the event. Run `next` to deliver the oldest queued
input. Queue order determines delivery even for equal times. An overdue
timer stays pending if no firing has been queued.

## Sending an approval

Use the shell function above with a **fresh** store. Create the
[approval example](reference-operations.md#waiting-up-to-a-day-for-approval)
without running its first instruction. Accept a message and then start the wait.

```bash
store=$(mktemp -d)
root=../../relang-docs/examples/signals
reference_runner create "$root/approval.relang" "$library" "$root" approval.decide '[]'
reference_runner signal A Approval '{"$type":"Approval","approved":true,"reviewer":"Sam"}'
reference_runner resume
reference_runner describe
```

The `signal` command takes the message ID, type and one tagged JSON
value. Its receipt follows storage. If you miss that receipt, repeat
the identical command. The message appears once in `signals`.

Find the pending `Approval` in `receives`. Run
`reference_runner match A OPERATION_ID`, substituting its `operationId`.
The command delivers one eligible pair and the result is `approved`.
An identical retry leaves the consumption unchanged. A new message
after closure fails. If a different event is already queued for
processing, finish it first and recheck [eligibility](reference-step.md#delivering-a-signal).

## Blockers and cancellation

A Java host using `WorkflowRunner.create` can install initial host blockers.
Inspect `describe` before replacing the list with `setBlockers`. Keep every
reason that still applies. Clearing one of two blockers leaves the other active.
Once all are cleared, use `resume` to run a ready start or continuation.

A program can [cancel an individual dispatch](reference-step.md#withdrawing-a-command)
and continue. A queued reply can still settle that dispatch. On a
successful return, check for outstanding commands before retiring the
store. An eligible notification can still need delivery after restart.

Use the runner's `cancel` command to close the owner and prevent new sends. Repeating cancellation
cannot replace an existing terminal result. A verified late reply can still
settle a previously sent operation. If the runner reports an unknown execution,
check the store path and ID before creating anything. A new execution would
have a different history.

## Recovering an interrupted send

A Java host using `WorkflowRunner.publishAttempt` receives the attempt
ID and command in its callback. The runner saves the attempt before
invoking the callback. If it stops during publication, treat `SENDING`
as an unknown outcome after restart. Check the attempt history in
`describe` before authorizing any further send.

Use `confirm` to queue a verified completion with its original attempt
ID and receipt. Use `invalidate` with a `Fence` only when the provider
proves that the attempt had no effect and cannot take effect later.
A terminal verdict joins the input queue. A permitted retry uses the
saved budget and deadline. See [retrying a command safely](reference-recovery.md#retrying-a-command-safely).

## Local HTTP replies

For the [two-page example](reference-operations.md#http-get), start
`pages.check` and use `next` twice on the same execution. Serve each GET
before its captured deadline, 60 seconds after creation by default. At or
after that deadline, `next` records `ActionTimedOut` for the unsent GET
without calling the handler. For a repeatable run, set
`-Drelang.nowMillis=1000` on the Java command for both `start` and each
`next` call. The built-in handler performs no network I/O.

| URL | Result |
| --- | --- |
| `https://example.test/ok` | 200 OK, `content-type` set to `text/plain` and the bytes of `hello` |
| `https://example.test/missing` | `HttpStatus` with 404 Not Found and the bytes of `missing` |
| Other valid URLs, including `https://example.test/invalid` | `InvalidResponse` |

Keep the [original command and reply](reference-step.md#http-commands)
together on restart. A saved success already contains the headers and body.

## Linked payment commands

For the [checkout module](reference-operations.md#typed-payment-actions),
the Java host supplies the provider. The built-in echo and failure
handlers cannot process a charge. Read the captured
[payment policy](reference-step.md#payment-commands) for each operation.
Record the send and retain each verified reply under its own operation
ID. If two replies are queued, deliver one per transition. After a
restart, deliver the remaining reply without sending the charge again.

## Restoring a compatible build

The runner checks the archived module digest, runtime identity, action signatures
and saved format before running work. A custom Java host must reopen with the
same versioned action manifest. A different handler contract needs a new execution.

| Diagnostic | Recovery |
| --- | --- |
| `IncompatibleCode` | Restore the archived module, compatible library and original bindings. For a new start, rebuild the compiler and library together. |
| `UnsupportedSnapshotFormat` | Reopen with a host that understands the saved envelope and snapshot versions. |

Preserve the original store, journal and artifacts while resolving a rejection.
Do not rewrite version fields or replace suspended code with a fresh compilation.
See [step persistence](reference-state-format.md#step-protocol) and
[resource limits](reference-recovery.md#resource-limits-and-panic).
