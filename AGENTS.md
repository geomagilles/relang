# AGENTS.md

When working on `relang-docs/` from the repository root, also read [its instructions](relang-docs/AGENTS.md).

## Shared skills

Codex (`$name`) and Claude Code (`/name`) share the same skills. Edit them once in `.claude/skills/`.
Both here and in `relang-docs/`, `.agents/skills` links to the corresponding `.claude/skills` directory.
When working from the root, see [doc-writer](relang-docs/.claude/skills/doc-writer/SKILL.md) for documentation
and [relang-designer](relang-docs/.claude/skills/relang-designer/SKILL.md) for language design.

Use `$dev-status` (chat alias `$status`) for progress, `$spec-diff` for target changes and
`$compliance` for a read-only audit. Use `$roadmap`, `$feature-plan` and `$feature` to sequence,
plan and implement increments. Use `$deliver` for end-to-end delivery. After opening or updating
a PR, follow its [review loop](.claude/skills/deliver/SKILL.md#follow-the-pr-through-review).
Stop before merging.

Use the current session by default. Honor an explicit environment request and stop
on a mismatch before selecting work or writing files. See [cloud](.claude/skills/cloud/SKILL.md)
for the private ReLang environment.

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
During pre-release development, target the current language. Update repository examples and tests
in place. Skip legacy support, migration guides and cross-version testing unless explicitly requested
or required by the active contract (pinned specification, accepted decisions and current
increment acceptance criteria). Preserve current-build recovery and safe rejection of invalid state.
Keep planned v0.1 behavior separate from current guarantees.

- [ ] Record syntax, semantics, examples, failure cases and acceptance criteria. Describe the intended behavior change.
- [ ] Implement grammar, parsing, name resolution, typing, bytecode lowering and emission, execution and diagnostics with accurate source locations.
- [ ] Add positive, negative, boundary and regression tests. Run shared conformance cases across applicable execution modes.
- [ ] Verify evaluation order and state across suspension, serialization and fresh-process restoration.
      Test snapshot compatibility according to the supported format policy.
- [ ] Exercise the JVM step API and worker with deterministic effects. Deliver one event per engine transition and check commands,
      correlation, failures and restart behavior.
- [ ] Verify diagnostics and language intelligence over LSP, TextMate tokenization, and the packaged VS Code and
      IntelliJ integrations in their hosts.
- [ ] For every user-visible change, update Writerside Reference in the same increment. Apply the
      [Language Guide criteria](relang-docs/AGENTS.md#language-guide) to language behavior and update
      affected host references, examples and READMEs. Follow the [mandatory example checks](.claude/skills/docs/references/relang-examples.md).
      Record chapter links and coverage alongside
      executable results and the Writerside build. Missing coverage keeps the increment open.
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

Use idiomatic Java 25. Prefer pattern matching, switch expressions, records for immutable data,
sealed hierarchies, text blocks and `var` when the type is clear.

## Project references

- [Modules](CONTRIBUTING.md#project-structure), [architecture](CONTRIBUTING.md#architecture) and
  [adding a language operation](relang-core/README.md#adding-a-language-operation)
- [Build and test commands](CONTRIBUTING.md#build-commands) and [verification prerequisites](CONTRIBUTING.md#verification)
- [Shared conformance cases](conformance/README.md) and [reference runner](experiments/native-runtime/README.md)

Test both uninterrupted execution and recovery after suspension, including partially evaluated operands.
