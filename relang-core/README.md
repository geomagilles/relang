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

### State Serialization

Two formats supported:

**JSON** (human-readable):
```json
{
  "sourceHash": "a1b2c3...",
  "frames": [
    {
      "locals": {"x": 42, "flag": true},
      "executionPath": [1, 2]
    }
  ]
}
```

Integers, finite floats and booleans are plain JSON values. Other types are objects tagged with `__type`:
```json
{
  "delay": {"__type": "duration", "value": 300000},
  "user": {
    "__type": "record",
    "name": "User",
    "fields": {"age": 36, "email": {"__type": "none"}}
  }
}
```

**Protocol Buffers** (compact binary):
```protobuf
message ResumableStateProto {
  string source_hash = 1;
  repeated FrameStateProto frames = 2;
}
```

## Grammar

The language is defined in `src/main/antlr/ReLang.g4`:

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
            fn twice(x: Int): Int { return x * 2; }
            twice(await resolved(20)) + await resolved(2);
            """);
    System.out.println(result.asLong()); // 42
}
```

The subset includes block functions with positional arguments, recursion, local bindings,
integer addition, subtraction, multiplication and comparisons, conditionals, `while`, range
loops, `pending()`, `resolved(x)` and `await`. Unsupported code anywhere in a well-typed
source raises `RL2019` before execution. Use `ast` for other features such as named arguments,
expression-bodied functions and manual checkpoints.

For a pending wait, use the existing host protocol with polyglot bindings enabled.
[BytecodeBackendTest](src/test/java/com/relang/bytecode/BytecodeBackendTest.java) shows how
to persist a `SuspendedResult`, resolve the awaited handle with a Java `long`, then pass
the result back through `resumeState` in a fresh context. An unresolved handle leaves the
checkpoint pending. Use the same backend throughout the execution.

For the native interpreter, pass the polyglot option before the file name on every run.

```bash
relang -Dpolyglot.relang.Backend=bytecode program.re --state-format protobuf --state-out state.pb
```

```bash
# Run the language entry point and fresh-JVM recovery tests
./gradlew :relang-core:test --tests 'com.relang.bytecode.*'

# Exercise the native interpreter and the standalone runner, including mixed restarts
./gradlew :relang-native:test :relang-core:nativeBytecodeTest
```

For Native Image tests, use the [matching GraalVM JDK](../README.md#prerequisites).
The native runner is a separate test executable in `build/native/bytecodePoc/`.

The [lowering pass](src/main/java/com/relang/bytecode/BytecodeLowering.java) turns checked
expressions into typed operations in evaluation order. For each call and `await`, the
[compiler](src/main/java/com/relang/bytecode/BytecodeCompiler.java) pairs a conditional yield with a forward branch target
identified by the source token position. The yield saves in-scope variables, earlier operands,
arguments and loop counters. The matching branch restores those slots and consumes the resume
value as the result of the suspended expression. A fresh process can enter that branch directly,
even inside a loop or conditional. No Truffle instruction metadata is needed.

The [test runner](src/test/java/com/relang/bytecode/DurableContinuationTest.java) compares
live continuations with a new process for each resume. The native task tests both native-only
execution and alternating JVM and native processes sharing a Protobuf checkpoint.
The test-only function `effect(x)` logs and returns its input. Tests compare the append-only
log at every suspension and at completion. Try changing the source snippets in that test.

The [checkpoint adapter](src/main/java/com/relang/bytecode/BytecodeProgram.java) uses the
existing Protobuf schema. Each frame stores a layout marker and a resume ID in its execution
path. Use the same source and compiler build across restarts. The adapter rejects legacy
yield ordinals and AST paths before executing a restored frame.
The experiment covers completed checkpoints. A crash between an external effect and
checkpoint persistence can still cause replay.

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
