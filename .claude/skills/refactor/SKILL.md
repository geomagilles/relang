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

1. **Critical**: Preserve semantics and flag unrelated defects separately
2. **Performance**: Optimize hot paths, reduce allocations in execute methods
3. **Structure**: Extract classes, organize imports, follow Truffle conventions
4. **Readability**: Better names, add Javadoc comments, simplify logic

## ReLang-Specific Patterns:

### Bytecode and resumability

Follow [Adding a language operation](../../../relang-core/README.md#adding-a-language-operation).
Keep parsing and type checking separate from lowering. Preserve evaluation order, source sections,
live operands and resume sites when changing the plan or compiler. Check how `BytecodeProgram`
captures and restores each affected operation.

### State safety

Use the repository Java style. Retain the validation, defensive copies and serialization behavior
of `FrameState`. Preserve the distinction between `SuspendedResult` and its contained state.
Check real callers before changing nullability or collection mutability.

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

Add characterization tests for uncovered behavior. Split large edits into reviewable steps within scope.
Preserve existing uncommitted changes. Ask only when a consequential choice remains unresolved.

## Verification Checklist

- [ ] Compare affected conformance cases before and after the change, including diagnostics and effect order.
- [ ] For changes to evaluation or saved state, use `durability` to compare restart traces and supported old snapshots.

- [ ] No compilation errors: `./gradlew build`
- [ ] All tests pass: `./gradlew test`
- [ ] ANTLR grammar generates correctly: `./gradlew generateGrammarSource`
- [ ] No new warnings in build output
- [ ] Javadoc updated for changed public APIs
- [ ] Changes follow existing patterns in AGENTS.md

Report affected code paths, before and after evidence, tests run and remaining risks.
