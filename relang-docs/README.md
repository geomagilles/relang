# ReLang documentation

Start with the [overview](topics/overview.md). The [Language Guide](topics/reference-language-syntax.md) introduces the current language by concept.
Follow the [chapter criteria](AGENTS.md#language-guide) for every increment.
The [Writerside table of contents](rl.tree)
groups tutorials, how-to guides, reference and explanations by reader need.

These pages describe the current implementation. Check the [language inventory](../development/LANGUAGE.md)
and [verification evidence](../development/COMPLIANCE.md) when changing a support claim.
The [v0.1 specification](../specs/v0.1/README.md) defines the target. Label any
implementation-specific behavior and keep the specification tree read-only.

Each Language Guide chapter needs an executable example. List chapters as Markdown
bullet links in reading order on the [guide page](topics/reference-language-syntax.md).
[LanguageGuideTest](src/test/java/com/relang/docs/LanguageGuideTest.java) compares them with
the navigation tree. Review the content against the implementation separately.

## Check the examples

From the repository root with the JDK 21 toolchain, run

```bash
./gradlew :relang-docs:checkExamples
```

### Add a Writerside example

Keep the source and its expected outcome together in [examples/](examples/).
Write a complete script in a `.re` file or a module in a `.relang` file.
Use a descriptive name under the topic directory. The [greeting script](examples/tutorial-getting-started/hello.re)
is a minimal example. Include it from a topic on a line of its own.

```xml
<code-block lang="text" src="../examples/tutorial-getting-started/hello.re"/>
```

Use this exact form. Writerside displays the file as plain text. The same file
goes through the ReLang parser and evaluator in [DocumentationTest](src/test/java/com/relang/docs/DocumentationTest.java).
A missing file, an unpublished source or an inline ReLang fence fails the tests.
The same example can appear in more than one topic.

For a module, start the entry file with a comment such as
`// Module: orders.total [2,3]` giving its qualified entry and optional positional
JSON arguments. The entry path relative to its source root must be `orders.relang`.
For [multiple files](examples/modules/reexport/), put each module in its own file.
Start dependencies with `// File: shop/items.relang` using their path from the source
root. Include the entry and every dependency on the same page. The production module
loader follows imports and re-exports from disk. The test rejects unreachable files.

End each script or entry module with a checked expectation on its own line.
Keep the output in this comment so readers see the expectation that the test verifies.

| Last line | Check |
| --- | --- |
| `// Result: 42` | Evaluate in a fresh JVM polyglot context and compare its displayed result |
| `// Error: RL2001` | Require the first diagnostic to have the named code |
| `// After resume: 42` | Reopen the saved worker files and deliver one event |
| `// After resume: Root FAILED ActionFailed` | Reopen the terminal state and check its lifecycle and result. Summarize a failure or a list of failures by variant name, omitting generated metadata. |
| `// After 5 resumes: 5` | Require five suspensions and restart from disk for each event |
| `// Event: 789 0=10 result=30` | Check the final event in a step trace |

The worker examples process pending operations in creation order. The test clock
advances to the next timer deadline. The example provider returns the argument
for `echo` and a runtime `ActionFailed` with a `HostError` reason of `inventory unavailable`
for `stock`. The signal fixture delivers `Approval(42)`.

Start a step example with `// Step script` or `// Step module: orders.notify [7]`.
End with one line per event. Give the clock in UTC milliseconds, then `start`,
`resume`, `cancel` or a zero-based command index and JSON reply joined by `=`.
For a [local HTTP command](examples/bindings/pages.relang), use `fixture=0`
to deliver the deterministic reply for the URL in the first command.
List new commands in order and the expected wait index or terminal outcome.
For a [join of dispatches](examples/step/join.re), use `wait=join(0,1)` to
check the pending join and its direct command indices in operand order.
Use `wait=race(0,1)` for a [race](examples/step/race.re).
For a [timer](examples/time/step-clock.re), `timer(61000)` checks the
absolute deadline. Number registrations separately from dispatches,
starting at zero. Use `wait=timer0` for the first wait and `fire=0@62000`
to deliver a firing observed at 62000. The event clock still comes first.
For a [child execution](examples/spawn/capture.re), `spawn(double)`
checks the function name. Use `child=0` to execute the first command
as a child of the saved parent and report its immediate result.
Child commands share the dispatch numbering.
For a [deadline](examples/spawn/deadline.re), `start=double@10` configures
a 10 ms timeout. Check the absolute deadline with `spawn(double)@110`.
Use `tick=110` for the observed time and `cancel=0` to check the saved
cancellation request for the first command.
For [signals](examples/signals/approval.relang), `defer` saves a checked
start. Use `accept=ID=JSON` with one tagged record without spaces and
check `ack=ID`. Each new registration appears as `receive(Type)` after
the timer registrations. Number receives independently from zero. Use
`match=ID@0` to deliver the eligible message to the first receive.
For [reconciliation](examples/step/reconcile.re), add `unknown=0,1`
after the input to supply the uncertain command indices at the start
of the transition. Use `ready=timer0` to check a committed timer winner
whose caller remains suspended.
See [state formats](topics/reference-state-format.md).

[ExampleSurfaceTest](src/test/java/com/relang/docs/ExampleSurfaceTest.java)
also scans ReLang sources, resource samples, native runner examples, TextMate
fixtures and editor snippet bodies for manual pauses and synthetic handles.
The report names both the Writerside topic and its tested file.

### Publish an example in a repository guide

The [root README](../README.md), [script guide](../SCRIPTING.md),
[core README](../relang-core/README.md) and [compiler README](../relang-compiler/README.md)
display generated copies because GitHub Markdown cannot include a source file directly.
Reuse a [standalone example](../examples/) or add a complete file in
[`examples/guides/`](../examples/guides/). Use a relative link labeled `Source`,
one blank line and a fenced `relang` block. Run
`./gradlew :relang-docs:syncGuideExamples` to fill the block from the file.
Edit the file and regenerate whenever the example changes.

`checkExamples` rejects missing links and stale displays and runs the files themselves.
Shell commands and host-language integration snippets are outside this source example test.

## Build the site

Use Docker with a running daemon capable of executing Linux amd64 containers.
The [JetBrains Writerside builder](https://www.jetbrains.com/help/writerside/build-with-docker.html)
image `jetbrains/writerside-builder:2026.08.0328` downloads on first use.

```bash
./gradlew :relang-docs:buildDocs
./gradlew :relang-docs:build
```

Both commands require `checkExamples` before rendering. The container reads a staged
copy of the topics and their source files. The build compares each rendered example
with its file, including the expectation. The second command also builds the module.

Add each new topic under `topics/` and register it in `rl.tree`. The build rejects
inspection errors, warnings and missing topic pages. Find the site in
`relang-docs/build/writerside/output/webHelpRL2-all.zip` and inspect `report.html`
or `report.json` beside it.
