# AGENTS.md

Guidance for agents working in `relang-docs/`. Paths and build commands are relative to the repository root.

## Language

Always write in English.

## Source of Truth

Follow [the repository's specification protection rules](../AGENTS.md#specification-protection).
Keep all of `specs/` strictly read-only. Check [the implementation inventory](../development/LANGUAGE.md)
and [verification evidence](../development/COMPLIANCE.md) before describing a feature as available.
If a behavior lacks a row, cite current tests or run the example and record the result.
Missing rows mean unassessed. Limit support claims to the modes actually verified.
Distinguish target syntax from verified runtime behavior.

Use `specs/v0.1/` as canonical reference, especially:

- `relang-spec-v0.1-canonique.md`
- `relang-failures-proposal.md`

Do not treat historical drafts in `old/` as normative.

## v0.1 Key Rules

- Use `await e` to wait and `await e catch return` to propagate a failure. In `await e!`, `!` unwraps an optional handle first.
- No `checkpoint;` keyword in canonical surface syntax
- No language-level `retry` construct in core v0.1
- Timeout pattern uses coordination (`task or timer(d)`)
- `Failure` is the single failure contract

## Documentation Expectations

- Keep docs aligned with `specs/v0.1`
- Mark runtime-specific behavior as implementation-defined
- Preserve Diataxis structure in `topics/`
- Update `rl.tree` when adding/removing topics

## Executable examples

Follow the [mandatory ReLang example checks](../.claude/skills/docs/references/relang-examples.md).
Every ReLang program displayed in Writerside must come from a file in
[`examples/`](examples/). Use `.re` for scripts and `.relang` for modules.
Include the file with a Writerside `code-block` as described in the
[example conventions](README.md#check-the-examples). Keep output, expected
diagnostics and event traces in the source. Use a negative example only to
demonstrate a specific failure. Check all runnable forms and their displayed
results with `./gradlew :relang-docs:build`. Inline names and syntax fragments
in prose are fine. Keep complete programs out of Markdown fences.

## Language Guide

Writerside **Reference → [Language Guide](topics/reference-language-syntax.md)** is the
reader's manual for implemented ReLang. Follow the depth and progressive examples of
[Kotlin's language guide](https://kotlinlang.org/docs/null-safety.html) using ReLang semantics.
A reader should be able to learn a concept and predict a program's result from the chapter alone.

- Organize chapters by stable language concepts. Extend the nearest chapter and related sections.
  Give a distinct concept its own page, linked from the guide and nested under it in `rl.tree`.
  Keep the index short. Keep roadmap IDs, implementation history and proposed features out of the guide.
- Start with a concrete use and a small working program. Progress from the common form to
  variations. Explain syntax, types, inference, evaluation order, scope, results, defaults and
  interactions where applicable. Give operators their precedence and built-ins their signatures.
- Explain a boundary case and a common mistake with its consequence and correction. Show what
  happens on failure, suspension and restart when relevant. State which host supplies each effect.
  Include runnable examples with checked outcomes using the [example conventions](README.md#check-the-examples).
- Keep installation, CLI, SDK and protocol details in sibling Reference pages. Cross-link them
  from affected language chapters. A host-only increment still needs its user-facing reference.
  Tutorials, release notes, inventories, tests and module READMEs cannot substitute for Reference.

### Review each increment

Map each changed user-visible rule in the plan to a chapter and reader question. Check the
integrated guide against the implementation and acceptance cases. Follow the navigation from
Reference, check related pages for contradictions and verify example outputs. In `verification.md`
link the relevant sections, name the examples or tests and record the coverage review separately
from the build. Explain exclusions for internal changes. A passing build cannot establish completeness.

## Build Command

```bash
./gradlew :relang-docs:build
```
