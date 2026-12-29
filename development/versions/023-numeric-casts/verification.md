# 023 — Verification

## 2026-12-29 · Baseline and integration

On macOS arm64 with the 015 launcher at `0eafe29`, `42.0 as Int` and `42 as Int` failed with RL2022.
`1.5 as? Int` failed with RL1001. The existing `42 as Float` returned 42.0.
The first integrated run exposed an obsolete RL2022 expectation for an invalid return.
The checker now reports RL2001 at the Bool expression. All eleven cast-related CLI cases
passed after the fixture correction. Independent review also found ungrouped postfix
operations and inaccurate saved panic spans. Regression tests cover grouping, aliases,
interpolation, comments and optional operator prefixes.

`./gradlew --continue verifyFast` passed in 5m51s on the 023 working tree over `985d600`,
Java 21 with GraalVM 25 on PATH. The non-development input digest was
`27a8252db217de34f24dd974453572ddc1157c3313767f11068f93a59946e07e` before and after.
Core 1810, runner 517, docs 105 and LSP 49 JUnit cases had zero failures, errors or skips.
All 168 JVM conformance cases, 13 adapter tests and 43 Python unit tests passed.
Full local verification, installed editor checks and native qualification remain pending.
