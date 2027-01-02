# 047 — Verification

## 2027-01-01 — Starting point

On macOS arm64 with JDK 21, the CLI from [046](../046-filter-predicates/verification.md)
rejected [reduce](../../../conformance/collections/fold-sort/program.re) at
2:26 with RL1002. Base `0a55b210411d596bb86f627fc356e907fb25e16a`.
The changes since the pinned specification retain §5.2. Use the current
safe indexing spelling for the §4.3 examples.

## 2027-01-02 — Focused verification

On the working tree above `0a55b210` with the same environment,
`./gradlew --continue :relang-core:test --tests '*FoldSort*' --tests '*ExecutionSemanticsTest' --tests '*SequentialRequestsTest' --tests '*ImmediatePredicate*' --tests '*ImmediateMap*' --tests '*ControlHeaderParsingTest' --tests '*ModuleLinkerTest' :relang-runner:installDist :relang-runner:test --tests '*FoldSort*' :relang-docs:checkExamples :relang-docs:test :relang-lsp:test`
passed 137 core, two runner, 382 documentation and 63 LSP tests.
The [Lists guide](../../../relang-docs/topics/reference-lists.md#reducing-a-list)
and [sorting section](../../../relang-docs/topics/reference-lists.md#sorting-a-copy)
include eight new checked examples. The CLI returned 124 for collections/fold-sort.
The serial and existing handle cases each returned 42. Only the former
warned at 2:24 and 3:26.

- S5 covers a restored accumulator and saved keys, including singleton
  suspension, equal keys on sorted data, early return, panic and malformed state.
  [Step replay](../../../conformance/events/fold-sort/program.re) takes six
  replies and produces 46. No new snapshot format or runtime tag is needed.
  Sorting uses the existing binary operator encoding and matching-build gate.
  Appending each key copies an immutable prefix and can take quadratic time.
- S8 halts a child process on the second key after two buffered audit
  requests. The same source restarts and commits the three ordered audits
  with the timer at the first wait. JSON and Protobuf each passed.
- Independent reviews covered semantics, lowering, recovery, diagnostics,
  integrations and test discovery. Fixed a terminating receiver with an
  unchecked seed, contextual empty sorts, nested handle origins and skipped
  optional bodies. The first fast run compiled production before the last
  chained absence fix and failed that new regression. After rebuilding,
  `./gradlew :relang-core:test --tests '*ConditionalRequestTest' --tests '*SequentialRequestsTest'` passed, including reassignment.

The repeated `./gradlew --continue verifyFast` passed 286 JVM conformance
cases and 4,058 JUnit tests with no skips. Claude review, packaged hosts,
Writerside and `verifyAll` remain open.

## Native qualification

UNVERIFIED through 049. The shortened range moves the pending 045 and 046 cases to 049 too. On the reviewed combined candidate run
`./gradlew --continue verifyNative`. Include collections/fold-sort,
durability/fold-sort and diagnostics/{serial,existing}-fold-sort in interpreter
conformance. Run durability/fold-sort as a compiled program. Replay
events/fold-sort in compiled and shared library step tests and managed and
external runners. Check six commands, stable ties and result 46.

## 2027-01-02 — Review and standard verification

[PR 134](https://github.com/geomagilles/relang/pull/134) integrated worker
085 and 086. The dashboard retains their separate qualification schedule.
The first three new accumulator tests failed against the earlier checker.
After `78eda120`, `FoldSortTypeTest` and `TypeAlgebraTest` passed 37 tests.
Inferred accumulators preserve dynamic seed checks and a missing seed
reports only RL2002. The ninth [example](../../../relang-docs/examples/lists/reduce-list.re)
returned true. The guide now explains all three signatures and empty seeds.
`./gradlew --continue verifyFast verifyExecutionGraph` passed.

The follow-up reproduced two invalid restorations of a hidden handle
source. After `e8e2c317` both fail with RL2001 and a literal empty reset
remains valid. The analysis conservatively treats a nonliteral replacement
as a possible fill. Independent rechecks and the CLI confirmed the fixes.
Adding `HandleSourceTypeTest` brought the focused run to 49 passing tests.
`verifyFast` passed again. After 086,
`./gradlew --continue :relang-worker:test verifyExecutionGraph :relang-docs:test :relang-docs:checkExamples` passed.

[Claude cleared all three findings](https://github.com/geomagilles/relang/pull/134#pullrequestreview-6587315321)
on `0b6867b088e8fff2e6522bd04c7dba72b756eb0d` against `4152d41f`.
On macOS arm64 with JDK 21, Node 24 and Docker,
`./gradlew --continue verifyAll` passed in 4m 39s with 45 tasks executed
and 54 unchanged outputs reused. Only development records changed afterward.

- 286 JVM conformance cases, 13 adapter checks and 73 Python tests passed.
  TextMate, development and installed VSIX sessions and packaged IntelliJ passed.
- Module XML in `build/test-results/test` confirms 4,167 tests with no errors,
  failures or skips. This includes 2,558 core, 933 runner, 165 worker, 383 docs,
  63 LSP, 19 compiler and 46 IntelliJ. Gradle reused matching suite inputs.
- Verified the IntelliJ distribution and Writerside
  `relang-docs/build/writerside/output/webHelpRL2-all.zip` archives and
  rendered Lists topic. All 181 inspections passed without warnings.
- Optional Kotlin configuration and searchable options tasks skipped.
  TextMate and native default tests have no sources. No release check.
  Native execution remains [UNVERIFIED through 049](#native-qualification).
