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
