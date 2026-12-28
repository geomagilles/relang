# AGENTS.md

When working on `relang-docs/` from the repository root, also read [its instructions](relang-docs/AGENTS.md).

## Shared skills

Codex (`$name`) and Claude Code (`/name`) share the same skills. Edit them once in `.claude/skills/`.
Both here and in `relang-docs/`, `.agents/skills` links to the corresponding `.claude/skills` directory.
When working from the root, see [doc-writer](relang-docs/.claude/skills/doc-writer/SKILL.md) for documentation
and [relang-designer](relang-docs/.claude/skills/relang-designer/SKILL.md) for language design.

Use `$compliance` for a read-only audit and `$baseline` to repair the current language.
Use `$roadmap` to sequence features, `$feature-plan` to plan one and `$feature` to implement one.
Use `$deliver next` or `$deliver <ID>` for one planned increment through independent review,
full verification, commit, push and a pull request. Wait for human review, address feedback
from all reviewers and repeat until the discussion is clear. Stop before merging.
Use `$roadmap-audit` to review the sequence, `$roadmap-audit full` for independent reviews and
`$roadmap-audit fix` to repair planning records and record the audit under `development/audits/`.
Use `$conformance`, `$durability`, `$runner`, `$native` and `$tooling` for focused work.
Use `$verify full` for standard repository verification and `$native` for native builds on request.
Use `$release` to check release readiness, including mandatory native verification.
Use `$skill-audit` to review the skills themselves.
Use `$dev-status` for current progress and `$spec-diff` for target changes. Both are read-only.
Interpret `$status` in chat as shorthand for `$dev-status`. The registered command in Claude Code
is `/dev-status` to avoid shadowing its built-in `/status`.

Cloud execution is optional. Run the same skills in the current session by default.
Honor an explicit environment request and stop on a mismatch before selecting work or writing files.
For the [private ReLang environment](.claude/skills/cloud/SKILL.md), use `$cloud status` for
read-only inspection, `$cloud setup` to create or repair it, `$cloud check` to probe prerequisites
and `$cloud verify` to run `$verify full` there. None of these starts an increment.

## Specification protection

Treat the entire `specs/` tree as strictly read-only in every development workflow, including
planning, baseline, verification, releases, Git operations, scripts and delegated work.
Never create, edit, move, delete, format, stage, restore or change permissions there, including
through symlinks. Keep the conformance CSV unchanged. A skill invocation alone
never authorizes specification edits. Keep proposals and discrepancy reports outside this tree.

Before any work that can write files, capture the specification fingerprint from the repository root
with `python3 .claude/skills/spec-diff/scripts/spec_state.py`. Rerun it with `--expect <fingerprint>`
before committing and at completion. Inspect tools for unintended writes first. Run uncertain generators in an isolated
copy outside the worktree. Preserve pre-existing and concurrent edits. On a mismatch, investigate
and report it without reverting anyone's work. Exclude specification changes from development commits.
Before pushing and at completion verify each new commit and the PR range independently.
Run `python3 -B .claude/skills/spec-diff/scripts/spec_history.py <base>` against the fetched target.
Ordinary commits must match their parent under `specs/`. For a merge already in history, compare
its specification tree with the unique merge base of that commit and the target.
This historical check never authorizes a merge that writes to the protected checkout or index.
Report a conflict that requires such writes as a blocker for the maintainer.
Run `git diff --exit-code <base>...HEAD -- specs/` using the actual target branch. Stop on any
unexpected specification change. The fingerprint alone cannot establish a clean branch history.

Maintainers own canonical updates in a separate, explicitly requested specification PR. This includes
implementation references in contracts 08 and 10. ADR 09 lives in development/decisions/. For changes to persisted formats,
runtime tags or compatibility contracts, follow the [RFC workflow](development/decisions/README.md).
Keep implementation documentation current and flag any pending canonical update in the development PR.

## Development records

Start at [development/README.md](development/README.md). Only [development/ROADMAP.md](development/ROADMAP.md)
owns increment order, dependencies and status. IDs are stable and independent of release tags.
Keep the dashboard synchronized. Increment 000 is reserved for an explicitly requested baseline.
Never start it as a side effect of another skill.

