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
├── relang-worker/      # JVM step adapter and JDBC execution store
├── relang-runner/      # Action runner, managed file worker and CLI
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
./myprogram --state-out hello.json \
  --input '{"executionId":"hello-1","eventId":"start","timestamp":1000,"type":"Start"}'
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

### JVM worker boundary

The [worker adapter](relang-worker/README.md) accepts compiled modules and
typed step requests. Core evaluates one event. The host persists the response
and arranges external work. Keep database and broker dependencies outside
Core. The worker depends on [the runner](relang-runner/README.md#database-worker-providers)
for external action calls. Commit an attempt before invoking the provider
outside the database transaction. The runner also owns the managed file
journal and launcher.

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
Worker integration tests in `verifyFast` require a running Docker daemon
and access to `postgres:17`, `ghcr.io/pgmq/pg17-pgmq:v1.8.1`,
`apache/kafka:4.1.1` and `rabbitmq:4.2.3`. Kafka tests use client and
broker version 4.1.1. RabbitMQ tests use the Java AMQP client 5.25.0.
The PGMQ tests use PostgreSQL 17 with extension version 1.8.1.
SQLite tests use JDBC and local files. Run `./gradlew :relang-worker:test` for the worker suite alone.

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

PRs, labels and branch pushes (including `specs`) do not start CI. Automated
reviews run independently. Keep canonical specification changes in dedicated,
explicitly requested PRs. For development, apply the [local specification
guards](AGENTS.md#specification-protection) to every commit and the PR range.

Run these checks locally before pushing from the repository root with PyYAML
installed. Language increments also require local `verifyAll` before merge.

```bash
(
  set -e
  python3 -B .claude/skills/skill-audit/scripts/check.py
  python3 -B .claude/skills/roadmap-audit/scripts/check.py
  for suite in roadmap-audit skill-audit spec-diff pr-review-loop; do
    python3 -B -m unittest discover -s ".claude/skills/$suite/scripts"
  done
  python3 -B -m unittest discover -s .github/scripts
)
```

For an explicitly requested Ubuntu run, check the selected SHA against the candidate.
Select **Actions → CI → Run workflow** and choose the candidate branch to run
`verifyAll`. Enable **Include native verification** for `verifyRelease` once review
is clear and the candidate is ready to merge. Tags always run `verifyRelease`.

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
