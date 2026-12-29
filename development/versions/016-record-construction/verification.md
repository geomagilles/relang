# 016 — Verification

## 2026-12-29 · Baseline

With the qualified 023 JVM launcher (merged as `2879775`), a named Pair call failed
with RL2004, the field default in `type P { x: Int, y: Int = 2, z: Int? }`
failed with RL1001 and `P { x: 1 }` still constructed a record.

## 2026-12-29 · Review candidate

On macOS arm64 with Java 21 and GraalVM 25 on PATH, `./gradlew --continue verifyFast`
passed in 6m02s. Over `2879775`, the 885 files outside development and specs had the
same SHA-256 aggregate before and after the run
(`1ec43fc31033fb89880b96b9f51eb4b2ceae1eb90ffeff15371d962d3f62394b`).
Hash sorted repository-relative paths, a NUL and each file's SHA-256 bytes, using
link text for symlinks. Count tracked and non-ignored files.
Core 1825, runner 520, LSP 53 and docs 107 passed without JUnit skips. All 175 JVM
cases, 13 adapter checks and 43 Python unit tests passed.

The first focused runs exposed misplaced script type declarations, a stale brace
fixture and an incorrect expected column. The missing-field location in interpolation
used the wrong input stream. After reproducing the truncated underline, tests now
cover the entire name after an emoji. The 20 IntelliJ tests passed after using
the existing equal-width surrogate workaround for the IDEA 2024.3 token test.
`testVSCodeHost` passed in installed and unpacked modes with the original emoji.
RL2011 already had no brace scan on this base. Tests verify no guessed insertion
and reparse RL2023 labels for the same signature and result.

Full verification, installed hosts on the final candidate and native qualification remain pending.
