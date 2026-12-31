# ReLang documentation

ReLang programs can suspend, save their state and continue in another process. Try the
[getting started tutorial](tutorial-getting-started.md) to run a small program, then
[save a checkpoint](howto-suspend-resume.md) and resume it.

Explore the [Language Guide](reference-language-syntax.md) for the rules behind a program,
from [variables](reference-bindings.md) and [functions](reference-functions.md)
to [waiting for a result](reference-awaitables.md).

## Choose a host

| Goal | Start here |
| --- | --- |
| Run a local file or try an expression | [Run a program](howto-run-programs.md) |
| Inspect a diagnostic or navigate an import | [Editor diagnostics and navigation](reference-editors.md) |
| Drive a local step execution | [Local reference runner](reference-runner.md) |
| Recover after an interrupted provider call | [Recovering an execution](reference-recovery.md) |
| Save a computation and finish it later | [Control execution](tutorial-execution-control.md) |
| Send requests, deliver signals or advance timers | [Awaitables](tutorial-awaitables.md) |
| Drive a compiled module with individual replies | [Native builds and embedding](reference-native-builds.md) |
| Embed a managed worker in C | [Managed runner](reference-native-builds.md#managed-runner) |
| Call compiled code or run a script from Python | [Python SDK](reference-python.md) |
| Upgrade an application with work in progress | [Runtime compatibility](explanation-runtime-versioning.md) |

## What is available?

These pages document the interpreter in this checkout. The
[ReLang v0.1 specification](https://github.com/geomagilles/relang/blob/specs/specs/v0.1/README.md)
defines the target language. Some examples in that specification use distributed
`spawn` or HTTP bindings that this interpreter does not accept.
To save a run, supply a [Start event](reference-cli.md#managed-events)
with `--input` and choose a checkpoint with `--state-out`. Each subsequent
transition needs an explicit event.

For defaults that can suspend, see [optional values](reference-optionals.md).
For the supported forms, see the [Language Guide](reference-language-syntax.md).
For the distinction between persistence models, see [state formats](reference-state-format.md).