For each planned increment use `development/versions/NNN-slug/` with `README.md` for scope and pinned
specification commit, `plan.md` for work and blockers, and `verification.md` for dated results.
Preserve historical evidence and track implementation decisions under `development/decisions/`.
Keep read-only queries and audits free of record updates.

## Definition of Done

Apply this checklist to every language increment, including changes made without a skill.
Preserve previously supported behavior unless the approved change explicitly replaces it.
Keep planned v0.1 behavior separate from current guarantees.

- [ ] Record syntax, semantics, examples, failure cases and acceptance criteria. Identify any compatibility or migration impact.
- [ ] Implement grammar, parsing, name resolution, typing, bytecode lowering and emission, execution and diagnostics with accurate source locations.
- [ ] Add positive, negative, boundary and regression tests. Run shared conformance cases across applicable execution modes.
- [ ] Verify evaluation order and state across suspension, serialization and fresh-process restoration.
      Test snapshot compatibility according to the supported format policy.
- [ ] Exercise the JVM step API and worker with deterministic effects. Deliver one event per engine transition and check commands,
      correlation, failures and restart behavior.
- [ ] Verify diagnostics and language intelligence over LSP, TextMate tokenization, and the packaged VS Code and
      IntelliJ integrations in their hosts.
- [ ] Update user documentation, examples and affected READMEs. Run the examples and build the documentation.
- [ ] Update `development/LANGUAGE.md` and both tables in `development/COMPLIANCE.md` with evidence.
      Keep current functionality distinct from target coverage. Preserve all specification files and index entries.
- [ ] Pass full repository verification on the resulting revision, including regression and packaging checks.
      Report commands, outcomes, skips and remaining limitations.
- [ ] Record the tested revision and results in the increment directory. On verified completion update
      `development/CHANGELOG.md`, `development/ROADMAP.md` and `development/README.md` together.

Explain each inapplicable item. Missing components, unavailable prerequisites, skipped tests and placeholder
tasks leave required checks open. Mark the increment complete only when all applicable checks pass.
For a scoped fix, audit or plan, report the actual scope verified without claiming full feature completion.

Native builds and host verification run on request via `$native`. Include them when qualifying
native behavior and record that evidence separately by revision. Compare the native interpreter,
standalone programs, shared library and runner against JVM behavior. Before publishing a release,
require `verifyRelease` to pass on the release revision.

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
| `relang-native`   | Native interpreter and step library                                    | [README](relang-native/README.md)   |
| `experiments/native-runtime` | Reference runner for local commands and individual replies | [README](experiments/native-runtime/README.md) |
| `conformance` | Shared source programs and observable expectations | [README](conformance/README.md) |
| `relang-compiler` | Compiler (`relangc`) producing standalone native executables           | [README](relang-compiler/README.md) |
| `relang-textmate` | Shared TextMate grammar for syntax highlighting                        | [README](relang-textmate/README.md) |
| `relang-vscode`   | VS Code extension (syntax, LSP client)                                 | [README](relang-vscode/README.md)   |
| `relang-intellij` | IntelliJ plugin (TextMate, delimiter checks and folding)                | [README](relang-intellij/README.md) |
| `relang-docs`     | Writerside documentation                                               | [README](relang-docs/README.md)     |
| `specs`           | Relang 0.1 specifications                                              | [README](specs/v0.1/README.md)     |
| `development`     | Implementation status, plans and verification history                  | [README](development/README.md)    |

## Build Commands

See [verification prerequisites](README.md#verification). Standard verification runs
`npm ci` in `relang-vscode`. Full verification includes Docker and editor hosts.

```bash
# Check JVM execution, documentation examples, language server, grammar and extension
./gradlew verifyFast

# Check all standard Definition of Done suites
./gradlew --continue verifyAll

# Check native execution and recovery on demand with GraalVM
./gradlew --continue verifyNative

# Check the release candidate with GraalVM and editor hosts
./gradlew --continue verifyRelease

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
