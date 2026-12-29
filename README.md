# ReLang

ReLang is an experimental language built on GraalVM Truffle. At a blocked
wait, the interpreter can save live values and suspended calls. A
compatible process can continue the same computation later.

Start with the [tutorial](relang-docs/topics/tutorial-getting-started.md). The
[implementation inventory](development/LANGUAGE.md) describes current support.
The [v0.1 specification](specs/v0.1/README.md) defines the target.

Embed [librelang](relang-native/README.md#managed-runner) to drive compiled steps or
run a script with managed local recovery through the same shared library.
The [Python SDK](relang-python/README.md) bundles both APIs in a platform wheel.

## Quick Start

### Prerequisites

For the JVM examples, install a JDK 21 toolchain and use the included Gradle
9.9.4 wrapper from the repository root. The shell examples assume a POSIX shell.

Native builds also need [GraalVM Community 25.6.5.1](https://github.com/graalvm/graalvm-ce-builds/releases/tag/graal-25.6.5.1)
with Native Image and a system C toolchain. This version matches the Truffle
libraries in `gradle/libs.versions.toml`. See [verification](#verification)
for the full environment.

### Run a Program

```bash
# Build the interpreter
./gradlew :relang-runner:installDist

# Define a shortcut to its launcher for this shell session
relang() { ./relang-runner/build/install/relang-core/bin/relang-core "$@"; }
```

Save the following as `hello.re` at the repository root.

```relang
let greeting = "Hello, ReLang!";
greeting
// Result: Hello, ReLang!
```

```bash
relang hello.re

# Start the REPL
relang
```

### Run a named function

Save this module as `orders.relang`. Each declaration belongs to the module.
The launcher calls the selected function after validating its arguments.

```relang
// Module: orders.total [4]
const PRICE = 3
fn total(quantity: Int): Int = PRICE * quantity
// Result: 12
```

```bash
relang --entry orders.total --args '[4]' orders.relang
```

The file's parent is the default source root. With `--root src`, the file
`src/shop/orders.relang` defines `shop.orders` and the entry becomes
`shop.orders.total`. Omit `--entry` to call the module's `main` function.
Imports use that same root. For example, `import price as cost from shop.items`
loads `src/shop/items.relang` and makes `cost()` available locally.
See [imports and re-exports](relang-docs/topics/reference-language-syntax.md#imports-and-re-exports)
for a three-file example and the [launcher reference](relang-docs/topics/reference-cli.md)
for argument types and recovery.

### Local bindings

Use `let` for immutable bindings and `var` for locals you reassign.
The keyword `var` is reserved and cannot be used as a name.
Parameters and loop variables are immutable. To update a copy, declare
a separate local.

```relang
fn next(previous: Int): Int {
    var count = previous;
    count = count + 1;
    count
}
next(41)
// Result: 42
```

The last `count` reads the updated value. Ending the function after
the assignment would yield `unit` and conflict with its `Int` result.
See [lines and block results](relang-docs/topics/reference-language-syntax.md#lines-and-block-results)
for the rule and [local bindings](relang-docs/topics/reference-language-syntax.md#local-bindings)
for shadowing and the warning for a `var` that is never reassigned.

### Parsing a count

`Int.parse` returns an optional integer. Use `+?` to add one when parsing
succeeds and preserve `none` when the text is invalid.

```relang
let count = Int.parse("1_999");
count +? 1
// Result: 2000
```

See [parsing integers and safe arithmetic](relang-docs/topics/reference-language-syntax.md#parsing-integers-and-safe-arithmetic)
for the accepted text, evaluation order and resource limits.

### Upgrading scripts

Separate statements on one line with `;`, including after a loop or conditional.
For example, write `while ready { run() }; finish()` or move `finish()` to the next line.

Keep quoted strings on one line. Replace physical line breaks with `\n` or `\r\n`.
Escape literal dollars in strings. For example, `"\$x"` preserves the text
`$x`. The spelling `"$x"` now inserts the value of `x` through
[string interpolation](relang-docs/topics/reference-language-syntax.md#string-interpolation).

The keyword `as` now introduces a [conversion to Float](relang-docs/topics/reference-language-syntax.md#converting-an-integer-to-float).
Rename any variable, parameter, function, type or field called `as`. Update
references, calls, named arguments, record constructors and field reads too.
Replace repeated separators such as `1__0` with `1_0`.

Use `42.0` or `42 as Float` for a `Float` parameter, binding or return value.
If an integer comes from a host reply, assigning it directly to a `Float`
now fails with `RL2001`. Even after `let n: Int = await reply`,
`n as Float` can fail with `RL2022`. Mixed arithmetic is rejected. Request a `Float`
from the host when a floating-point reply is needed. See [converting an integer to Float](relang-docs/topics/reference-language-syntax.md#converting-an-integer-to-float).

An untyped value can come from a host reply or a `Failure` field such as
`message`. If a helper returns one, a typed caller can report `RL2001`
because the inferred result is `Unknown`. Declare the helper's result type
so the runtime checks the value before returning it to the caller.
The following examples use a [worker](relang-runner/README.md) with an
`echo` provider that returns its argument.

```relang
fn read(): Int = await request("echo", 1, 1, 5s)
let n: Int = read();
n
// After resume: 1
```

When an `if`, a `match` or a list combines known and untyped values,
the inferred type can include `Unknown`. Arithmetic may then fail with
`RL2006`, or a condition with `RL2013`. Declare the expected type on the
binding or helper result before using it. For a condition, use `Bool`.
Here the `Int` annotation checks the reply before addition. A string
reply would fail at the binding with `RL3001`.

```relang
let cached = 1 == 2;
let x: Int = if cached { 1 } else { await request("echo", 2, 1, 5s) };
x + 1
// After resume: 3
```

For a failure message, annotate the helper or the binding that selects
between the message and a default. For a list, declare its element type
before using a predicate that needs a specific type.

```relang
fn describe(f: Failure): String = f.message
let f = Failure("q");
let ok = 1 == 2;
let text: String = if ok { "ok" } else { f.message };
let xs: [Int] = [1, await request("echo", 2, 1, 5s)];
text == describe(f) and xs.any { it > 1 }
// After resume: true
```

If `timer` reports `RL2024` for a reply, give the argument a static type.
For example, use `let d: Duration = await reply; timer(d)`.
The label `d:` alone cannot establish the type. For an absolute deadline,
declare the value as `Timestamp`.

Review block bodies with a result annotation and make each exit match it.
See [functions and arguments](relang-docs/topics/reference-language-syntax.md#functions-and-arguments)
for defaults, call order and warnings on repeated positional types.

Replacing a condition with `true` or `false` can narrow the inferred type of
an `if` or `match` result. If you copy that value or return it from a function,
a later assignment that used to work can now fail with `RL2001`. For example,
`var count = initialCount()` below would infer `Int`. Declare `count` as `Int?`
so it can also hold `none`.

```relang
fn initialCount() = if true { 1 } else { none }
var count: Int? = initialCount();
count = none;
"$count"
// Result: none
```

The same narrowing can occur when the skipped branch contains an empty
list or an untyped `await`. Annotate the variable you reassign with all the
types it needs, such as `Int | String` for a scalar or `[Int | String]` for
a list. If the choice depends on an input, keep the condition in terms of
that input so both branches contribute to inference.

If a counter starts at zero, replace `let count: Int = none` with
`let count: Int = 0`. If absence is meaningful, see
[optional values](relang-docs/topics/reference-language-syntax.md#optional-values)
for how to preserve it during arithmetic or track it separately.

Both `1m` and `1min` mean one minute. Before upgrading, check for numbers directly
followed by identifiers, including numbers with digit separators such as `1_0m`.
Use a newline or semicolon where you intended separate statements.
See [duration literals](relang-docs/topics/reference-language-syntax.md#duration-literals)
for examples. Keep the matching build for executions already in progress.

### Checkpoint and Resume

Save this program as `order.re`. The worker saves the suspended call while the timer is pending.

```relang
fn shipping(): Int {
    await timer(1s);
    return 5;
}
let subtotal = 37;
subtotal + shipping()
// After resume: 42
```

Use a fresh state path and run these commands individually in the same shell.
The launcher returns 75 at suspension, which Gradle `run` treats as a build failure.

```bash
# Suspends with exit code 75
relang order.re --state-out order.json

sleep 1
# Delivers the due timer, completes with exit code 0 and prints "Result: 42"
relang order.re --state-in order.json --state-out order.json
```

## Language Features

See the [syntax reference](relang-docs/topics/reference-language-syntax.md) for types,
functions, control flow and collections. Try [awaitables](relang-docs/topics/tutorial-awaitables.md),
[coordination](relang-docs/topics/tutorial-coordination.md) and
[failures](relang-docs/topics/tutorial-failures.md). For embedded runners,
see [event-driven execution](relang-core/README.md#event-driven-execution).

## Project Structure

```
relang/
├── relang-runner/      # Managed JVM worker, file journal and CLI
├── relang-core/        # Language implementation (Truffle Bytecode DSL, parser, runtime)
├── relang-lsp/         # Standalone LSP server launcher
├── relang-python/      # Direct steps and async managed execution
├── relang-native/      # Native image build for `relang` interpreter
├── relang-compiler/    # Compiler (`relangc`) to produce native executables
├── relang-textmate/    # TextMate grammar for syntax highlighting
├── relang-vscode/      # VS Code extension
├── relang-intellij/    # IntelliJ plugin
└── relang-docs/        # Writerside documentation
```

## Building Native Executables

Set `JAVA_HOME` to the matching GraalVM installation. Keep JDK 21 installed
for Gradle's compilation toolchain.

```bash
export GRAALVM_HOME="$JAVA_HOME"
export PATH="$JAVA_HOME/bin:$PATH"
native-image --version
```

### Native Interpreter (`relang`)

Build a standalone native interpreter binary:

```bash
./gradlew :relang-native:nativeCompile

# Run directly
./relang-native/build/native/nativeCompile/relang hello.re
```

### Compiler (`relangc`)

Compile ReLang programs to standalone native executables:

```bash
# Build the compiler (requires native-image in PATH)
./gradlew :relang-compiler:run --args="$PWD/hello.re -o $PWD/myprogram"

# Run the compiled program
./myprogram
./myprogram --state-out hello.json  # Record completion at a fresh path
```

## IDE Support

See the [VS Code extension](relang-vscode/README.md), [IntelliJ plugin](relang-intellij/README.md)
and [standalone language server](relang-lsp/README.md) for setup and supported editor features.

## Command-Line Reference

See [launcher options and exit codes](relang-docs/topics/reference-cli.md).
[Located diagnostics](relang-docs/topics/reference-cli.md#reading-a-diagnostic)
use one-based lines and UTF-16 columns. For a wrong initializer, follow the
carets to the value and the note to its declared type.
A suspended program exits with code 75. Supply `--state-out` to save state.

ReLang uses one Truffle Bytecode DSL interpreter. See [debugging a program](relang-core/README.md#debugging-a-program)
and the [benchmarks](benchmarks/README.md) for startup, warmed execution, snapshot size
and restore latency. The [architecture decision](development/decisions/09-interpreter.md)
explains how to finish workflows started on a previous build.

## Architecture

ReLang is built on GraalVM's Truffle framework:

```
Source Code (.re)
       │
       ▼
┌─────────────────┐
│  ANTLR Parser   │  ← Lexer/parser from ReLang.g4
└────────┬────────┘
         │
         ▼
┌─────────────────┐
│  Typed plan     │  ← Checked expressions, slots and resume sites
└────────┬────────┘
         ▼
┌─────────────────┐
│  Bytecode DSL   │  ← Operations and restore labels
└────────┬────────┘
         │
         ▼
┌─────────────────┐
│ Truffle Runtime │  ← JVM guest compilation or native execution
└─────────────────┘
```

### Resumability

On an unresolved wait, the interpreter yields the current site and
saved slots. It records the callers, handle table and execution metadata in JSON
or Protobuf. The [runner](relang-runner/README.md) keeps a sibling `.inbox` journal with the checkpoint. Keep the checkpoint, journal and sibling `.blobs` directory together. The launcher exits with code 75. On resume, it validates the source,
build and saved state, then enters the innermost suspended function at its saved
site. Returning a value resumes the caller. Earlier operands are restored from
the snapshot. See [durable execution](relang-core/README.md#durable-execution).

## Development

### Verification

`./gradlew verifyFast` runs JVM and Python unit tests, [conformance cases](conformance/),
language server tests, documentation examples, TextMate validation and VS Code
lint, tests and compilation. Install JDK 21, Python 3.9–3.13 with pip and venv, and Node.js 24 with npm.
The SDK tests install their build dependencies in a temporary environment.
The task runs `npm ci` in `relang-vscode`, replacing its installed dependencies.

`./gradlew verifyAll` adds module builds, JVM compiler validation, IDE packaging and
host tests, and the [Writerside build](relang-docs/README.md#build-the-site).
Use JDK 21, Docker with Linux amd64 container support and a display. On headless
Linux, use `xvfb-run -a ./gradlew --continue verifyAll`.

Use `$native` or `./gradlew --continue verifyNative` on demand for the native interpreter,
compiled programs, native recovery, shared library, installed Python wheel and external runner. Use the
[native environment](#building-native-executables) alongside JDK 21.
Before publishing a release, pass `./gradlew --continue verifyRelease` on the
release revision. This runs both `verifyAll` and `verifyNative`.

If Gradle cannot discover JDK 21, pass
`-Porg.gradle.java.installations.paths=/path/to/jdk-21`. See the
[CI workflow](.github/workflows/ci.yml) for the complete Linux setup.

#### GitHub Actions

CI checks pull requests and pushes to the `specs` branch. A new commit cancels
the previous run for that PR. Pushing a topic branch does not start a second run.
Every run checks skill links, roadmap structure and Python tests. The run summary
lists the [Gradle tasks selected from the changed files](.github/scripts/ci_scope.py).
For pull requests, CI compares the tested merge with its first parent (`HEAD^1`),
so changes already on the target branch do not expand the checks. Pushes compare
the entire batch with the previous branch tip. Missing history or an unexpected
pull request checkout triggers full verification.

| Changes | Additional checks |
|---|---|
| Skills, agent instructions, `development/` | None |
| `relang-docs/`, root and core READMEs | `verifyDocs` runs examples and builds the Writerside site |
| VS Code or LSP | `verifyVSCode` tests the server, lints and tests the extension, then exercises the packaged VSIX against the server |
| IntelliJ | `verifyIntelliJ` builds and tests the packaged plugin |
| Shared TextMate grammar and configuration | Both editor checks |
| Core, compiler, native library, runner, conformance, build configuration, CI or unrecognized paths | `verifyAll` |

Mixed changes combine checks in one Gradle invocation. Full verification already
includes `verifyFast` and all three targeted suites. CI runs `verifyAll` when the
change range is unavailable. To request a run on any branch, select **Actions →
CI → Run workflow** and choose the branch. Enable **Include native verification**
to run `verifyRelease`. Tags also run `verifyRelease`.

When qualifying a change to the native interpreter, Native Image configuration,
shared library or external runner, enable **Include native verification** for the
candidate revision or run `$native` locally. The standard checks compile the native
interpreter test sources and the Java step library sources.

Every language increment requires standard full verification under the
[Definition of Done](AGENTS.md#definition-of-done).

### Build Commands

```bash
./gradlew build              # Build all modules, including Writerside (Docker)
./gradlew test               # Run standard JVM tests
./gradlew :relang-runner:run   # Run launcher
```

### Generate Parser

```bash
./gradlew :relang-core:generateGrammarSource
```

### Run Tests

```bash
./gradlew :relang-core:test
./gradlew :relang-core:test --tests "com.relang.ReLangTest.testArithmetic"
```

## Documentation

Full documentation is available in the `relang-docs` module using JetBrains Writerside:

- [Getting Started Tutorial](relang-docs/topics/tutorial-getting-started.md)
- [Language Syntax Reference](relang-docs/topics/reference-language-syntax.md)
- [CLI Reference](relang-docs/topics/reference-cli.md)
- [How Resumability Works](relang-docs/topics/explanation-resumability.md)

## Contributing

Check the [development dashboard](development/README.md) and
[Definition of Done](AGENTS.md#definition-of-done) before starting a change.
The [documentation checks](relang-docs/README.md) run the ReLang examples on this page.
