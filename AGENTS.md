# AGENTS.md

When working on `relang-docs/` from the repository root, also read [its instructions](relang-docs/AGENTS.md).

## Shared skills

Codex (`$name`) and Claude Code (`/name`) share the same skills. Edit them once in `.claude/skills/`.
Both here and in `relang-docs/`, `.agents/skills` links to the corresponding `.claude/skills` directory.
When working from the root, see [doc-writer](relang-docs/.claude/skills/doc-writer/SKILL.md) for documentation
and [relang-designer](relang-docs/.claude/skills/relang-designer/SKILL.md) for language design.

Use `$compliance` for a read-only audit and `$baseline` to repair the current language.
Use `$roadmap` to sequence features, `$feature-plan` to plan one and `$feature` to deliver one.
Use `$conformance`, `$durability`, `$runner`, `$native` and `$tooling` for focused work.
Use `$verify full` to check the whole repository. Use `$skill-audit` to review the skills themselves.

## Definition of Done

Apply this checklist to every language increment, including changes made without a skill.
Preserve previously supported behavior unless the approved change explicitly replaces it.
Keep planned v0.1 behavior separate from current guarantees.

- [ ] Record syntax, semantics, examples, failure cases and acceptance criteria. Identify any compatibility or migration impact.
- [ ] Implement grammar, parsing, name resolution, typing, bytecode lowering and emission, execution and diagnostics with accurate source locations.
- [ ] Add positive, negative, boundary and regression tests. Run shared conformance cases across applicable execution modes.
- [ ] Verify evaluation order and state across suspension, serialization and fresh-process restoration.
      Test snapshot compatibility according to the supported format policy.
- [ ] Exercise the native library through an external consumer, run the native interpreter and compile and run
      standalone programs. Compare observable behavior with the JVM.
- [ ] Exercise the runner with deterministic effects. Deliver one event per engine transition and check commands,
      correlation, failures and restart behavior.
- [ ] Verify diagnostics and language intelligence over LSP, TextMate tokenization, and the packaged VS Code and
      IntelliJ integrations in their hosts.
- [ ] Update user documentation, examples and affected READMEs. Run the examples and build the documentation.
- [ ] Update `development/language-inventory.md` and `development/compliance-matrix.md` with test references.
      If either is missing before baseline setup, report the evidence in the PR or task report and leave this
      item open. Keep `specs/v0.1/Plan/Governance/conformance-matrix-v0.1.csv` separate for specification
      requirements. Record progress in the roadmap when one exists.
- [ ] Pass full repository verification on the resulting revision, including regression and packaging checks.
      Report commands, outcomes, skips and remaining limitations.

Explain each inapplicable item. Missing components, unavailable prerequisites, skipped tests and placeholder
tasks leave required checks open. Mark the increment complete only when all applicable checks pass.
For a scoped fix, audit or plan, report the actual scope verified without claiming full feature completion.

## Language

Always work and write in English, regardless of what language the user communicates in.

## Java Style

Write idiomatic Java 25 code. Use modern features:

- **Pattern matching**: `if (obj instanceof String s)` instead of casting
- **Switch expressions**: `var result = switch (x) { case 1 -> "one"; ... };`
- **Records**: For immutable data carriers
- **Sealed classes**: For restricted hierarchies
- **Text blocks**: For multi-line strings with `"""`
- **`var`**: For local variables when type is obvious
- **Record patterns**: `if (obj instanceof Point(int x, int y))`
- **Pattern matching in switch**: `case Integer i when i > 0 ->`

Avoid:

- Explicit type declarations when `var` is clearer
- Traditional switch statements when expressions work
- Verbose instanceof + cast patterns

## Modules

| Module            | Description                                                            | README                              |
|-------------------|------------------------------------------------------------------------|-------------------------------------|
| `relang-core`     | Truffle language implementation (parser, bytecode, runtime, launcher) | [README](relang-core/README.md)     |
| `relang-lsp`      | Standalone LSP server launcher                                          | [README](relang-lsp/README.md)      |
| `relang-native`   | Native image build for `relang` interpreter                            | [README](relang-native/README.md)   |
| `relang-compiler` | Compiler (`relangc`) producing standalone native executables           | [README](relang-compiler/README.md) |
| `relang-textmate` | Shared TextMate grammar for syntax highlighting                        | [README](relang-textmate/README.md) |
| `relang-vscode`   | VS Code extension (syntax, LSP client)                                 | [README](relang-vscode/README.md)   |
| `relang-intellij` | IntelliJ plugin (syntax, LSP via LSP4IJ)                               | [README](relang-intellij/README.md) |
| `relang-docs`     | Writerside documentation                                               | [README](relang-docs/README.md)     |
| `specs`           | Relang 0.1 specifications                                              | [README](specs/v0.1/README.md)     |

## Build Commands

```bash
# Build the project
./gradlew build

# Run tests
./gradlew test

# Run a single test class
./gradlew test --tests "com.relang.ReLangTest"

# Run a single test method
./gradlew test --tests "com.relang.ReLangTest.testArithmetic"

# Generate ANTLR parser from grammar
./gradlew generateGrammarSource

# Build JAR
./gradlew jar

# Run the launcher
./gradlew run
```

## Architecture

ReLang runs on the Truffle Bytecode DSL. Start with
[Adding a language operation](relang-core/README.md#adding-a-language-operation).

- `ReLang` registers the language as `relang`. `ReLangContext` manages host bindings and the active session.
- `ReLangTruffleParser` parses the ANTLR grammar and maps source locations.
  `ReLangTypeChecker.parseAndCheck` produces a `CheckedSource`.
- `BytecodeLowering` turns checked expressions into a `BytecodePlan` with explicit evaluation order,
  local slots and suspension sites.
- `BytecodeCompiler` emits Truffle bytecode and resume points. `DurableRoot` defines the operations.
- `BytecodeProgram` drives calls and continuations. At suspension it saves each site's live slots
  and site ID in a `FrameState`. The resulting `ResumableState` includes the awaitable table.
- To resume, bind the `SuspendedResult` as `resumeState` and evaluate the same source.
  The driver validates the stack and restores the innermost frame first.

Test both uninterrupted execution and recovery after suspension, including partially evaluated operands.
