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
