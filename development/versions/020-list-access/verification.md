# 020 — Verification

## 2026-12-30 · Baseline

At 3066b4f, the JVM parser rejected `[10,20][-1]` and list append (RL1002)
and optional indexing (RL1001). It accepted `[1,]` and unconstrained `[]`.
The original TextMate grammar split `?[` into two tokens.

## 2026-12-30 · Focused integration

macOS arm64, Gradle on JDK 21, GraalVM 25.6.5.1. Development builds on
3066b4f with the 020 working diff. These are intermediate checks.

- `./gradlew --continue :relang-runner:installDist :relang-core:test --tests '*ListAccess*' :relang-runner:test --tests '*.WorkerPanicTest' :relang-lsp:test :relang-intellij:test testVSCodeHost` passed in 1m34s.
- `./gradlew --continue :relang-runner:installDist :relang-docs:checkExamples :relang-runner:test --tests '*.GoldenRecoveryTest.restoresTheUpperBound*' --tests '*.DurableContinuationTest.restoresListSelectors*'` passed in 16s. The fresh worker
  reopens after a missing lower bound and a suspended upper bound. The four-wait
  CLI case returned 0/7/30. The module case returned Ada/Lin.
- The initial CLI probe accepted an unconstrained empty list. After the first
  context check it produced RL2001 at the literal. Both assigned-empty-list
  and traversal-item-provenance still passed unchanged.
- Local review reproduced falsely accepted bounds sites on a type and on
  literals after declarations. Validate parsed operators, including nested
  interpolations in imported modules. Reject a two-unit LIST_BOUNDS span
  even without source. `./gradlew --continue pythonTest` passed 44 tests.
- Open slice bounds with an ungrouped default and unused empty product
  components were initially accepted. The first ListAccessSyntaxTest run
  also reported the closing bracket instead of the trailing comma.
  The worker suite passed with a typed reply and a single terminal panic
  after reopening JSON and protobuf stores.

Full checks, hosted review and final evidence are pending. Native qualification
is grouped in [025](../025-transfer-boundary/plan.md).

## 2026-12-30 · Integrated review candidate

Base 3066b4f, 969 inputs, SHA-256 `fb954371ec2991bef981962e7ccb0f917be5e4ac16044724d29326024d81f86f`.
Hash sorted tracked and nonignored untracked paths outside development and specs
using path bytes, NUL and the binary SHA-256 of contents or link target.
The digest matched before and after the second run.

- `./gradlew --continue :relang-runner:test --tests '*.WorkerPanicTest'`
  passed in 18s. Process termination before and after the checkpoint write
  preserved one LIST_BOUNDS outcome under JSON and protobuf. Replaying a receipt
  kept the same identity and emitted no new speculative request.
- The first `./gradlew --continue verifyFast` failed in ListAccessTypeTest
  on a reassigned empty list. The checker was compiled before the final
  projection fix. After rebuilding, the CLI accepted the typed component
  and still rejected an untyped sibling. Grouping and skipped-branch probes
  now fail at the intended sites. Parser tests check the comma itself.
- The second `./gradlew --continue verifyFast` passed in 7m16s with 205 JVM
  cases, 13 adapter checks, 44 Python tests, 1,973 core, 536 runner and
  119 documentation tests. No JUnit skips or failures in these suites.
  Independent reviews cleared the corrected cases. Full verification and
  hosted review follow. No native run.

## 2026-12-30 · PR #83

On 634c09f the CLI reproduced RL2001 for a typed optional list with an empty
default and for mixed empty and populated returns. It also suggested a list
for an unknown record method and an extra argument on a timer handle.
The first fix passed targeted tests but local review found two more cases.
An intervening none return suppressed context, and an unreachable list
could override an explicit element type. Both were reproduced and fixed.

- 971 inputs using the same digest method, `acc7f39fd2f52bdfd9656782145b94de3e2ca2a5a40c323de859e936a5ac1f80`.
- `./gradlew --continue :relang-runner:installDist :relang-core:test --tests 'com.relang.types.*' --tests '*ListAccess*' :relang-docs:checkExamples :relang-lsp:test` passed in 15s on the corrected tree.
  447 core, 120 documentation and 58 LSP tests passed without skips.
- The CLI returned empty lists for optional returns and for both annotated
  dead-branch cases. The new collections/list-context case returns 4/5/6/7.
  The record diagnostic is now RL2010 at rename and the handle diagnostic
  RL2003 at isResolved. Independent review cleared the corrections.
  Full verification remains pending on the reviewed candidate.

