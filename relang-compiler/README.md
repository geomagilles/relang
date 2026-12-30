# ReLang Compiler

Compiler that produces standalone native executables from ReLang source files.

## Overview

The `relangc` compiler takes a `.re` script or a `.relang` module and produces a self-contained native executable. The compiled binary:

- Runs without any external dependencies
- Supports checkpoint/resume with `--state-in/--state-out`
- Has fast startup (~10ms)
- Is ~27MB in size

## Prerequisites

Use [GraalVM Community 25.6.5.1 with Native Image](../CONTRIBUTING.md#prerequisites) to match the project's Truffle libraries.

## Building the Compiler

```bash
# Build the compiler module
./gradlew :relang-compiler:build

# Or build a native compiler binary
./gradlew :relang-compiler:nativeCompile
```

## Usage

### Using Gradle (JVM mode)

```bash
# Compile a ReLang program
./gradlew :relang-compiler:run --args="program.re -o myprogram"

# Compile with verbose output
./gradlew :relang-compiler:run --args="program.re -o myprogram-verbose -v"
```

### Using the installed compiler or launcher JAR

```bash
./gradlew :relang-compiler:installDist
./relang-compiler/build/install/relang-compiler/bin/relang-compiler program.re -o myprogram
# Equivalent invocation from the checkout
java -jar relang-compiler/build/libs/relang-compiler-*.jar program.re -o myprogram
```

Keep `build/lib/` alongside `build/libs/` when using the launcher JAR. Native Image requires
the original GraalVM module descriptors. To move the compiler, copy the complete installation
directory. The generated program runs independently of the compiler. Embedding preserves the
exact UTF-8 source, including line endings, for checkpoint identity.

### Using Native Compiler Binary

```bash
# After building native compiler
./relang-compiler/build/native/nativeCompile/relangc program.re -o myprogram
```

Run `./gradlew :relang-compiler:compiledProgramTest` for standalone execution and
recovery through the JVM compiler. The ordinary `:relang-compiler:test` task covers
compiler argument and source validation.

Keep the native launcher directory `build/native/nativeCompile/` together with its sibling
`build/native/lib/`. The launcher passes these dependencies to Native Image. Run
`./gradlew :relang-compiler:nativeCompilerTest` to build the native launcher, compile a
program with it and check the program’s result.

### Command-Line Options

```
Usage: relangc [options] <input.re | input.relang>

Options:
  -o, --output <file>   Output executable name (default: input name without its suffix)
  --root <dir>          Source root for modules (default: file parent)
  --step                Embed a checked step module for one event per invocation
  --entry <name>        Qualified function (default: <module>.main)
  -v, --verbose         Verbose output (shows build progress)
  -h, --help            Show help

Examples:
  relangc program.re                Compile to ./program
  relangc program.re -o myapp       Compile to ./myapp
  relangc -v program.re             Compile with verbose output
```

## Compiling a step program

Use `relangc --step conformance/events/queued/program.re -o ./orders-step`
to embed a compiled step module. Invoke `./orders-step --step request.rls3 > response.rls3`
for each event. Frame both protobuf messages with ASCII `RLS3` and a four-byte
big-endian payload length. Include the integer profile and live control projection
required by [ABI 3](../relang-native/README.md#shared-library). The [binary protocol](../relang-docs/topics/reference-cli.md#one-event-per-process)
returns a complete transition with exit code 0, including on suspension.
Worker state options apply only to ordinary builds.

[JSON record casts](../conformance/types/record-decoding/program.re) carry
the target declaration in the compiled operation. The [restart example](../conformance/durability/record-decoding/program.re)
decodes exact JSON numbers after a wait. Use the matching runtime build.

## Running Compiled Programs

The compiler resolves imports and re-exports from `--root`, which defaults to the
entry file's parent. It checks all reachable modules before invoking Native Image.
The executable embeds the selected entry and those source files. You can move
the binary to a different directory and run it without the source tree.
Pass `--args` with a positional JSON array.
Supply the same argument text each time you resume. See the [launcher reference](../relang-docs/topics/reference-cli.md).
Ordinary executables use the [managed runner](../relang-runner/README.md). Keep
`state.json`, `state.json.inbox` and `state.json.blobs` together. Resume with the same executable,
embedded source and bindings. The journal stays binary for either checkpoint format.
Use both state options to save progress or replay a pending event.

```bash
# Run the compiled program
./myprogram

# Run with checkpoint output
./myprogram --state-out state.json

# Resume from checkpoint
./myprogram --state-in state.json

# Combined (resume and save new checkpoint)
./myprogram --state-in state.json --state-out state.json

# Use protobuf format (more compact)
./myprogram --state-out state.pb --state-format protobuf

# Show help
./myprogram --help
```

### Exit Codes

| Code | Meaning |
|------|---------|
| `0` | Program completed successfully |
| `1` | Runtime or parse error |
| `75` | Execution suspended. Saving requires `--state-out`. |

## How It Works

The ordinary build proceeds in four stages.

1. **Parsing** - Validates the source syntax using the ReLang parser
2. **Embedding** - Creates a JAR with the source as a resource
3. **Compiling** - Invokes `native-image` with the runtime classpath
4. **Output** - Produces a standalone native executable

```
source.re
    │
    ▼
┌─────────────────┐
│ Syntax Check    │  ← Validates source compiles
└────────┬────────┘
         │
         ▼
┌─────────────────┐
│ Create JAR      │  ← Embeds source + EmbeddedRunner
└────────┬────────┘
         │
         ▼
┌─────────────────┐
│ native-image    │  ← GraalVM AOT compilation
└────────┬────────┘
         │
         ▼
    myprogram (native executable)
```

## Architecture

### Key Classes

| Class | Purpose |
|-------|---------|
| `ReLangCompiler` | Main compiler entry point, orchestrates build |
| `EmbeddedRunner` | Generic runner embedded in compiled executables |

### EmbeddedRunner

The `EmbeddedRunner` class loads the step module directly for a step build. For an ordinary build it follows these steps.

1. Loads the embedded source from resources
2. Creates a Truffle context
3. Verifies the checkpoint and its journal when given `--state-in`
4. Executes the program
5. Saves the store on suspension or completion when given `--state-out`

## Example

Save the following as `counter.relang` at the repository root.

[Source](../examples/guides/counter.relang)

```relang
// Module: counter.count [5]
fn count(limit: Int): Int {
    var x = 0
    while (x < limit) {
        x = x + 1
        await timer(0ms)
    }
    return x
}
// After 5 resumes: 5
```

Select `counter.count` at compile time. The compiler strips the source suffix
for the default output name. Both the default path and an explicit `-o` path
must be unused and have no `.re` or `.relang` suffix. The compiler refuses
existing files and links, including dangling links. To rebuild, choose a fresh
path or remove the old binary after checking it. Publication uses a hard link
on the destination filesystem to avoid overwriting a file created during compilation.

```bash
./gradlew :relang-compiler:run --args="--entry counter.count $PWD/counter.relang -o $PWD/counter"
```

Use a new state file. Each run delivers one due timer event. The first run pauses at 1. Four more runs pause at
2 through 5. The final resume prints `Result: 5` and exits with status 0.

```bash
./counter --args '[5]' --state-out state.json || test "$?" -eq 75
for n in 2 3 4 5; do
    ./counter --args '[5]' --state-in state.json --state-out state.json || test "$?" -eq 75
done
./counter --args '[5]' --state-in state.json
```

## Compiled Binary Characteristics

| Property | Value |
|----------|-------|
| Size | ~27 MB |
| Startup | <10ms |
| Dependencies | None (self-contained) |
| State support | Full (`--state-in/out`) |
| Platform | Build platform only |

## Troubleshooting

### Compilation Failures

**native-image not found:**
```
Compilation error: native-image not found. Please ensure GraalVM is installed...
```
Solution: Install GraalVM, set `GRAALVM_HOME`, or add `native-image` to PATH.

**Syntax error:**
```
error[RL1001]: Unexpected token ...
```
Correct the indicated location in the source file. Type errors use their own diagnostic codes, such as `RL2001` for an incompatible assignment.

**native-image build failed:**
```
Compilation error: native-image failed with exit code: 1
```
Solution: Run with `-v` for verbose output to see the native-image error.

### Runtime Issues

**Embedded source not found:**
```
Error loading embedded source: Embedded source not found
```
This indicates a build issue. Recompile the program.

**State file issues:**
```
Error loading state: State file not found: state.json
```
Check the checkpoint path and its matching sibling journal, such as `state.json.inbox`, alongside `state.json.blobs`.

## Limitations

- Cross-compilation is not supported (build on target platform)
- Compile time is ~20-30 seconds per program
- Each compiled binary includes the full ReLang runtime (~27MB)

## Development

### Building from Source

```bash
# Compile the compiler module
./gradlew :relang-compiler:compileJava

# Run tests
./gradlew :relang-compiler:test

# Build the launcher JAR and runtime dependencies
./gradlew :relang-compiler:jar
```

### Module Structure

```
relang-compiler/
├── build.gradle
├── README.md
└── src/main/java/com/relang/compiler/
    ├── ReLangCompiler.java    # Main compiler
    └── EmbeddedRunner.java    # Runtime for compiled programs
```
