# ReLang Core

The core language implementation for ReLang, built on GraalVM's Truffle framework.

## Overview

This module contains:

- **ANTLR Grammar** (`ReLang.g4`) - Language syntax definition
- **Truffle AST Nodes** - Executable node classes for all language constructs
- **Frontend** - Parses and type-checks source once for either interpreter
- **Bytecode DSL** - Experimental backend for a subset of ReLang
- **Runtime** - Context, function registry, and execution engine
- **Resumability** - Checkpoint/resume state management
- **Launcher** - CLI entry point with REPL and file execution

## Building

```bash
# Build the module
./gradlew :relang-core:build

# Generate ANTLR parser from grammar
./gradlew :relang-core:generateGrammarSource

# Generate Protobuf classes
./gradlew :relang-core:generateProto

# Run tests
./gradlew :relang-core:test
```

## Running

```bash
# Run a file
./gradlew :relang-core:run --args="path/to/program.re"

# Start REPL
./gradlew :relang-core:run

# Run with checkpointing
./gradlew :relang-core:run --args="program.re --state-out state.json"

# Resume from checkpoint
./gradlew :relang-core:run --args="program.re --state-in state.json"

# Enable debugger
./gradlew :relang-core:run --args="--inspect program.re"
```

### Debugging a program

The launcher prints a Chrome DevTools URL when you pass `--inspect`. Open the URL
to step through the source and inspect visible bindings. Use `--inspect.port 0`
to select a free local port. The default is 4711.

```sh
./gradlew :relang-core:installDist
JAVA_OPTS=-Dpolyglot.relang.Backend=bytecode \
  relang-core/build/install/relang-core/bin/relang-core --inspect --inspect.port 0 program.re
```

Omit `JAVA_OPTS` for the default AST. The native launcher accepts
`relang -Dpolyglot.relang.Backend=bytecode --inspect program.re`. The same
`-D` option selects bytecode when running an executable produced by `relangc`.
The debugger shows source-level bindings in the active lexical scope. Compiler
temporaries and shadowed names are hidden. You can attach on a subsequent
checkpoint resume, provided the backend, build and source are unchanged.

To verify a live DevTools session on the JVM and native launchers, run this
optional check from the repository root with Node.js 22.4+ and the matching
GraalVM. It connects over loopback, steps over a nested call and reads the
resulting local variable on each backend.

```sh
./gradlew :relang-core:installDist :relang-native:nativeCompile
node relang-core/src/test/js/inspect.mjs
```

## Event-driven execution

Use [StepProgram](src/main/java/com/relang/bytecode/StepProgram.java) to run checked bytecode under an external runner.
The normal CLI and polyglot backends keep their existing behavior. The step compiler adds
`dispatch(action, argument)` and the benchmark helper `bodySize(bytes)`.

```relang
let a = dispatch("load", 1);
let b = dispatch("load", 2);
let first = await a;
let second = await b;
first + second;
```

