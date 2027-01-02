# File launcher reference

The JVM and native interpreters both use `relang` for one script execution.
The JVM distribution also includes `relang-step` for [one Core event](reference-cli.md#one-event-per-process).
Install [relang-worker](reference-worker.md#queue-worker-command) separately for queue consumption.
For crash recovery of one execution, start with `--input` and `--state-out`.
Retain the checkpoint, journal and blobs together. A plain invocation without
a state path does not persist the run.
With no arguments the JVM launcher starts an interactive session.

```text
relang [options] [file.re | file.relang]
```

## Options

| Option | Meaning |
| --- | --- |
| `--root DIR` | Resolve the entry module and all imports relative to this directory. Defaults to the source file's parent. |
| `--entry NAME` | Call a qualified module function. Defaults to `<module>.main`. |
| `--args JSON` | Pass a positional JSON array to the module entry. Defaults to `[]`. |
| `--step PATH` | Read one RLS3-framed protobuf `StepRequest` and write an RLS3-framed `StepResponse` to standard output. |
| `--input FILE_OR_JSON` | Start a managed execution. Supply one Start envelope and `--state-out`. |
| `--event FILE_OR_JSON` | Deliver one subsequent event. Supply both `--state-in` and `--state-out`. |
| `--state-in PATH` | Verify the checkpoint with `PATH.inbox` and `PATH.blobs` for the supplied event. |
| `--state-out PATH` | Save the checkpoint and its journal on suspension or completion. Use a new path when starting. To update an existing execution, supply the same path for both options. |
| `--state-format FORMAT` | Select `json` (default) or `protobuf` for the checkpoint. The journal always uses Protobuf. |
| `--trace` | Write one JSON object per worker observation to standard error. Requires `--state-out`. |
| `--inspect-state PATH` | Read a committed managed checkpoint and print a JSON summary. Only `--state-format` can accompany this option. |
| `--inspect` | Enable the Chrome DevTools inspector. |
| `--inspect.port N` | Choose the inspector port. The default is 4711. Use 0 for an available port. |
| `-h`, `--help` | Print usage. |

Keep the [checkpoint and journal](reference-state-format.md) together. Resume with the
same build, source and host bindings. To run a file directly without a
store, omit both the event and state options.

## Managed events

Use `--input` once for a new execution or `--event` once to advance a saved
one. Each invocation accepts one JSON object. Use a file path or quote
the object as one shell argument. For example, the following commands
are alternatives if `start.json` contains the displayed object. Use
`order.re` from the [shipping example](tutorial-execution-control.md).

```bash
relang order.re --input start.json --state-out run.json --trace 2>start.trace
relang order.re --input '{"executionId":"order-1","eventId":"start","timestamp":1000,"type":"Start"}' --state-out run.json --trace 2>start.trace
```

For the next invocation use the [timer walkthrough](howto-suspend-resume.md#continue-in-another-process)
to create `event.json`. Both forms below deliver the same event.

```bash
relang order.re --state-in run.json --event event.json --state-out run.json
relang order.re --state-in run.json --event "$(cat event.json)" --state-out run.json
```

A leading `{` after whitespace selects inline JSON. A malformed object
gives a JSON error. Prefix a path starting with `{` with `./`.
Repeating either event option, combining the two, or loading state without
an event are errors. For read-only access use [inspection](reference-cli.md#inspecting-a-checkpoint).

Each envelope requires four fields. Use nonblank string IDs and signed
64-bit integers for times. Unknown and duplicate fields are errors.

| Field | Meaning |
| --- | --- |
| `executionId` | A unique string for this execution. Keep the original value across restarts. |
| `eventId` | A string identifying one input within the execution. Reuse it only for [redelivery](reference-recovery.md#retrying-a-cli-event). |
| `timestamp` | UTC milliseconds when the host first emits this event. A retry preserves the original integer. |
| `type` | The event name from the table below. Supply its fields in the same object. |

| Type | Additional fields and effect |
| --- | --- |
| `Start` | Start the script or selected entry. A named start can set `deferred` to `true` and supply initial `blockers`. Pass module arguments with `--args`. |
| `Resume` | Run a ready continuation. This cannot fire a timer or match a signal. |
| `Cancel` | Request cancellation of the execution. A canceled execution prints `Canceled` and exits with 0. |
| `SetBlockers` | Supply a `blockers` array of host restrictions. |
| `TimerFired` | Supply the registered `operationId` and the observed `firedAt` in UTC milliseconds for a timer or eligible request deadline. |
| `SignalAccepted` | Enqueue a signal with `signalId`, `signalType` and `value`. |
| `SignalMatched` | Match a pending receive by `operationId` with the eligible `signalId`. |
| `Completion` | Supply `operationId` and `value` for a local operation. |
| `Confirmed` | Supply `operationId`, `attemptId` and `receipt` for a recorded provider attempt. Include exactly one of `value` or `reason`. |
| `Invalidated` | Supply `operationId`, `attemptId`, `evidence`, `noEffect` and `fenced` for a recorded attempt. |

In `blockers`, list each of `InvalidPolicy` and `ResourceLimit` at most
once. Clearing a resource limit requires a compatible profile change.
Use `Resume` when a deferred entry is ready. Set `value` using the
[module argument conventions](reference-cli.md#module-arguments) for
one value. For a signal, supply a record matching its declaration.

For [approval.decide](reference-operations.md#waiting-up-to-a-day-for-approval),
start with `--entry approval.decide --trace`. Save the `operationId` of
the `RegisterReceive` command, distinct from the race and timer IDs.
Send `SignalAccepted` with `signalId` set to `A`, `signalType` set to
`Approval` and `value` set to
`{"$type":"Approval","approved":true,"reviewer":"Sam"}`.
The program still waits. Send `SignalMatched` with the same `signalId`
and the saved receive `operationId` to obtain `approved`. Use a new
`eventId` for each event and the original `executionId` throughout.

For a successful `Confirmed` reply, send `value`. For a provider failure,
send a nonblank `reason` string such as `"provider-offline"`. Report a
business outcome such as a declined payment in `value`. For the
[checkout example](reference-operations.md#typed-payment-actions), use
a record such as `{"$type":"payments.Declined","reason":"refused"}`.
A `reason` on the event itself creates an `ActionFailed` failure with
`ProviderUnavailable` for linked payments, `InvalidResponse` for
[HTTP GET](reference-operations.md#http-get) or `HostError` for a generic
request. For a successful GET, supply `value` as a record with
`"$type":"http.HttpResponse"`, integer `status`, string `statusText`,
`headers` tagged as `$json` and `body` tagged as `$bytes`.
Use a typed host to deliver a final 404 as `HttpStatus`. The launcher uses the saved action name and the event's
`timestamp` for `failedAt`. You cannot supply a raw `$failure` value.

Each numeric token must fit the input byte limit. If an admitted
`Completion` or `Confirmed` reply exceeds the execution's integer magnitude
limit, the worker retains the reply and blocks execution with `ResourceLimit`.

The file launcher never calls a provider. A local completion cannot
confirm a provider request. To invalidate an attempt you must have proof
of no effect and a fence against later sends. Both flags must be `true`.
Follow the [provider evidence rules](reference-recovery.md#retrying-a-command-safely)
before reporting an outcome. The managed CLI rejects `Tick`, `NoEffect`
and `Withdrawn`. The [binary step interface](reference-cli.md#one-event-per-process)
has its own input types.

The scheduler chooses which due timer to fire. Its `firedAt` must be at
least the registered `deadline`, even when the event arrives late.
The firing time can precede the emission time. For a timer due at 2000,
a firing observed at 2000 and delivered at 2500 still resolves to 2000.
Waiting in the shell never advances a checkpoint. Submit each firing
separately. The same rule applies to accepting and matching a signal.

## Inspecting a checkpoint

Use the JVM launcher or the native interpreter to see why an execution
is waiting without waking it. Compiled standalone programs do not accept
this option.

Run the first command for the [shipping example](howto-suspend-resume.md#check-the-saved-timer).
Use the second for a checkpoint saved as Protobuf.

```bash
relang --inspect-state run.json
relang --inspect-state run.pb --state-format protobuf
```

Supply the checkpoint path without a source file. The default encoding is
`json`. Keep the [journal and blob directory](reference-state-format.md#managed-worker-journal)
beside the checkpoint. A read-only copy works. Inspection never evaluates
the program, fires a timer, consumes input, contacts a provider or repairs
the journal. Use `--inspect` for source debugging instead.

On success the command prints one JSON object to standard output and exits
with 0, even for a suspended or failed execution.

| Field | What to check |
| --- | --- |
| `executionId`, `build`, `revision` | Identify the execution, verified runtime build and checkpoint revision. The launcher checks compatibility using the stored source digest and bindings. The summary omits the private checkpoint fingerprint, which can depend on entry arguments. It cannot verify a local source file you plan to use for recovery. |
| `state` | `Running` or `Suspended` for an open execution. Terminal states are `Completed`, `Failed`, `Canceled` and `Panicked`. |
| `blockers`, `waitIds` | Read every reason. A `Wait` can coexist with `OutcomeUnknown`. A host restriction can block progress even when there is no awaited handle. |
| `outstanding`, `history` | Pending work and past operations. Match each `operationId` to the [live trace](reference-cli.md#tracing-a-saved-execution). Timers and requests include the absolute `deadline` in UTC milliseconds, even if the trace was lost. Check `kind`, `status`, `cancellationRequested` and the `attemptId` and `outcome` of each entry in `attempts`. |
| `failure` | Only for a [top-level failure](reference-failures.md#root-outcomes). Shows `category` and `id`. A list containing a failure still gives `Completed`. |

For a linked payment or GET, find the `Dispatch` in the `commands` array of
the `commit` trace record. Compare that command with the entry
in `outstanding` or `history`. Both expose `family`, `action`, `binding`,
`maxAttempts`, `deadline`, `delayMillis` and `repeat`. The managed host
uses zero delay. With one attempt, `repeat` is `never`. With a larger
budget, `fencedNoEffect` requires proof that earlier attempts had no
effect and cannot take effect later. The summary adds `startedAt` in
UTC milliseconds to each attempt.

The summary omits values, provider payloads, messages and nested causes.
As in the trace, execution IDs outside the lowercase UUID format appear
as SHA-256 hashes. Failure IDs are visible. Use opaque IDs without private data.
Check outstanding work even after the execution closes. `OutcomeUnknown`
means a send may have reached the provider. Obtain [delivery evidence](reference-recovery.md#retrying-a-command-safely)
before retrying. A ready race can leave `OutcomeUnknown` without `Wait`.
Check every outstanding attempt, even if the application has discarded
its handle. Supply each verified `Confirmed` or `Invalidated` separately.

A writer can advance the execution immediately after inspection. If the
launcher reports a concurrent write, retry against a stable store.
Within a JVM, another store operation can also keep the local lock busy.
Avoid paths where resolving `..` across a symbolic link changes the
checkpoint directory.
An interrupted write can require [worker recovery](reference-recovery.md#reopening-a-jvm-worker).
A retained start with no committed checkpoint has no root to inspect.
If the checkpoint or journal is missing, check the path and the files
copied with it. For a read error check permissions. An incompatible build
or storage version requires the matching runtime. For a damaged checkpoint,
check the selected encoding and the integrity of the store files. Inspection errors go to standard error and exit with 1.

## Tracing a saved execution

The steps below use the JVM launcher. The native interpreter and managed
standalone executables also accept `--trace` with `--state-out`.

To find out why a run stopped, add `--trace` when you start it and again
when you resume it. Follow the [shipping example](howto-suspend-resume.md)
with a fresh checkpoint. The first process saves a timer and exits with 75.
After you deliver `TimerFired`, the second process prints `Result: 42` and exits with 0.
Tracing leaves standard output, exit codes and checkpoint contents unchanged.

Read the two records with `phase` set to `commit` in order.

1. The `Start` event leaves the execution `Suspended`. Check `blockers` and
   `waitIds` to see why it stopped. Find the timer's `operationId` in `commands`.
2. The `TimerFired` event has the same `executionId` and timer `operationId`, a new
   `eventId` and a later `revision`. Its `state` is `Completed`.

A `RegisterTimer` or managed `Dispatch` command includes its absolute
`deadline` in UTC milliseconds. Keep the original IDs from your input.
Trace IDs can be hashed. A duplicate delivery produces no new commands.

A `blocked` record with `ResourceLimit` means the worker retained an
input without committing the calculation. Check the original event ID
and timestamp. The command list is empty. Revision zero means the start
was retained before the first checkpoint. Resolve the resource limit
before resubmitting the original input.

For a payment or GET blocked by deployment policy, check `policyError` in the
trace or committed checkpoint summary. It identifies the family, operation
and setting. [Repair the policy](reference-recovery.md#recovering-a-payment)
and resubmit the original input. If the first start is still pending,
only the trace and journal are available.

The event `timestamp` is the original emission time in UTC milliseconds.
The `commands` array preserves the order of the new commands committed
with that event. Within an execution, identify each command by the event ID
and its zero-based `commandIndex`. Two operations can finish in a different
order. Match each reply by operation ID.

An [embedded JVM worker](reference-recovery.md#tracing-provider-attempts)
can also report a `dispatch` attempt. The file launcher does not send
requests to a provider.

Trace records omit arguments, payloads and result values. Standard error
can also contain ordinary diagnostics, including source text. Review it
before sharing. A crash or a failed output stream can leave gaps even after
a commit. Use the [checkpoint and journal](reference-state-format.md#managed-worker-journal)
for recovery. Enabling tracing later only shows new observations.

Tracing is off by default. The interactive session
and [step mode](reference-cli.md#one-event-per-process) cannot use `--trace`.

## Module arguments

Save this file as `src/shop/orders.relang`. Each directory under the root and the
file stem must be a valid ReLang identifier. The path gives the module its name,
`shop.orders`. The three module options apply only to `.relang` files.

<code-block lang="text" src="../examples/cli/arguments/shop/orders.relang"/>

```bash
relang --root src --entry shop.orders.total --args '[2,1.5]' src/shop/orders.relang
```

Use `42` for `Int` and `42.0` for `Float`. The launcher preserves that distinction.
JSON strings and booleans supply strings and booleans. Use `null` for `none`, an
array for a list and a tagged object for a record. You can omit trailing arguments
with defaults. An explicit `null` supplies a value.

A map argument contains an ordered `$map` array of key and value pairs.
Specify `keyKind` as `INT` or `STRING`, including for an empty map.
The two key types stay distinct even when their printed forms match.

<code-block lang="text" src="../examples/cli/map-arguments/orders.relang"/>

For a [product](reference-products.md), pass a
`$product` object with exactly two components. Nest the tag to preserve
grouping. Here the second component is a price and quantity pair.

<code-block lang="text" src="../examples/cli/product-argument/orders.relang"/>

In a single file without imports or re-exports, use the record name as the tag,
for example `{"$type":"Item","price":3}`. In a linked program, qualify the tag
with the module that declares the record. This also applies to records in the
entry module. An import alias does not change the tag.

One exception applies when running the [GET adapter](reference-operations.md#http-get)
directly. A single-file `http` module that binds `http.get` uses qualified
tags, including `http.HttpResponse`, so providers can return the same reply
as for an imported adapter. Naming an ordinary file `http.relang` leaves
its tags local.

Save these two files under `src/`. The declaration in `shop/items.relang` gives
the record its tag `shop.items.Item`.

<code-block lang="text" src="../examples/cli/imported-record/shop/items.relang"/>

<code-block lang="text" src="../examples/cli/imported-record/orders.relang"/>

```bash
relang --root src --args '[{"$type":"shop.items.Item","price":3}]' src/orders.relang
```

The launcher checks the signature and all supplied arguments before evaluating
defaults or saving state. A handle anywhere in the entry signature prevents launch,
even with an empty list for `[*Int]` or an integer for `Int | *Int`. Handles can
still be used inside functions. When resuming, supply the same module, entry and
argument text as on the initial launch. The launcher checks every file reached
through [imports and re-exports](reference-modules.md#imports-and-re-exports).
Changing even one imported file prevents resume. Restore its original contents
and retry with the saved state.

## One event per process

Use the JVM launcher or native interpreter with a script or module. For example,
given a binary start request in `request.rls3`, run the queued echo case from the
repository root.

```bash
relang-step conformance/events/queued/program.re --request request.rls3 > response.rls3
```

The JVM command requires a request and never starts a REPL. The native
and JVM interpreters also accept `relang --step request.rls3 FILE`.
The caller persists the response, dispatches commands and supplies the next event.

This implementation-specific mode uses [the step protocol](https://github.com/geomagilles/relang/blob/specs/relang-core/src/main/proto/step.proto).
Frame each protobuf message with the four ASCII bytes `RLS3` and a four-byte big-endian
payload length. Include the integer profile and a `Running` control projection with positive
generation and revision, sorted canceled operation IDs, no blockers and no fault.
See the [ABI 3 contract](https://github.com/geomagilles/relang/blob/specs/relang-native/README.md#shared-library).

Supply a unique execution ID and arguments on start. Keep the same source, selected entry,
profile and build across invocations. Send the previous state with one completion, tick,
resume, fenced no-effect verdict, [timer firing](reference-step.md#delivering-a-timer),
a [signal acceptance or match](reference-step.md#delivering-a-signal)
or a [child report](reference-step.md#starting-a-child) in `child_reported`.
For [compiled child deadlines](reference-step.md#delivering-a-child-deadline),
supply `child_timeouts` and send an explicit `tick`.
The file launcher does not schedule children. Use the
[JVM worker](reference-recovery.md#managing-a-child) for managed child runs.
For a timer, use the binary `timer_fired` field. The JSON `--event` option
belongs to managed execution. The host manages owner cancellation and blockers outside this interface.
To propagate a committed parent cancellation to a child, send the child's
state with the `cancel` event and `canceled_by_parent = true`. Save the
child outcome before reporting it to the parent.
For a live continuation, the host can supply [proof of unsent work](reference-step.md#withdrawing-a-command)
in `withdrawable_operation_ids`. Include all uncertain operation IDs in
the [control projection](reference-state-format.md#reconciliation-state),
including the one whose verified outcome you are delivering.
Commit the entire response
before dispatching its commands. Use a fresh output path to preserve the
previous commit if a request fails.

A valid response exits with 0 even when the execution is waiting. A rejected
request exits with 1 and reports the error on standard error. Keep `--step`
separate from `--args`, worker state and inspector options. For a compiled
executable, [select step mode at build time](reference-native-builds.md#one-event-programs).

## File execution status

The following codes apply to ordinary file execution.

| Exit code | Meaning |
| --- | --- |
| 0 | The launcher returned a result or reported cancellation. A direct failure can still mean a [failed execution](reference-failures.md#root-outcomes). |
| 1 | An error prevented completion, for example a parse error, invalid state or missing file. |
| 75 | Execution has not finished. A managed run can pause before entry or at a wait. |

See [Run a program](howto-run-programs.md) and [Save and resume a checkpoint](howto-suspend-resume.md).

## Reading a diagnostic

Save this program as `program.re`. The launcher reports `RL2001` and exits with
status 1 because the initializer is a string and the declaration requires an integer.

<code-block lang="text" src="../examples/cli/program.re"/>

The diagnostic on standard error includes these lines.

```text
error[RL2001]: Cannot assign String to variable of declared type Int
 --> program.re:1:14
  |
1 | let n: Int = "oops";
  |              ^^^^^^
note: Declared type Int at 1:8
help: Use a value compatible with Int.
```

The carets cover the value, including its quotation marks. The note points to
the annotation. For a count, replace `"oops"` with an integer. If the variable
should hold text, change the annotation to `String`.

File locations count lines and columns from one. The language server starts
both at zero, so the same value occupies offsets 13 through 18 on line zero.
Both count UTF-16 code units. An emoji such as `😀` takes two units, and a
CRLF line ending starts one new line.

A warning allows evaluation to continue. Read the exit status to tell whether
evaluation finished, suspended or failed. Review suggested edits against the
current file. A numeric mismatch requires a decision about precision or range.
For example, `1.5` cannot be represented exactly as an integer. The diagnostic
leaves that choice to you. See [when the editor offers a quick fix](reference-editors.md#when-a-quick-fix-is-available).
