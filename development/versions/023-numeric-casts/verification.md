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

## 2026-12-29 · Final candidate

Tested `d3d11d7e05570a0cd4e5e8f4955ed59de9b76b5f` on macOS arm64 with Java 21,
GraalVM Community 25.6.5.1 and the same aggregate digest above for 865 files.
Hash the sorted paths, each followed by a NUL and the SHA-256 digest bytes of the
file contents or symlink text. Exclude development and specs. No input changed.
The only review correction synchronized both coverage tables and the inventory.

- `./gradlew --continue verifyAll` passed in 2m56s, including 50 up-to-date tasks.
  JUnit totals were 1810 core, 517 runner, 18 compiler, 49 LSP, 19 IntelliJ and 105 docs.
  Passed 168 JVM cases, 13 adapter checks, 43 Python unit tests, VS Code packaging
  and host checks, IntelliJ and the Writerside build. Gradle skipped the conditional
  Kotlin configuration diagnostic and three searchable-options tasks. No JUnit skips.
- After [review and Ubuntu CI](https://github.com/geomagilles/relang/pull/77) cleared,
  `./gradlew --continue --parallel --max-workers=4 :relang-native:runnerTest verifyNative`
  passed in 11m18s (36 tasks up to date). All 168 native cases and 78 installed Python
  tests passed. Native JUnit covered 15 compiled, 22 interpreter and 15 runner cases
  with no failures, errors or skips. Both compiler paths, CheckReference, the managed
  C client and recovery checks passed. The CLI and standalone checks cover selected
  cases. No release, older build or other native OS was qualified.
- NumericCastTest covers binary64 extremes, dynamic inputs, terminal spans and single
  evaluation. GoldenRecoveryTest retains rounded and exact values across process loss.
  WorkerPanicTest and WorkerQuotaTest reopen JSON and protobuf stores, distinguishing
  terminal panic from a blocked optional conversion. The installed SDK reads the new
  code and reopens the same terminal outcome under [010](../../decisions/010-panic-record.md#numeric-casts-in-023).
- Both structure audits, 26 Python script tests, specification fingerprint, history and
  range checks passed. Subsequent development records alone do not change these inputs.