Compile once with `StepProgram.compile(source)` and save the returned `.rbc` bytes. Load them with
`var program = StepProgram.load(bytes)`. The JVM and [native library](../relang-native/README.md#shared-library)
both accept a serialized [StepRequest](src/main/proto/step.proto) and return a serialized `StepResponse`.
Java also accepts the generated messages directly.

Keep `StepState` separate from [version 1 worker snapshots](#durable-execution). A step resumes
against the original module digest. The worker checks the source, compiler build, backend and host
bindings. The two formats cannot be exchanged. Use the worker for `timer`, `request`, signal
reception and `and` or `or` on awaitables. The step compiler rejects these operations because
the host protocol only accepts action completions and explicit checkpoint resumes after startup.

```java
var start = program.step(StepRequest.newBuilder().setStart("job-1").setNowMillis(123).build());
var b = start.getCommands(1);
var early = program.step(StepRequest.newBuilder().setState(start.getState()).setNowMillis(456)
        .setCompletion(Completion.newBuilder().setOperationId(b.getOperationId())
                .setValue(LocalValue.newBuilder().setLongValue(20))).build());
```

Use the generated classes in `com.relang.proto.StepProtos` and `com.relang.proto.ResumableStateProtos.LocalValue`.
The [tests](src/test/java/com/relang/bytecode/StepProgramTest.java) show both reply orders.

| Input | New commands | Returned state |
|---|---|---|
| Start with a unique execution ID | A and B in source order | Waiting on A |
| B returns 20 | None | Waiting on A, with B saved |
| A returns 10 | None | Result 30 |

- Each step runs until an unresolved await, an explicit `checkpoint` or completion. Send `resume` for a checkpoint without an awaited ID. Supply the host clock in milliseconds for `now()` and handle creation.
- A dispatch creates its command immediately. A step can return commands alongside a final result. `pending()` dispatches the action `pending` with a unit argument. `resolved(value)` stays local.
- Arguments, replies and terminal results use [LocalValue](src/main/proto/resumable_state.proto). Use products or records for structured data and `failure_message` for an action failure. These values must contain no awaitable references.
- Persist the entire `StepState` and enqueue new commands in one transaction, for example with an outbox. Serialize updates per execution or retry a failed compare-and-set against the latest state. Run workers only after commit. Use operation IDs as idempotency keys.
- Retrying an identical request reproduces its commands. An identical completion for a retained handle has no effect, a conflicting completion is rejected, and a terminal execution stays closed. Completed handles that are unreachable from saved frames are pruned. The host must deduplicate late events for pruned IDs, which the core rejects as unknown.
- Use trusted state and matching module bytes. The module ID is the SHA-256 digest of the compiled bytes. The module includes source text for diagnostic locations and loads without parsing. Retain the immutable bytes when deploying new versions.

## Architecture

### Package Structure

```
com.relang/
├── ReLang.java              # Truffle language registration
├── ReLangContext.java       # Per-context state (function registry, resume state)
├── ReLangLauncher.java      # CLI entry point
├── ReLangTruffleParser.java # ANTLR to Truffle AST converter
├── nodes/
│   ├── ReLangNode.java      # Abstract base node
│   ├── ReLangRootNode.java  # Function entry point
│   ├── ReLangBlockNode.java # Statement sequence
│   ├── ReLangIfNode.java    # If/else control flow
│   ├── ReLangWhileNode.java # While loop
│   ├── ReLangReturnNode.java
│   ├── ReLangCheckpointNode.java
│   ├── ReLangInvokeNode.java
│   ├── ReLangReadLocalVarNode.java
│   ├── ReLangWriteLocalVarNode.java
│   ├── ReLangReadArgumentNode.java
│   ├── AddNode.java, SubNode.java, MulNode.java, DivNode.java
│   ├── LessThanNode.java, EqualsNode.java
│   ├── ResumableState.java  # Serializable execution state
│   ├── SuspendedResult.java # Wrapper returned on checkpoint
│   └── ReLangSuspendException.java
└── proto/
    └── ResumableStateProtos.java  # Generated Protobuf classes
```

### Truffle Integration

ReLang registers with Truffle using annotations:

```java
@TruffleLanguage.Registration(
    id = "relang",
    name = "ReLang",
    defaultMimeType = "application/x-relang"
)
public final class ReLang extends TruffleLanguage<ReLangContext> {
    // ...
}
```

### Node Execution

Each AST node implements `executeGeneric(VirtualFrame frame)`:

```java
public class AddNode extends ReLangNode {
    @Child private ReLangNode left;
    @Child private ReLangNode right;

    @Override
    public Object executeGeneric(VirtualFrame frame) {
        long l = (long) left.executeGeneric(frame);
        long r = (long) right.executeGeneric(frame);
        return l + r;
    }
}
```

### Resumability Implementation

When `checkpoint;` is executed:

1. `ReLangCheckpointNode` throws `ReLangSuspendException`
2. `ReLangBlockNode` catches it, adds current statement index to path
3. `ReLangRootNode` catches it, captures local variables
4. Exception bubbles up, collecting state from each frame
5. Launcher receives `SuspendedResult`, serializes to file

On resume:

1. Launcher loads state from file, injects via polyglot bindings
2. `ReLangRootNode` pops frame state, restores local variables
3. `ReLangBlockNode` reads path index, skips to saved position
4. Execution continues normally

### Durable execution

The [version 1 snapshot](../specs/v0.1/Plan/Governance/08-snapshot-v1.md) supports
JSON and [Protobuf](src/main/proto/resumable_state.proto). Both carry the same header,
continuation, typed values, operation history, signals and terminal result. Use the same
source, compiler build, backend and host binding version across restarts. Earlier snapshots
require the original build.

Use a new local file for each execution. Resume with the same input and output path to
commit further progress. The CLI returns 75 at a manual checkpoint or pending wait.
Using only `--state-in` leaves the file unchanged. Avoid copying an execution to
several writable paths, since the revision check applies to one file.

```sh
relang program.re --state-format protobuf --state-out run.pb
relang program.re --state-format protobuf --state-in run.pb --state-out run.pb
```

[DurableWorker](src/main/java/com/relang/nodes/DurableWorker.java) owns the durable
protocol. It commits handle creation, status observations and terminal results. The
host supplies the provider, timer ticks and signals. This example starts a fresh execution
and delivers a controlled response.

```java
var source = Source.create("relang", "let h = request(\"quote\", 21, 1, 5s); await h;");
var store = new CheckpointStore(Path.of("quote.pb"), "protobuf");
var worker = new DurableWorker(store, source, "ast");
var waiting = worker.run(null);
var id = waiting.state().getAwaitedHandleId();
worker.dispatch(id, request -> (long) request.argument() * 2);
var done = worker.run(worker.load());
System.out.println(done.state().terminalResult()); // 42
```

For external providers, pass an explicit binding version, clock and event hook to
the full constructor. Reopen with `worker.load()` after a crash. Check the operation
history before dispatch. If the reply was lost, `confirm` records a verified receipt.
Only `invalidate` with evidence of no previous effect and a provider fence against
delayed sends can permit another attempt. The worker preserves an already committed
race winner during reconciliation. Check `cancellationRequested()` on pending
siblings before scheduling external work. A late response can still be recorded.
Use `signal` with a stable delivery ID and a
record matching its `signal` declaration. Use `fireTimers()` to advance due timers.

[Recovery tests](src/test/java/com/relang/nodes/DurableWorkerTest.java) show both
storage formats, failure propagation, signal deduplication and interrupted traversals.
Direct polyglot evaluation exposes caller-managed snapshots. Use the worker when
effects require atomic persistence.

## Grammar

The full grammar is in [ReLang.g4](src/main/antlr/com/relang/parser/ReLang.g4).

```antlr
program     : function* statement* EOF ;

function    : 'fn' IDENTIFIER '(' params? ')' block ;

statement   : assignment
            | ifStmt
            | whileStmt
            | returnStmt
            | 'checkpoint' ';'
            | expr ';'
            ;

expr        : expr ('*'|'/') expr
            | expr ('+'|'-') expr
            | expr ('<'|'==') expr
            | IDENTIFIER '(' args? ')'
            | IDENTIFIER
            | NUMBER
            | 'true' | 'false'
            | '(' expr ')'
            ;
```

## Dependencies

| Dependency | Purpose |
|------------|---------|
| GraalVM Truffle API | Language implementation framework |
| GraalVM Polyglot | Host integration |
| ANTLR 4 | Parser generator |
| Gson | JSON serialization |
| Protobuf | Binary serialization |
| JUnit 6 | Testing |

## Testing

```bash
# Run all tests
./gradlew :relang-core:test

# Run specific test class
./gradlew :relang-core:test --tests "com.relang.ReLangTest"

# Run specific test method
./gradlew :relang-core:test --tests "com.relang.ReLangTest.testArithmetic"
```

### Experimental Bytecode DSL backend

The AST interpreter remains the default. Select bytecode for a whole polyglot context
with the `relang.Backend` option. Both backends use the same ANTLR parser, type checker
and diagnostic renderer.

```java
try (var context = Context.newBuilder("relang").option("relang.Backend", "bytecode").build()) {
    var result = context.eval("relang", """
            fn scale(x: Int, by: Int = 2): Int = x * by;
            scale(x: await resolved(20)) + await resolved(2);
            """);
    System.out.println(result.asLong()); // 42
}
```

The bytecode backend supports both function forms, named and default arguments, lexical
scope, loops, lazy boolean operators, string interpolation, records, products, pattern
matching and builtins. Both `await` and manual `checkpoint` statements can suspend inside
nested calls. Backend selection applies to the whole program.

For a pending wait, use the existing host protocol with polyglot bindings enabled.
[BytecodeBackendTest](src/test/java/com/relang/bytecode/BytecodeBackendTest.java) shows how
to persist a `SuspendedResult`, resolve the awaited handle with a Java `long`, then pass
the result back through `resumeState` in a fresh context. An unresolved handle leaves the
checkpoint pending. A manual checkpoint resumes without a handle. Use the same backend,
source and compiler build throughout the execution. The [parity tests](src/test/java/com/relang/bytecode/BackendParityTest.java)
also show how to restore a string result and keep records and products across waits.

For the native interpreter, pass the polyglot option before the file name on every run.

```bash
relang -Dpolyglot.relang.Backend=bytecode program.re --state-format protobuf --state-out state.pb
```

```bash
# Run the same interpreter suites with each backend
./gradlew :relang-core:test :relang-core:bytecodeTest
./gradlew :relang-native:test :relang-native:bytecodeTest

# Also test the standalone runner, including mixed JVM and native restarts
./gradlew :relang-core:nativeBytecodeTest
```

For Native Image tests, use the [matching GraalVM JDK](../README.md#prerequisites).
The native runner is a separate test executable in `build/native/bytecodePoc/`.

The [lowering pass](src/main/java/com/relang/bytecode/BytecodeLowering.java) turns checked
expressions into typed operations in evaluation order. For each resumable call, `await`
and checkpoint, the [compiler](src/main/java/com/relang/bytecode/BytecodeCompiler.java)
pairs a yield with a restore label using a module-wide site ID. A heap stack holds caller continuations. The
yield saves in-scope variables, earlier operands, arguments and loop counters. The matching
branch restores those slots and consumes the resume value as the result of the suspended
expression. A fresh process can enter that branch directly, even inside a loop or conditional.
The compiler emits a balanced tree of branches for validated resume IDs and loop
headers. Calls run directly when the compiler proves the entire call chain is
synchronous within 32 levels. Recursive calls, waits and commit barriers keep
their resume points. The debugger uses Truffle source tags independently of
the durable IDs. See the [benchmark guide](../benchmarks/README.md) to compare
both backends.

The [test runner](src/test/java/com/relang/bytecode/DurableContinuationTest.java) compares
live continuations with a new process for each resume. The native task tests both native-only
execution and alternating JVM and native processes sharing a Protobuf checkpoint.
The test-only function `effect(x)` logs and returns its input. Tests compare the append-only
log at every suspension and at completion. Try changing the source snippets in that test.

The [checkpoint adapter](src/main/java/com/relang/bytecode/BytecodeProgram.java) uses the
versioned Protobuf schema. Each frame stores a layout marker and a resume ID in its execution
path. The current layout (`[-2, site]`) stores named slots and rejects earlier experimental
snapshots (including `[-1, site]`) and AST paths before executing a restored frame.
The [crash harness](src/test/java/com/relang/nodes/GoldenRecoveryTest.java) also
restarts the managed worker at each commit, dispatch and acknowledgement boundary.
A real provider must support reconciliation for uncertain external outcomes.

### Test Files

Sample programs are in `src/test/resources/samples/`:
- `factorial.re` - Recursive factorial
- `fibonacci.re` - Fibonacci sequence
- `checkpoint_loop.re` - Checkpoint in a loop

## LSP Server

LSP is provided by the dedicated `relang-lsp` module:

```bash
./gradlew :relang-lsp:run --args="--port 8123"
```

Features:
- Syntax error diagnostics
- Code completion
- Hover documentation
- Go-to-definition

## Extending

### Adding a New Node

1. Create node class extending `ReLangNode`:
   ```java
   public class MyNode extends ReLangNode {
       @Child private ReLangNode operand;

       @Override
       public Object executeGeneric(VirtualFrame frame) {
           // Implementation
       }
   }
   ```

2. Update `ReLangTruffleParser` to create the node from ANTLR

3. If needed, update `ReLang.g4` and regenerate parser

### Adding a New Runtime Type

To add a new runtime type (e.g. `Regex`) that works with the LSP hover, debugger, and polyglot interop:

1. **Create the type class** implementing `TruffleObject` with `@ExportLibrary(InteropLibrary.class)`:
   ```java
   @ExportLibrary(InteropLibrary.class)
   public final class ReLangRegex implements TruffleObject {
       // ... fields and methods ...

       @ExportMessage boolean hasMetaObject() { return true; }
       @ExportMessage Object getMetaObject() { return ReLangMetaType.REGEX; }
       @ExportMessage Object toDisplayString(boolean allowSideEffects) { return toString(); }
   }
   ```

2. **Register the meta type** in `ReLangMetaType.java`:
   ```java
   public static final ReLangMetaType REGEX = new ReLangMetaType("Regex");
   ```
   Also add a case to `isMetaInstance()`.

3. **If the type maps to a Java primitive** (like `Long` → `Int`), add a case in `ReLang.getLanguageView()`:
   ```java
   if (value instanceof MyJavaPrimitive) return new ReLangLanguageView(value, ReLangMetaType.MY_TYPE);
   ```

4. **Update serialization** — make the type `Serializable` and add it to `StateValueCodec` and to `LocalValue` in `resumable_state.proto`. Otherwise `checkpoint` and `await` fail when a variable holds a value of this type. Cover it in `ReLangStateValueTest`.

Without steps 1-2, hovering over a value of the new type in VS Code / IntelliJ will show no type information.

### GraalVM 25 API Notes

- **`Node.setSourceSection()` was removed** in GraalVM 25. Source sections are stored in a `@CompilationFinal` field on `ReLangNode` and returned via an overridden `getSourceSection()`. See `ReLangNode.assignSourceSection()`.
- **`TruffleLanguage.findLocalScopes()` was removed**. Variable scope for the debugger/LSP is provided by Truffle's default `NodeLibrary` which reads slot names from the `FrameDescriptor` automatically — no custom implementation needed as long as frame slots are named (which our parser does via `ParseContext.getSlot()`).