## 2026-12-30 · PR #83 mixed returns and nested lists

On 2a21fc2 the CLI rejected all six review examples for inferred returns
with propagated Failure, a fallible list, an unrelated String, ordered
products, nested branches and nested literals. The loop diagnostic also
rejected a populated row next to an empty row.

The checker now takes element context from matching positions. The negative
loop fixture uses two empty rows with no such context. The new executable
case combines nested access, an inferred product, a fallible function and
the formerly rejected loop. It returned 2/3/4/6. Nine JVM CLI cases passed.
Local review also reproduced an invalid rejection when reading a product
from a list whose rows supplied different element positions.

The corrected projection accepts appending true and rejects 1 at the
argument for the Boolean component. Independent review cleared this fix.
`./gradlew --continue :relang-runner:installDist :relang-core:test --tests 'com.relang.types.*' --tests '*ListAccess*' :relang-docs:checkExamples :relang-lsp:test` passed in 16s on 973 inputs,
SHA-256 `14e07cc5cca6111bd65b8fee0bba7944e094b2ac29bc40a4e97745bc87c474e0`.
450 core, 120 documentation and 58 LSP tests passed without skips.
All nine targeted cases passed again. Full verification follows review.

## 2026-12-30 · PR #83 inferred and declared contexts

At 9a2cb7a the JVM CLI accepted four unannotated mixed list programs
and rejected three valid empty returns involving optional rows, multiple
populated alternatives and an unrelated dynamic result. Reproduced all seven.
Inferred destinations can now contextualize empty literals without declaring
their own element union. An incompatible destination reached through an
unselected branch no longer clears a pending element error.

Local review distinguished an independently known append parameter, which
accepts a matching inline mixed literal, from feeding a bad literal back
through its own inferred receiver. The latter was reproduced via an alias.
The shared diagnostic fixture asserts RL2001 and the exact message and span
on the incompatible String. It no longer refers to a nonexistent declaration.

`./gradlew --continue :relang-runner:installDist :relang-core:test --tests 'com.relang.types.*' --tests '*ListAccess*' :relang-docs:checkExamples :relang-lsp:test` passed in 12s on 975 inputs,
SHA-256 `617fe0cc06c50ed6bf4a88d42e19febf27b0e71333f175bbe101226bc423f3b0`.
452 core, 122 documentation and 58 LSP tests passed without skips.
Ten targeted JVM cases passed. The CLI rejected both incompatible aliases
and the circular append. An independent append contract still accepted
the mixed argument. The checker conservatively withholds that context
while a mixed literal in the receiver source is unresolved. Independent
review cleared the corrections. Full verification follows hosted review.

## 2026-12-30 · Full verification

Reviewed revision `3a1038168bb95cfea3e5ac90417fd661216b0b9c`, macOS arm64,
JDK 21, GraalVM 25 on PATH. The preceding 975-input digest matched before and
after verification. Both hosted reviews cleared the implementation. All six
threads were resolved. The closing commit changes development records only.

- `./gradlew --continue verifyAll` passed in 8m13s. Gradle executed 35 tasks
  and reused 58. Both unpacked and installed VS Code hosts exited 0.
  IntelliJ packaging, TextMate, examples and Writerside passed despite the
  XDG_RUNTIME_DIR warning. Gradle skipped the conditional Kotlin configuration
  check and searchable-options tasks.
- The six build/test-results/test suites reported 1,981 core, 536 runner,
  18 compiler, 58 LSP, 24 IntelliJ and 122 documentation tests. No JUnit
  failures or skips. All 208 JVM conformance cases, 13 adapter checks, 44 Python
  unit tests, both structure audits and 22 audit and workflow tests passed.
- Native qualification remains scheduled for 025 by maintainer request.
  No native run, release, migration or automatic hosted CI was attempted.
  The low-precedence await change remains in 027.

## 2026-12-30 · Decision status

Review of 5053a42 found conditional wording in RFC 010 after the JVM
recovery checks had passed. The amendment and both indexes now record
acceptance. This records-only correction keeps the verified inputs unchanged.
Native qualification remains scheduled for 025.

Review of 2a14d82 identified stale future wording in the target coverage
rows for §§5.1 and 10.1–10.2. Both now link the list selector, suspension
and syntax evidence above. Only documentation changed after 3a10381.
