---
name: spec
description: Draft a technical specification for a requested ReLang language feature.
---

# Spec Command

Create a detailed technical specification for a new feature in the ReLang programming language.

Read `specs/README.md`, the target version's canonical specification and relevant design decisions.
Separate approved behavior from proposals. Define observable semantics before implementation choices.
Include acceptance cases with source, inputs, expected values or diagnostic ranges, evaluation order,
and any command, event and restart traces needed by the shared conformance suite.

## Process

1. **Review documentation** to understand project standards:
    - `AGENTS.md` - Project overview and architecture
    - [Adding a language operation](../../../relang-core/README.md#adding-a-language-operation)
    - Grammar file at `relang-core/src/main/antlr/com/relang/parser/ReLang.g4`

2. Trace a similar operation from `ReLangTypeChecker` through `BytecodeLowering`,
   `BytecodePlan`, `BytecodeCompiler` and `DurableRoot`.

3. Identify suspension sites, live operands and how `BytecodeProgram` restores them.
   Review the corresponding polyglot and durable worker tests.

4. **Draft the proposal** in chat by default. Keep `specs/` strictly read-only, including historical
   proposals, tickets and governance records. For a requested saved proposal use a new file under
   `development/decisions/` labeled Proposed. Apply the root specification protection checks.
   Follow [the snapshot RFC workflow](../../../development/decisions/README.md) for persisted state changes.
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
    - Stop at the specification unless implementation was requested.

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
