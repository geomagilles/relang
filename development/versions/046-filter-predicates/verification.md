# 046 — Verification

## 2027-01-01 — Starting point

On macOS arm64 with JDK 21, the installed CLI from 045 rejected
[immediate predicates](../../../conformance/collections/immediate-predicates/program.re)
at 3:18 with RL1001. Integrated base `46cab9356a8950da999062d15db88a804fbcaa4e`
includes [045](../045-immediate-map/verification.md). The changes since the
pinned specification leave the §5.2 traversal contract intact.

## Native qualification

UNVERIFIED through 055. On the reviewed combined candidate run
`./gradlew --continue verifyNative`. Include collections/immediate-predicates,
durability/suspended-predicates, diagnostics/serial-predicates and
diagnostics/existing-predicates in interpreter conformance. Run suspended-predicates in the compiled program suite.
Check [nested predicate recovery](../../../conformance/events/nested-predicates/program.re)
in shared library and managed runner replay. Compare operation identities,
the first match and the completed filter prefix with JVM execution.

## 2027-01-01 — Implementation and focused checks

Working changes on `46cab935`, macOS arm64, JDK 21. Shared trailing bodies
use the caller's slots and loop machinery. The checkpoint uses existing
list and integer locals. Reject a cursor outside the captured input, a
mismatched active item or a filter prefix that is not an ordered subsequence
of completed items. No new serialized tag, version or protocol. Immutable
append can copy a quadratic number of items when most inputs pass.

- The first core run caught two FunctionContractTest failures. Retained
  diagnostics for unreachable list predicates while ignoring their exits.
  Reran `./gradlew --continue :relang-core:test` with selectors for
  `*Predicate*`, `*ImmediateMap*`, SequentialRequestsTest, ConditionalRequestTest,
  StatementBoundaryTypingTest, ControlHeaderParsingTest, WaitSelectionTypeTest,
  LocatedDiagnosticTest, FunctionContractTest and OptionalExecutionTest.
  All 155 tests passed. The same run passed 5 `:relang-runner:test` cases
  matching `*Predicate*`, 63 LSP tests and 373 docs tests plus checkExamples.
- StepPredicateRecoveryTest delivered one event at a time. Nested requests
  visited 11, 12, 21, 22 and 23 with distinct operation IDs. PredicateRecoveryTest
  exercised pending notifications after a successful search in JSON and Protobuf.
- Installed CLI checks returned `2/3/2/true/false/8` for the four methods.
  RL2031 pointed to column 26 on each of lines 2–5 in serial-predicates.
  Existing-predicates produced no warning.
- Independent review reproduced a false warning for a nested search that
  could only visit the first handle. Account for literal decisive results
  and singleton input. All 27 SequentialRequestsTest and ConditionalRequestTest
  cases then passed, including controls that reach a second handle.
- Review also identified a missing compiled fixture registration. Added
  the six-resume direct wait and await case to the compiled suite.
  This registers future native checks without executing them.
- Independent rechecks covered semantics, parser, types, lowering, recovery,
  one-event traces, tooling, documentation and test discovery. Twelve
  additional diagnostic probes passed.

## Language Guide

