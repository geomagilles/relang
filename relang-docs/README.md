# ReLang documentation

Start with the [overview](topics/overview.md). The [Writerside table of contents](rl.tree)
groups tutorials, how-to guides, reference and explanations by reader need.

These pages describe the current implementation. Check the [language inventory](../development/LANGUAGE.md)
and [verification evidence](../development/COMPLIANCE.md) when changing a support claim.
The [v0.1 specification](../specs/v0.1/README.md) defines the target. Label any
implementation-specific behavior and keep the specification tree read-only.

## Check the examples

From the repository root with the JDK 21 toolchain, run

```bash
./gradlew :relang-docs:checkExamples
```

[DocumentationTest](src/test/java/com/relang/docs/DocumentationTest.java) runs each
`relang` fenced program in `topics/`, the [root README](../README.md),
the [script guide](../SCRIPTING.md), the standalone [examples](../examples/),
the [core README](../relang-core/README.md) and the [compiler README](../relang-compiler/README.md).
Write a complete program in each fence. Start a module with a comment such as
`// Module: orders.total [2,3]` giving its qualified entry and optional positional
JSON arguments. Fences without this header run as scripts.
For [multi-file examples](topics/reference-language-syntax.md#modules), put
`// File: orders.relang` immediately after the module header. Start each file with
its own marker and a path relative to the source root. The test creates a fresh
source tree, loads the entry and checks that every file is reachable.
End it with an expectation on its own line.

| Last line | Check |
| --- | --- |
| `// Result: 42` | Evaluate in a fresh JVM polyglot context and compare its displayed result |
| `// Error: RL2001` | Require the named diagnostic |
| `// After resume: 42` | Reopen the saved worker files and deliver one event |
| `// After 5 resumes: 5` | Require five suspensions and restart from disk for each event |
| `// Event: 789 0=10 result=30` | Check the final event in a step trace |

The worker examples process pending operations in creation order. The test clock
advances to the next timer deadline. The example provider returns the argument
for `echo` and an `ActionFailed` with reason `inventory unavailable` for `stock`.

Start a step example with `// Step script` or `// Step module: orders.notify [7]`.
End with one line per event. Give the clock in UTC milliseconds, then `start`,
`resume`, `cancel` or a zero-based command index and JSON reply joined by `=`.
List new commands in order and the expected wait index or terminal outcome.
See [state formats](topics/reference-state-format.md).

[ExampleSurfaceTest](src/test/java/com/relang/docs/ExampleSurfaceTest.java)
also scans ReLang fences, resource samples, native runner examples, TextMate
fixtures and editor snippet bodies for manual pauses and synthetic handles.
The test report identifies examples by path and starting line. Shell commands and
host-language integration snippets are outside this source example test.

## Build the site

Use Docker with a running daemon capable of executing Linux amd64 containers.
The [JetBrains Writerside builder](https://www.jetbrains.com/help/writerside/build-with-docker.html)
image `jetbrains/writerside-builder:2026.08.0328` downloads on first use.

```bash
./gradlew :relang-docs:buildDocs
./gradlew :relang-docs:build
```

The first command renders the site. The second runs the module checks and the site build.
The container receives a staged copy of the Writerside sources and an output directory.
During staging, ReLang fences become plain text because Writerside has no ReLang highlighter.
The program text stays unchanged.

Add each new topic under `topics/` and register it in `rl.tree`. The build rejects
inspection errors, warnings and missing topic pages. Find the site in
`relang-docs/build/writerside/output/webHelpRL2-all.zip` and inspect `report.html`
or `report.json` beside it.
