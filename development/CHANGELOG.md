# Implementation changelog

## Unreleased

### 2026-12-27 — 001 Minute literals and digit separators

- Write `1m` for `1min` or `1_0m` for ten minutes. All duration units accept
  single underscores between digits. Overflow still reports RL2021.
- Separate a number from a following identifier with a newline or semicolon
  when upgrading scripts such as `let m = 7; 1m`. Keep the matching build for
  existing executions. See [migration and host checks](versions/001-duration-minutes/verification.md).

### 2026-12-27 — 000 Functional baseline

- Accept the minimum signed Int, report RL2021 for overflowing integer and duration literals,
  and preserve large Float values in interpolated strings.
- Repair compiler distribution and exact source embedding. Keep the compiler's sibling
  dependencies together. Retain the matching runtime for existing worker snapshots.
  The snapshot schema and step ABI are unchanged.
- Add a local reference runner that delivers one correlated reply at a time. Exercise shared
  cases on JVM and native launchers and test recovery across processes.
- Correct language server diagnostics and fixes, TextMate scopes, VS Code lifecycle and
  IntelliJ editing. Test the packaged integrations and execute the documentation examples.
- Add `verifyFast` and `verifyAll` to Gradle and CI. See the [plan](versions/000-baseline/plan.md),
  [verification](versions/000-baseline/verification.md) and [coverage limits](COMPLIANCE.md).
