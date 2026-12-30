# 026 — Verification

See the [plan](plan.md) for required checks.

## 2026-12-30 · Focused checks in progress

Fresh main at a700508402c11a1c85e2f95a0015fa9b30837121 with uncommitted
026 changes on Linux amd64. No native executable runs in this increment.
The user delegated RFC acceptance after independent and Claude reviews and
passing recovery tests. Native qualification follows the entire range.

- Two new negative tests against the original ReLangFailure and StateValueCodec
  classes reproduced acceptance of a string-only failure and an invalid
  HostError field. The initial combined Gradle attempts had missing toolchain
  discovery and concurrent generated file conflicts. Discard those results.
- Isolated JUnit runs on JDK 21 passed 94 cases across FailureSchemaTest,
  StepProtocolTest, StepDeadlineTest, StructuralEqualityTest, ExhaustiveMatchTest
  and ReLangStateValueTest. After adding direct edges the five schema cases
  passed again, including repeated operands through 35 levels and a cyclic
  reference rejection. The versioned executable schema requires a new
  integrated run.
- StepProgramTest passed 84 cases. The 714 type and primitive tests passed
  after correcting two outdated expectations. LSP passed 59 tests and
  TextMate passed both tokenizer and copy checks.
- `sh relang-python/check.sh unit` passed 51 tests, including the repeated
  race wire case. The online build obtained both missing GraalVM tools
  and installed the JVM runner. Full integration, recovery, reviews and
  RFC validation remain pending.

## 2026-12-30 · Integrated review corrections

Independent reviewers checked the specification and compiler, runtime and
diagnostics, recovery and host boundaries, editors and documentation, test
discovery and maintainability. Their follow-up reviews cleared the findings.

- Compare failure IDs across a whole value and against evidence retained
  between transitions. An incoming list cannot claim a pending sibling has
  failed. Verify the operation and digest even for a failure stored in a
  container. Check a new settlement for collisions before admitting it.
  Rejection leaves the previous checkpoint and journal intact.
- In a tied join retain the decisive direct child. Reject a substituted
  sibling cancellation even if the snapshot checksum has been recomputed.
  Bound graph traversal by sharing causal nodes. Reject a different child's
  panic ID, a non-string error reason, a forged action family or a hidden
  correction failure in a success-only reply.
- Update the runner example, scripting notes and failure tutorial. The
  matching Java oracle compiled and generated the queued JVM fixtures.
  The C host assertion now expects typed failure data. Native execution
  remains deferred.
- Isolated runs passed 65 aggregate, schema and recovery cases, 310 step
  and worker cases, 68 additional runner cases, then 94 step cases after
  the final admission change. Six worker cases checked origins and crash
  recovery before and after checkpoint writes in JSON and Protobuf.
  The Python unit suite passed 53 cases. Counts overlap across runs.
- The first online fast run was superseded by review fixes. A second run
  compiled StepProgram before the conflict fix but included its regression
  and failed that test. Restarted with the final code held steady.

## 2026-12-30 · Verification before publication

The combined JDK 21 run with `--parallel --max-workers=4 --continue verifyFast`
passed all 2,918 JUnit cases without skips (2,132 core, 587 runner, 140
documentation, 59 LSP), 232 JVM conformance cases, 13 adapter checks and
53 Python unit tests. The aggregate failed because parallel resolution of
the compiler classpath in verifyExecutionGraph lacked an exclusive lock.
The task passed on its own without parallelism. Repeat the standard gate
without the parallel option. Both structure audits passed, as did the
22 audit, specification protection and workflow tests.

`./gradlew --max-workers=4 --continue verifyFast` passed on the same
implementation in 8m42s with 10 tasks executed and 36 up to date. The
nonparallel run rechecked all 232 JVM cases and the dependency graph,
and reused the passing JUnit reports without skips. The PR example passed
ReLangTypeChecker. Full verification and final RFC acceptance remain open.

## 2026-12-30 · PR 95 review fixes on 9a6ab71

Reproduced the four review findings. A fenced timeout could lose to
a canceled receive. A retried failure could lose its original timestamp
between admission and checkpoint commit. Propagation widened concrete
failure variants. Comparing separately decoded wrappers around 35 shared
race levels timed out after five seconds.

The revised RFC records distinct failure orders. Independent follow-up
review also caught nested cancellation, swapped causes and public Python
value comparisons. Added regressions for both codecs, repeated joins,
success ties, conflicting receipts and shared evidence. Independent
re-review cleared the fixes.

