# Contributing to ReLang

Start with the [examples](examples/) and the [development dashboard](development/README.md).
For a bug report, include the smallest program that reproduces it, the command,
the revision, your environment and the expected and actual output. Use synthetic
data. Checkpoints, journals and blobs can contain private values.

For a proposed language change, check the [roadmap](development/ROADMAP.md)
and [decisions](development/decisions/README.md) first. Leave `specs/` and
the conformance CSV unchanged. Maintainers handle specification updates separately.

Create a branch from `specs`, keep the patch focused and include a regression
test for a fix. Run `./gradlew :relang-docs:checkExamples` for example changes.
For language work, follow the [Definition of Done](AGENTS.md#definition-of-done).
Open a pull request against `specs` with the commands you ran, their outcomes
and any checks you skipped.

## Prerequisites

For the JVM examples, install a JDK 21 toolchain and use the included Gradle
9.9.4 wrapper from the repository root. The shell examples assume a POSIX shell.

Native builds also need [GraalVM Community 25.6.5.1](https://github.com/graalvm/graalvm-ce-builds/releases/tag/graal-25.6.5.1)
with Native Image and a system C toolchain. This version matches the Truffle
libraries in `gradle/libs.versions.toml`. See [verification](#verification)
for the full environment.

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
./relang-native/build/native/nativeCompile/relang examples/hello.re
```

### Compiler (`relangc`)

Compile ReLang programs to standalone native executables:

```bash
# Build the compiler (requires native-image in PATH)
./gradlew :relang-compiler:run --args="$PWD/examples/hello.re -o $PWD/myprogram"

# Run the compiled program
./myprogram
./myprogram --state-out hello.json  # Record completion at a fresh path
```

## IDE Support

See the [VS Code extension](relang-vscode/README.md), [IntelliJ plugin](relang-intellij/README.md)
and [standalone language server](relang-lsp/README.md) for setup and supported editor features.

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
| `relang-docs/`, root and core READMEs, `SCRIPTING.md`, `CONTRIBUTING.md`, `LICENSE`, top-level Markdown and ReLang files in `examples/`, PNG and GIF files directly in `assets/` | `verifyDocs` runs examples and builds the Writerside site |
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
