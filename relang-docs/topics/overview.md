# ReLang documentation

ReLang programs can suspend, save their state and continue in another process. Try the
[getting started tutorial](tutorial-getting-started.md) to run a small program, then
[save a checkpoint](howto-suspend-resume.md) and resume it.

## Choose a host

| Goal | Start here |
| --- | --- |
| Run a local file or try an expression | [Run a program](howto-run-programs.md) |
| Save a computation and finish it later | [Control execution](tutorial-execution-control.md) |
| Send requests, deliver signals or advance timers | [Awaitables](tutorial-awaitables.md) |
| Drive a compiled module with individual replies | [Native builds and embedding](reference-native-builds.md) |
| Upgrade an application with work in progress | [Runtime compatibility](explanation-runtime-versioning.md) |

## What is available?

These pages document the interpreter in this checkout. The
[ReLang v0.1 specification](https://github.com/geomagilles/relang/blob/specs/specs/v0.1/README.md)
defines the target language. Some examples in that specification use distributed
`spawn` or HTTP bindings that this interpreter does not accept.
The current file launcher executes top-level statements and saves suspended
waits when you supply `--state-out`.

For defaults that can suspend, see [optional values](reference-language-syntax.md#optional-values).
For the supported forms, see the [syntax reference](reference-language-syntax.md).
For the distinction between persistence models, see [state formats](reference-state-format.md).