On JDK 21, the focused Gradle run passed all 83 tests without skips in
45s. Ran :relang-core:test for CompositeFailureTest, DeterministicTableTest,
FailureSchemaTest and RuntimeFailureTypeTest plus :relang-runner:test for
RunnerSessionTest and DurableWorkerTest.oneSharedFiringDecidesBothBranchesInSourceOrder.
The command sh relang-python/check.sh unit passed all 54 tests. The
earlier verifyFast result covers the initial head. Full verification and
RFC acceptance await review of this revision. Native execution is deferred
until integration of the entire requested range.

## 2026-12-30 · Integration of 067

Integrated main at 67c5ef7 in 542b7c9. The protected tree was identical.
Preserved both LSP sessions with consecutive document versions and kept
067 complete on the dashboard. The explicit 026–036 request selects 026
independently of 068. On the integrated sources, JDK 21 Gradle passed
FunctionContractTest and RuntimeFailureTypeTest (40 tests) and the entire
:relang-lsp:test suite (59 tests) in 41s without skips. Independent review
confirmed both editor checks remained active.

## 2026-12-30 · Opaque replies after 93041dc

The second review found that a known variant beside an opaque reply
narrowed inferred returns too far. Reproduced RL3001 on a timeout in both
the direct return and match forms. The incomplete two-arm match also
passed incorrectly. Include Failure during inference whenever the reply
is opaque. Fully known alternatives retain their concrete types.

JDK 21 Gradle :relang-core:test with RuntimeFailureTypeTest,
CompositeFailureTest, FunctionContractTest and TypeAnnotationTest passed
83 tests without skips in 33s. Checked RL2028 and the identical timeout
object after in-memory, JSON and Protobuf resume. Independent language and
recovery reviews cleared this delta. Full verification remains pending.

## 2026-12-30 · Full verification and delegated acceptance

Tested 22d47d49ba202c975560c07d37e9c94a6d7f8d4c including main at
67c5ef72b577d69a260c20033c2dd75adaa4a7cc. Independent review cleared
the implementation. [Claude's review](https://github.com/geomagilles/relang/pull/95#pullrequestreview-6563102324)
confirmed all five findings fixed. GitHub confirmed every thread resolved.

On Linux amd64 with Temurin 21.0.13, Node 24.22.3, npm 11.19.1,
Docker 29.9.2 and Xvfb, the cloud full block ran
`xvfb-run -a ./gradlew --continue --no-build-cache --rerun-tasks verifyAll`.
It passed in 40m48s with 94 tasks executed. The local log is
`/workspace/relang-verification.da0YmAXJ/full.log`.

- XML reports showed 2,984 JUnit tests with no failures, errors or skips.
  Core passed 2,148, runner 588, compiler 19, docs 141, LSP 59 and IntelliJ 29.
  All 233 JVM conformance cases, 13 adapter checks, 54 Python unit tests
  and the dependency graph passed. Both structure audits and the 22 workflow,
  audit and protection tests passed before publication.
- FailureRecoveryTest checked fresh processes, report correlation and
  redaction, pending siblings and refusal of missing nested source evidence.
  DurableWorkerTest checked refusal of incompatible builds, legacy layouts and future
  versions before dispatch and recovery around checkpoint writes. StepProgramTest
  exercised one-event dispatch and retained identities. DeterministicTableTest
  checked rewritten decisions, duplicate failure orders and successful race ties
  in both worker formats. RunnerSessionTest checked retry after admission.
- TextMate tokenization and copying passed. The unpacked and installed VSIX
  runs both exited successfully after the intentional closed-port startup.
  The IntelliJ host ran against the unpacked plugin ZIP in
  `relang-intellij/build/distributions`. Its ZIP integrity check passed.
  Gradle skipped the conditional Kotlin configuration error task and three
  searchable-options tasks. No required host or packaging test was skipped.
- Writerside passed 181 inspections with no errors or warnings. The rendered
  `relang-docs/build/writerside/output/webHelpRL2-all.zip` contains the
  failure documentation. Example checks passed.

Accepted [RFC 014](../../decisions/014-runtime-failures.md) and the
[010 amendment](../../decisions/010-panic-record.md#absent-optionals-in-026)
under the maintainer's delegation after the independent reviews, Claude review
and passing recovery and refusal tests. Contracts 08 and 10 require separate
maintainer updates. Child and compensation production remain future work.
Native execution including the installed wheel and external consumer is deferred
by request until all eleven merges. No release qualification was requested.
