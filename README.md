<img src="assets/relang.png" alt="ReLang" width="246">

# Programs that survive process restarts

ReLang is an experimental programming language for durable execution.
When a function has to wait, the process can exit. Another process can
pick up the same call, including its local values and the work left to do.

[Try it](#quick-start) · [Examples](examples/) · [Documentation](#documentation) · [Roadmap](development/ROADMAP.md) · [Run verification](CONTRIBUTING.md#github-actions)

[![License: MIT](https://img.shields.io/badge/license-MIT-6456da)](LICENSE)

[Source](examples/order.re)

```relang
fn shipping(): Int {
    await timer(1s);
    return 5;
}
let subtotal = 37;
subtotal + shipping()
// After resume: 42
```

The first process saves the pending addition and the call to `shipping()`.
When you deliver the timer firing, a second process returns `5` from that call and
finishes the addition using the saved `37`.

The compiler follows calls through helpers to infer which ones can suspend.
In VS Code, [hover over a function](relang-docs/topics/reference-editors.md#reading-function-effects)
to see its result type, possible suspension and purity.

## Why ReLang?

An order may wait for payment for hours. An approval may take days.
With ReLang, you can express the wait inside the function that needs the
answer. The runtime keeps track of where to continue, even inside a loop
or a nested call.

The file launcher accepts one explicit event per managed run. To wait for an external service,
use a [worker](relang-runner/README.md) with a provider that sends the
request and delivers its outcome. The host owns those external effects.

## Quick start

Use JDK 21 and a POSIX shell. The included Gradle wrapper downloads the
build dependencies on first use.

```sh
git clone https://github.com/geomagilles/relang.git
cd relang
./gradlew :relang-runner:installDist
bin=./relang-runner/build/install/relang/bin/relang
"$bin" examples/hello.re
```

You should see `Result: Hello, ReLang!`. Run `"$bin"` alone to open the REPL.

### Choose a command

| Command | Responsibility |
| --- | --- |
| `relang` | Run one script. Use managed state for recovery across crashes. |
| `relang-step` | Apply [one explicit Core event](relang-docs/topics/reference-cli.md#one-event-per-process) and return a binary response with state and commands. |
| `relang-worker` | [Consume queued work](relang-docs/topics/reference-worker.md#queue-worker-command) across processes sharing a database. |

Install the JVM commands from the repository root.

```sh
./gradlew :relang-runner:installDist :relang-worker:installDist
export PATH="$PWD/relang-runner/build/install/relang/bin:$PWD/relang-worker/build/install/relang-worker/bin:$PATH"
```

### Checkpoint and resume

Start a managed run with a test clock at 1000 UTC milliseconds.
Use Python 3 to play the scheduler in this example. Exit code **75**
means the program suspended.

```sh
state=$(mktemp -d)
"$bin" examples/order.re --state-out "$state/order.json" --trace \
  --input '{"executionId":"order-1","eventId":"start","timestamp":1000,"type":"Start"}' || test "$?" -eq 75
"$bin" --inspect-state "$state/order.json"
```

The [trace](relang-docs/topics/reference-cli.md#tracing-a-saved-execution)
shows a timer due at 2000. [Inspection](relang-docs/topics/reference-cli.md#inspecting-a-checkpoint)
leaves the timer pending. Read its operation ID and explicitly deliver the firing at 2000.

```sh
"$bin" --inspect-state "$state/order.json" | python3 -c '
import json, sys
timer, = json.load(sys.stdin)["outstanding"]
print(json.dumps({"executionId":"order-1", "eventId":"fire-1", "type":"TimerFired",
                  "operationId":timer["operationId"], "timestamp":2000, "firedAt":2000}))
' > "$state/event.json"
"$bin" examples/order.re --state-in "$state/order.json" --state-out "$state/order.json" \
  --event "$state/event.json" --trace
# Result: 42
```

Keep the checkpoint, its `.inbox` journal and its `.blobs` directory together.
Resume with the same source, runtime build and host bindings.
Both `--input` and `--event` accept a file or inline JSON. See
[checkpoint recovery](relang-docs/topics/howto-suspend-resume.md) for details.

## Language at a glance

A handle represents a future outcome. Two references to the same timer
share one result, so this program suspends only once. Compare handles
with `==` to check [operation identity](relang-docs/topics/reference-awaitables.md#comparing-handle-identity)
before or after a restart. Use `wait alarm` to select the original timer
when it fires and `await alarm` to collect the timestamp. Both prefixes
preserve a failure. You can [save the selection](relang-docs/examples/awaitables/saved-selection.re)
and collect it later.

[Source](examples/reminder.re)

```relang
let alarm = timer(1s);
let reminder = alarm;
await alarm;
await reminder;
reminder.hasSucceeded()
// After resume: true
```

With a worker that echoes requests, you can start two operations before
waiting for either. The result follows operand order. Use
[`wait (price and count)`](relang-docs/topics/reference-coordination.md#waiting-for-both)
to select the original handles. A failed join leaves its other operations
running while the caller handles the failure.

[Source](examples/guides/join.re)

```relang
let price = request("echo", 21, 1, 5s);
let count = request("echo", 2, 1, 5s);
await (price and count)
// After 2 resumes: (21 & 2)
```

Use [spawn](relang-docs/topics/reference-spawn.md) to start a named
function in its own execution. A [JVM worker](relang-docs/topics/reference-recovery.md#managing-a-child)
or [step host](relang-docs/topics/reference-step.md#starting-a-child)
saves the child separately and reports its outcome to the parent.
A [host deadline](relang-docs/topics/reference-spawn.md#when-a-child-has-a-deadline)
can resolve the wait and request cancellation together.

## Architecture

ReLang uses GraalVM Truffle. At a blocked wait, the interpreter records
live values, suspended calls and operation handles. The runner persists
them and checks compatibility before restoring them.

```text
Start          subtotal + shipping() → await timer → save and exit
                                                        │
                                            checkpoint + journal
                                                        │
TimerFired     Result: 42 ← 37 + 5 ← return 5 ← restore and resume
```

[Interpreter internals](CONTRIBUTING.md#architecture) · [State formats](relang-docs/topics/reference-state-format.md) · [Benchmarks](benchmarks/README.md)

## Documentation

| Goal | Start here |
| --- | --- |
| Learn the language | [First program](relang-docs/topics/tutorial-getting-started.md), [syntax](relang-docs/topics/reference-language-syntax.md), [scripts and modules](SCRIPTING.md) |
| Wait for approval | [Race a signal against a deadline](relang-docs/topics/reference-operations.md#waiting-up-to-a-day-for-approval) |
| Cancel work | [Withdraw a timer or request cancellation](relang-docs/topics/reference-cancellation.md) |
| Coordinate work | [Awaitables](relang-docs/topics/tutorial-awaitables.md), [coordination](relang-docs/topics/tutorial-coordination.md), [failures](relang-docs/topics/tutorial-failures.md) |
| Run a program | [CLI](relang-docs/topics/reference-cli.md), [native builds](CONTRIBUTING.md#building-native-executables) |
| Embed ReLang | [Python SDK](relang-python/README.md), [C library](relang-native/README.md#managed-runner), [JVM](relang-core/README.md#event-driven-execution) |
| Set up an editor | [VS Code](relang-vscode/README.md), [IntelliJ](relang-intellij/README.md), [LSP](relang-lsp/README.md) |

## Project status

ReLang is under active development. Check the [implementation inventory](development/LANGUAGE.md)
for supported features and limitations, and the [verification records](development/COMPLIANCE.md)
for test coverage. The [v0.1 specification](specs/v0.1/README.md) describes the target.

[Contributing](CONTRIBUTING.md) · [Build commands](CONTRIBUTING.md#build-commands) · [MIT license](LICENSE)
