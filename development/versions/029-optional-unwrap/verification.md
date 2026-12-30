# 029 — Verification

## 2026-12-30 — Implementation

Started on `4ed8bf15090dbd525851a817b10d60f1ef6bb22c` after the verified
merge of [028](../028-catch-return/verification.md). The pinned 3195b86
projection rules still apply. Later edits to handle inspection change
the spelling in an example without changing unwrap semantics.

Before the change the installed 028 JVM launcher evaluated `42!` to 42
and accepted `!` on a fallible nonoptional parameter. Existing bounds
and default tests also applied `!` to a nonoptional list and a statically
present branch. Their revised operands retain the intended optional type.
The first compile found a stale reference to the removed propagation
metadata in TypeAlgebraTest.

## Pending native qualification

UNVERIFIED until all eleven merges through 036. On the integrated revision
run `./gradlew --continue verifyNative` for optional handle grouping, optional
success after propagation, failure as data, panic location and restoration,
including the standalone compiler, shared library and host checks.

## Focused evidence

The JVM core and LSP suites passed after correcting the two test operands.
Seven focused JVM fixtures and 52 worker tests passed. StepProgramTest
keeps failure as data across a later command and checks the narrowed
early-return slot. GoldenRecoveryTest resumes success and failure after
a second wait. WorkerPanicTest interrupts the saved absence and checks
that no fallback runs. Runtime identity covers the changed interpreter
sources. The existing module identity check rejects an incompatible
build before instruction loading or effects. Keep older executions on
their original build under RFC 004. No persisted tag or layout changed.

The [optional guide](../../../relang-docs/topics/reference-optionals.md#unwrapping-an-optional)
and [grouping examples](../../../relang-docs/topics/reference-awaitables.md#grouping-a-wait)
distinguish optional handles from optional replies. See also
[absence](../../../relang-docs/topics/reference-failures.md#absence-in-a-fallible-result),
[precedence](../../../relang-docs/topics/reference-operators.md#waiting-and-handling-failure)
and [editor guidance](../../../relang-docs/topics/reference-editors.md#when-a-quick-fix-is-available).
The first documentation run rejected a dynamic handle assigned to a typed
parameter. The corrected example annotates the reply after waiting.
Both tokenizer tests passed. Two isolated grammar copies picked up a
changed source and matched the grammar and language configuration.

## Independent review

Five perspectives covered semantics, compiler and execution, recovery and
hosts, editors and guide, and test discovery. Review reproduced a missing
checked type in StepProgram.compile for
`fn only(x: Failure): Failure = (x catch return) catch return; 42`.
The checker now records the failure type even if execution never reaches
the outer return. The incompatible-build test now retains an absent
optional in the checkpoint and verifies refusal before dispatch with
both codecs. Independent rechecks cleared both changes in source.

The first fast run paired the new regression with the already compiled
pre-fix checker and reproduced the missing type. The expanded worker test
also revealed that its two saved locals required canonical Protobuf map
ordering to reach build validation. Switched the test writer to
SnapshotCodec.canonical and rechecked the change independently.
The rebuilt focused run passed all three cases with
`./gradlew --no-daemon --continue :relang-core:test --tests "*.StepProgramTest.lowersUnreachableOuterCatchReturn" :relang-runner:test --tests "*.DurableWorkerTest.rejectsLegacyFutureWrongBindingsAndDamagedStateBeforeDispatch"`.

## 2026-12-30 — Fast verification

On the integrated changes over 4ed8bf1, macOS arm64 with Java 25,
`./gradlew --no-daemon --continue verifyFast` passed in 10m 1s.
All 2,266 core, 620 worker, 59 LSP and 284 documentation tests passed
without skips. All 254 JVM conformance cases, 13 adapter checks, 54 Python
tests, tokenizer tests, client lint and compilation passed. Pending PR
review and full standard verification including both packaged editor
hosts and Writerside. Native execution remains deferred as above.

## 2026-12-30 — Guidance review

On top of d56d289, corrected both findings from [PR 101](https://github.com/geomagilles/relang/pull/101).
RL2006 now offers reply unwrapping only for optional successes and advises
an explicit annotation for unknown replies. The contributor and language
design instructions use `catch return` for propagation. Independent reviews
cleared the diagnostic, guide and tests. The focused TypeAlgebraTest and
`./gradlew --no-daemon --continue verifyFast` passed (9m 38s), including
all 255 JVM fixtures with separate timer and dynamic request advice.

## 2026-12-30 UTC — Full standard verification

Claude confirmed both fixes and reported no further findings on
`49918812104de57291b8f2a6ec13a2b92e911c1b`. With a clean checkout on
macOS arm64, GraalVM 25, JDK 21 for IntelliJ, Node 24, Python 3.13 and
Docker, `./gradlew --no-daemon --continue verifyAll` passed in 4m 41s.
Gradle reused matching fast results on identical inputs.

- Core 2,266, runner 620, compiler 19, LSP 59, documentation 284 and
  IntelliJ 32 passed without JUnit failures or skips. The packaged VSIX
  and IntelliJ checks passed. All 255 JVM fixtures, 13 adapter checks,
  54 Python tests, two tokenizer tests, client lint and compilation passed.
- Writerside passed 181 inspections with zero warnings and errors.
  Inspected the rendered optionals, awaitables and failures chapters in
  webHelpRL2-all.zip, including the typed dynamic reply.
- Gradle skipped the conditional Kotlin configuration error check and
  three searchable-options tasks. No required standard checks were
  skipped. Native execution remains [pending](#pending-native-qualification).
  The completion update changes only development records.
