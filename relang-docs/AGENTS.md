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

- `await` is explicit: `await e` or `await e!`
- No `checkpoint;` keyword in canonical surface syntax
- No language-level `retry` construct in core v0.1
- Timeout pattern uses coordination (`task or timer(d)`)
- `Failure` is the single failure contract

## Documentation Expectations

- Keep docs aligned with `specs/v0.1`
- Mark runtime-specific behavior as implementation-defined
- Preserve Diataxis structure in `topics/`
- Update `rl.tree` when adding/removing topics

## Build Command

```bash
./gradlew :relang-docs:build
```