[Searching a list](../../../relang-docs/topics/reference-lists.md#searching-a-list)
covers result types, duplicates, empty and optional receivers, non-Boolean
diagnostics, short-circuiting, nested suspension, ownership and serial requests.
[Functions](../../../relang-docs/topics/reference-functions.md) and
[loops](../../../relang-docs/topics/reference-loops.md) explain lexical exits.
The six new executable examples cover filtering, empty input, an invalid
predicate, nested restart, early return and a request that skips the last
input. IntelliJ checks lexical scopes and delimiters locally. Semantic
warnings use the language server.

## 2027-01-01 — Fast verification

On the integrated changes over `46cab935`, `./gradlew --continue verifyFast`
passed in 17m 53s, including 282 JVM conformance cases. Full verification,
packaged editors and Writerside remain pending review.

## 2027-01-01 — Review of 0a80f58e

[Claude review](https://github.com/geomagilles/relang/pull/132#pullrequestreview-6586579747)
identified two regressions. Both failed under
`./gradlew :relang-core:test --tests '*StepRestoreProfileTest' --tests '*ControlHeaderParsingTest'`.

- A one-bit integer profile rejected cursor 2 after the second reply.
  Classify predicate cursors as list metadata alongside ordinary cursors.
  Keep the range and consistency checks. Verify all four methods by
  validating and reloading the saved module at each of three replies.
- A field condition took its control block as a trailing lambda before an
  empty map literal. Restrict traversal names to built-ins. An independent
  recheck reproduced the same ambiguity on a field named `filter`. Preserve
  control blocks with top-level jumps before a separate empty object.
  Keep expression predicates with an empty control block on either line.
  The CLI returned 1 for the paired true and false field checks.

The expanded rerun with predicate, map, statement boundary and diagnostic
matrix tests passed 129 cases. Stopped the superseded fast run to include
the additional field-name correction.

A follow-up check reproduced two cases that a first-token check missed.
A call can precede the return, and a real predicate can start with a
declaration. Both CLI examples now return 1. The updated 130-test run
passed, including a next-line empty control block, nested returns,
`catch return`, explicit parameters and a literal list. Added a seventh
[guide example](../../../relang-docs/examples/lists/predicate-field.re)
showing explicit grouping for a field that shares a traversal name.
Independent recheck confirmed both examples. On these changes over
`0a80f58e`, `./gradlew --continue verifyFast` passed in 16m 6s, including
282 JVM conformance cases and the new documentation example.

## 2027-01-01 — Integrated checks on a5246055

After merging 084, ran `./gradlew --continue :relang-worker:test verifyExecutionGraph :relang-docs:test :relang-docs:checkExamples`.
All checks passed with 131 worker and 374 documentation tests. [Claude
confirmed both fixes](https://github.com/geomagilles/relang/pull/132#pullrequestreview-6586711871).
Use parentheses around a field condition sharing a traversal name when
a block without a top-level jump precedes an empty object. Unsupported
traversal names now fail during parsing.

The first `./gradlew --continue verifyAll` failed in `testVSCodeHost`.
The older record-fields fixture includes an `any` call. Its expected
token sequence omitted the new method highlighting. Independent review
confirmed the updated sequence. With this expectation corrected,
`./gradlew --continue testVSCodeHost` passed both development and installed
VSIX modes in 1m 46s. The host test and this record do not change fast
inputs. Full verification remains pending on the reviewed correction.

## 2027-01-01 — Standard verification

[Claude cleared](https://github.com/geomagilles/relang/pull/132#pullrequestreview-6586757022)
`444b5a232fa91ecacc1a0c4de6c4ffb030470bb3` against `22017e85`.
On macOS arm64 with JDK 21, Node 24 and Docker,
`./gradlew --continue verifyAll` passed in 4m 28s. Gradle executed 15 tasks
and reused 84 unchanged outputs. Only development records changed afterward.

- All 282 JVM conformance cases, 13 adapter checks and 73 Python tests passed.
  VS Code passed in development and installed VSIX modes, including the
  corrected call sequence. Dedicated TextMate checks passed.
- Inspected XML under each module's `build/test-results/test`. Unchanged
  inputs, artifacts and toolchain allowed reuse of 2,532 core, 926 runner,
  131 worker, 374 docs, 63 LSP, 19 compiler and 45 IntelliJ tests. No failures,
  errors or skips. Checked plugin archive integrity in
  `relang-intellij/build/distributions`.
- Writerside rebuilt `relang-docs/build/writerside/output/webHelpRL2-all.zip`.
  Verified the archive and rendered Lists topic. All 181 inspections passed
  without errors or warnings. The build checked all published examples.
- Optional Kotlin configuration and searchable options tasks skipped.
  TextMate and native default test tasks have no sources. Native execution
  remains [UNVERIFIED through 055](#native-qualification). No release check.
