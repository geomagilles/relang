# ReLang

A resumable programming language built on GraalVM Truffle with checkpoint-based execution state persistence.

## Overview

ReLang is an experimental programming language that can suspend execution at any point, serialize its complete state to disk, and resume later from exactly where it left off. This enables:

- **Long-running computations** that survive process restarts
- **Workflow orchestration** with durable execution
- **Debugging** with time-travel capabilities
- **Distributed computing** with state migration

## Quick Start

### Prerequisites

- JDK 21 for the Gradle compilation toolchain
- Gradle 9.9.4 (wrapper included)
- [GraalVM Community 25.6.5.1](https://github.com/graalvm/graalvm-ce-builds/releases/tag/graal-25.6.5.1) for native builds and the full test suite. Native Image must match the Truffle version in `gradle/libs.versions.toml`.

Set `JAVA_HOME` to the GraalVM JDK, then run the following in your shell.

```bash
export GRAALVM_HOME="$JAVA_HOME"
export PATH="$JAVA_HOME/bin:$PATH"
native-image --version
./gradlew test
```

### Run a Program

```bash
# Build the interpreter
./gradlew :relang-core:installDist

# Define a shortcut to its launcher for this shell session
relang() { ./relang-core/build/install/relang-core/bin/relang-core "$@"; }

# Create and run a ReLang program
cat > hello.re << 'EOF'
let greeting = "Hello, ReLang!";
greeting
EOF
relang hello.re

# Start the REPL
relang
```

### Checkpoint and Resume

These commands use the `relang` shortcut defined above. Running the launcher directly matters here:
`./gradlew run` reports a suspended program as a build failure instead of returning exit code 75.

```bash
# Create a test program with checkpoints
cat > test.re << 'EOF'
let x = 0;
while (x < 5) {
    x = x + 1;
    checkpoint;
}
x
EOF

# Run until first checkpoint (exits with code 75)
relang test.re --state-out state.json

# Resume and continue (exits 75 again at next checkpoint)
relang test.re --state-in state.json --state-out state.json

# Keep resuming until completion (exits with code 0 and prints "Result: 5")
until relang test.re --state-in state.json --state-out state.json; do
    [ $? -eq 75 ] || break
done
```

## Language Features

```
// Variables and arithmetic
let x = 42;
let y = x * 2 + 10;

// Functions
fn factorial(n: Int): Int {
    if (n < 2) {
        return 1;
    }
    return n * factorial(n - 1);
}

// Control flow
let result = 0;
if (x < 100) {
    result = factorial(5);
} else {
    result = 0;
}

// Loops
let sum = 0;
let i = 0;
while (i < 10) {
    sum = sum + i;
    i = i + 1;
}

// Checkpoints - suspend execution here
checkpoint;

// The last expression is the program result
sum
```

### Types

| Type | Description | Examples |
|------|-------------|----------|
| `Int` | 64-bit signed integer | `0`, `42`, `-1` |
| `Bool` | Boolean value | `true`, `false` |

### Operators

| Category | Operators |
|----------|-----------|
| Arithmetic | `+`, `-`, `*`, `/` |
| Comparison | `<`, `==` |

### Keywords

```
let  fn  if  else  while  return  checkpoint  true  false
```

## Project Structure

```
relang/
├── relang-core/        # Language implementation (Truffle Bytecode DSL, parser, runtime)
├── relang-lsp/         # Standalone LSP server launcher
├── relang-native/      # Native image build for `relang` interpreter
├── relang-compiler/    # Compiler (`relangc`) to produce native executables
├── relang-textmate/    # TextMate grammar for syntax highlighting
├── relang-vscode/      # VS Code extension
├── relang-intellij/    # IntelliJ plugin
└── relang-docs/        # Writerside documentation
```

## Building Native Executables

### Native Interpreter (`relang`)

Build a standalone native interpreter binary:

```bash
./gradlew :relang-native:nativeCompile

# Run directly
./relang-native/build/native/nativeCompile/relang program.re
```

### Compiler (`relangc`)

Compile ReLang programs to standalone native executables:

```bash
# Build the compiler (requires native-image in PATH)
./gradlew :relang-compiler:run --args="$PWD/program.re -o $PWD/myprogram"

# Run the compiled program
./myprogram
./myprogram --state-out state.json  # With checkpointing
```

## IDE Support

### VS Code

```bash
cd relang-vscode
npm install
npm run copy-grammar
code .
# Press F5 to launch Extension Development Host
```

### IntelliJ IDEA

```bash
./gradlew :relang-intellij:runIde
```

### LSP Server

```bash
./gradlew :relang-lsp:run
```

Both IDEs support:
- Syntax highlighting
- LSP integration (code completion, diagnostics)
- File type recognition

## Command-Line Reference

```
Usage: relang [options] [file.re]

Options:
  --state-in <file>     Load execution state before running
  --state-out <file>    Save state when checkpoint is hit
  --state-format <fmt>  State format: json (default) | protobuf
  --inspect             Enable Chrome DevTools debugger
  --inspect.port <n>    Inspector port (default 4711, use 0 for a free port)
  --help, -h            Show help

Exit codes:
  0   Program completed successfully
  1   Runtime or parse error
  75  Suspended at checkpoint (state saved)
```

ReLang uses one Truffle Bytecode DSL interpreter. See [debugging a program](relang-core/README.md#debugging-a-program)
and the [benchmarks](benchmarks/README.md) for startup, warmed execution, snapshot size
and restore latency. The [architecture decision](specs/v0.1/Plan/Governance/09-interpreter.md)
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

On a checkpoint or unresolved wait, the interpreter yields the current site and
saved slots. It records the callers, handle table and execution metadata in JSON
or Protobuf. The launcher exits with code 75. On resume, it validates the source,
build and saved state, then enters the innermost suspended function at its saved
site. Returning a value resumes the caller. Earlier operands are restored from
the snapshot. See [durable execution](relang-core/README.md#durable-execution).

## Development

### Build Commands

```bash
./gradlew build              # Build all modules
./gradlew test               # Run tests
./gradlew :relang-core:run   # Run launcher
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

## License

[Add your license here]

## Contributing

[Add contribution guidelines here]
