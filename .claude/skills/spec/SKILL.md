---
name: spec
description: Draft a technical specification for a requested ReLang language feature.
---

# Spec Command

Create a detailed technical specification for a new feature in the ReLang programming language.

## Process

1. **Review documentation** to understand project standards:
    - `AGENTS.md` - Project overview and architecture
    - [Adding a language operation](../../../relang-core/README.md#adding-a-language-operation)
    - Grammar file at `relang-core/src/main/antlr/com/relang/parser/ReLang.g4`

2. Trace a similar operation from `ReLangTypeChecker` through `BytecodeLowering`,
   `BytecodePlan`, `BytecodeCompiler` and `DurableRoot`.

3. Identify suspension sites, live operands and how `BytecodeProgram` restores them.
   Review the corresponding polyglot and durable worker tests.

4. **Write specification to `/docs/specs/spec_[feature_name].md`** containing:
   ````markdown
   # Feature: [Name]

   ## Overview
   Brief description and purpose in the ReLang language context

   ## Language Integration

   ### Syntax
   - **Grammar addition**: ANTLR rule to add
   - **Example usage**:
   ```relang
   // Example code using the new feature
   ```

   ### Bytecode and resumability
   - Specify evaluation order, branches and source locations.
   - Identify operations that can suspend and the slots saved at each site.
   - Explain how execution continues without repeating earlier effects.

   ## Implementation Files
   - List grammar, type checker, lowering, compiler and runtime changes.
   - Identify tests for normal execution and checkpoint recovery.

   ## Type Handling
   - Input types expected
   - Output type produced
   - Type coercion rules if applicable

   ## Testing Checklist
   - [ ] Basic functionality tests
   - [ ] Edge case tests
   - [ ] Checkpoint/resume tests (if resumable)
   - [ ] Error handling tests
   - [ ] Integration with existing features

   ## Open Questions
   - [Only if genuinely ambiguous]
   ````

5. **Present the specification** to the user with:
    - Summary of the proposed solution
    - Key decisions made (and why)
    - Any questions (only if truly needed)
    - Ask: "Should I proceed with implementation?"

## Best Practice Defaults

**When in doubt:**

- Use existing bytecode operations where their semantics match.
- Keep grammar, static types and runtime behavior consistent.
- Include suspension inside operands and recovery in a fresh process.

**Only ask questions when:**

- Business logic is fundamentally ambiguous
- Multiple architectural approaches have significant tradeoffs
- The request conflicts with existing patterns
- The feature significantly changes the execution model
