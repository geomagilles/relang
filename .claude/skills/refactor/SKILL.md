---
name: refactor
description: Refactor ReLang Java code while preserving Truffle conventions and resumable execution.
---

# Refactor Command

Use the optional scope supplied with the refactoring request.

## Objectives:

- Extract reusable components from duplicated code
- Simplify complex methods (>30 lines) into smaller, testable units
- Improve naming consistency for classes, methods, and variables
- Consolidate related functionality into cohesive classes
- Add Javadoc documentation when code is not self-explanatory
- Split large files into focused, single-responsibility classes

## Priority: Focus on these improvements IN ORDER:

1. **Critical**: Fix bugs, memory leaks, null pointer issues, security vulnerabilities
2. **Performance**: Optimize hot paths, reduce allocations in execute methods
3. **Structure**: Extract classes, organize imports, follow Truffle conventions
4. **Readability**: Better names, add Javadoc comments, simplify logic

## ReLang-Specific Patterns:

### Bytecode and resumability

Follow [Adding a language operation](../../../relang-core/README.md#adding-a-language-operation).
Keep parsing and type checking separate from lowering. Preserve evaluation order, source sections,
live operands and resume sites when changing the plan or compiler. Check how `BytecodeProgram`
captures and restores each affected operation.

## Modern Java 25 Style

When refactoring, use modern Java 25 features:

### Pattern Matching
```java
// PREFER - pattern matching for instanceof
if (result instanceof SuspendedResult suspended) {
    return suspended.addFrameState(captureFrameState(frame));
}

// AVOID - old-style cast
if (result instanceof SuspendedResult) {
    SuspendedResult suspended = (SuspendedResult) result;
    return suspended.addFrameState(captureFrameState(frame));
}
```

### Switch Expressions
```java
// PREFER - switch expression
var nodeType = switch (ctx) {
    case AddContext _ -> NodeType.ADD;
    case SubContext _ -> NodeType.SUB;
    case MulContext _ -> NodeType.MUL;
    default -> throw new IllegalArgumentException("Unknown context");
};

// AVOID - traditional switch statement
NodeType nodeType;
switch (ctx.getClass().getSimpleName()) {
    case "AddContext": nodeType = NodeType.ADD; break;
    // ...
}
```

### Records for Data
```java
// PREFER - records for immutable data
public record FrameState(Map<String, Object> locals, List<Integer> executionPath) {}

// AVOID - verbose class with boilerplate
public class FrameState {
    private final Map<String, Object> locals;
    private final List<Integer> executionPath;
    // constructor, getters, equals, hashCode, toString...
}
```

### Text Blocks
```java
// PREFER - text blocks for multi-line strings
String help = """
    Usage: relang [options] [file.re]

    Options:
      --state-in <file>   Load state
      --state-out <file>  Save state
    """;

// AVOID - concatenation
String help = "Usage: relang [options] [file.re]\n" +
    "\n" +
    "Options:\n" +
    "  --state-in <file>   Load state\n";
```

### Local Variable Type Inference
```java
// PREFER - var when type is obvious
var context = Context.newBuilder("relang").build();
var frames = new ArrayList<FrameState>();

// KEEP explicit types when helpful
ReLangType type = visit(ctx.left);  // Type clarifies intent
```

### Other Modern Features
- Use `List.of()`, `Map.of()`, `Set.of()` for immutable collections
- Use `Optional` instead of returning null
- Use `Stream` API for collection transformations
- Use `sealed` classes for restricted hierarchies

## Idiomatic Java for Truffle

When refactoring, apply these Java idioms for GraalVM Truffle:

### Null Safety
- Use `Objects.requireNonNull()` for constructor parameters
- Prefer `Optional<T>` for methods that may not return a value
- Avoid returning null from execute methods

### Truffle Bytecode DSL

- Define operations in `DurableRoot` with `@Operation` and `@Specialization`.
- Keep host I/O outside compiled guest roots.
- Exercise changes with both direct calls and suspended continuations.

### Anti-Patterns to Fix
| Anti-Pattern | Idiomatic Alternative |
|--------------|----------------------|
| `if (x == null)` everywhere | `Objects.requireNonNull()` in constructor |
| Long execute methods | Extract helper methods |
| Magic numbers | Named constants |
| Instanceof chains | Use Truffle specialization |
| Catching `Exception` | Catch specific exceptions |
| Public fields | Private fields with accessors if needed |
| Complex conditionals | Extract to well-named methods |

## Constraints

- Preserve all existing functionality
- Maintain backward compatibility for existing ReLang programs
- Follow existing code style guidelines (see AGENTS.md)
- Ensure all tests pass after refactoring
- Preserve checkpoint compatibility and the observable behavior of bytecode operations

## When Refactoring Cannot Proceed:

- No test coverage for critical paths → Suggest adding tests first
- Scope too large (>20 files) → Ask to narrow scope
- Conflicting changes in working directory → Suggest commit or stash
- Unknown scope → List available options and ask for clarification

## Verification Checklist

- [ ] Compare affected conformance cases before and after the change, including diagnostics and effect order.
- [ ] For changes to evaluation or saved state, use `durability` to compare restart traces and supported old snapshots.

- [ ] No compilation errors: `./gradlew build`
- [ ] All tests pass: `./gradlew test`
- [ ] ANTLR grammar generates correctly: `./gradlew generateGrammarSource`
- [ ] No new warnings in build output
- [ ] Javadoc updated for changed public APIs
- [ ] Changes follow existing patterns in AGENTS.md

## Output Format:

1. Start with: "Refactoring [scope]..."
2. Show analysis: "Found X issues: [list them]"
3. For complex changes (>5 files or >100 lines):
    - Create plan in `/docs/tmp/refactor-plan-[timestamp].md`
    - Ask for confirmation before proceeding
4. List changes with impact level:
    - Breaking: [change]
    - Major: [change]
    - Safe: [change]
5. End with: "Refactoring complete. [X] improvements made."

## Examples

### Example 1: Refactor by File

```bash
/refactor @relang-core/src/main/java/com/relang/bytecode/BytecodeLowering.java
```

Look for duplicated lowering logic and verify operand order across suspension.

### Example 2: Refactor Recent Changes

```bash
/refactor
```

**Analysis:**
- Git diff shows changes in 3 files
- New code duplicates existing pattern in bytecode operations
- Suggest extracting a shared helper
