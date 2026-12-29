# 014 — Verification

## 2026-12-29 · Initial reproduction

On the 013 launcher from `f651d49` (same runtime as merged `a63acfe`),
`relang-runner/build/install/relang-core/bin/relang-core gap.re` rejected
`1 /? 0;`, `1 +? 2;` and `-? 3;` with RL1001 at the question mark.
`Int.parse("42");` produced RL1002 at the opening parenthesis.
All four inputs should run. Implementation and verification remain open.

## 2026-12-29 · Integrated review candidate

Base `a63acfe` plus the 014 working tree on macOS arm64, JDK 21, Gradle wrapper.
Digest of 826 paths outside development and specs
`aa53451fa8d568ae9408063c8431060def104cde6dd0cc9ea2a656d3e1351d91`.

- Focused runs used `./gradlew --continue :relang-core:test --tests '*.Safe*Test' --tests '*.ExecutionSemanticsTest' :relang-runner:test --tests '*.SafeRecoveryTest'`. The original examples propagated Failure from an Int function. The corrected helpers return the awaited value directly. The named quota test now evaluates the admitted start before checking the blocker.
- Independent review found a rejected named parameter, incorrect precedence of field access, a misleading unary diagnostic and dynamic type errors hidden by absence. Tests reproduce each case. The checker and lowering now project both operand checks from the same signatures. The first fast build picked up the last regression after compiling the old engine. The isolated test failed on those classes and passed after recompilation.
- `./gradlew --continue verifyFast` passed on the digest above. JUnit ran 1,714 core, 508 runner, 48 LSP and 81 documentation tests with no failures or skips. All 159 JVM cases, 13 adapter checks, 40 Python tests, TextMate and VS Code client checks passed. Some unchanged tasks reused outputs. Both skill audits and 28 script checks passed.
- `SafeRecoveryTest` verifies JSON and Protobuf across fresh processes and raises the input limit after a retained breach. `SafeStepTest` reloads the compiled module, replays a completion without duplicate commands and preserves nested panics and resource diagnostics. These exercise S5-IDENTITY, S5-COMMIT and S6-ORDER in the arithmetic context. The canonical matrix has no separate arithmetic row.
- Earlier `testVSCodeHost :relang-intellij:test :relang-docs:test :relang-docs:buildDocs` tasks succeeded during focused work, including installed and unpacked VS Code. Other tasks in that run exposed the dynamic type failures described above. Final packaging, host and documentation evidence remains pending.

No persisted layout or tag change. Full verification, native qualification and hosted review remain open.

## 2026-12-29 · Review of 16dcf43

Both review findings reproduced in five failing cases. A guarded unary result
could enter a required Int slot. Multiple viable binary signatures could reject
a compatible optional destination. The checker now records possible inner types
while preserving optionality. Concrete destinations validate the actual reply.
The candidate list is checker metadata. The compiled operation guards carry the
checks across restore without a new wire field.

- `./gradlew --continue :relang-core:test --tests '*.Safe*Test' --tests '*.ExecutionSemanticsTest' --tests '*.StepProgramTest' --tests '*.ReLangTypeCheckerTest'` passed all 208 after correction.
- Added another suspension after multiplication, serialized the state and reloaded
  the module before consuming the result. The Int path yields 7 and the Duration
  path fails with PROGRAM_FAILED.
- `./gradlew --continue :relang-core:test :relang-lsp:test` passed (1,722 core and
  48 LSP, no skips, LSP reused after the last test-only edit). Base `16dcf43`
  plus local fixes, same toolchain, 826 inputs outside development and specs,
  `37186148d3bd7677b5eb004fdb5d85759fa92ab3c47d4a52a58f6fcb19cc8093`.
- Independent follow-up found no remaining defect. Full verification, native
  qualification and hosted review of this revision are pending.

## 2026-12-29 · Integrate the new scripting guide

Merged the target at `7c5097c` into `7bb7bbf`. Kept the new project introduction
and moved the 014 count example into SCRIPTING.md. On the combined tree
(838 inputs outside development and specs, digest
`37faa65edab29fb8d3aca664d225942dae58f68689522513e7a44cbcdc759ad8`),
`./gradlew --continue :relang-docs:test` passed all 88 tests without skips.
Review and final checks of the combined revision remain pending.

## 2026-12-29 · Review of 7bb7bbf after integrating 1528dea

The focused command above exposed seven failures for static and dynamic
reassignments, including lists, and redundant diagnostics after an unresolved
operand. Bounded destinations now use the existing union encoding when
emitting guards. An invalid operand preserves the primary diagnostic.

On `1528dea` plus fixes (838 input digest
`0eee5412a15d0607ac084e0b30381670a1616d7c23d23dbebbd557ad34e41b38`),
`./gradlew --continue :relang-core:test :relang-lsp:test :relang-compiler:test`
passed 1,730 core, 48 LSP and 18 compiler tests with no skips. Both
independent follow-up reviews cleared the fixes. Hosted review and final
verification remain pending.

## 2026-12-29 · Review of c289dc2

Four product assignments and four diagnostic assertions failed in the
focused suite before correction. An unrestricted reply can contribute
multiple leaves in the flat product representation used through 014.
Keep checking typed components on both sides. Report bounded candidates
by their names. Both independent reviews cleared the fixes.

On `c289dc2` plus fixes (838 input digest
`ebb5db376893d06e7a12c993ce88484b92230f6e1872f6ced6006a562ab92973`),
`./gradlew --continue :relang-core:test :relang-lsp:test :relang-compiler:test :relang-runner:test --tests '*.SafeRecoveryTest'`
passed 1,736 core, 48 LSP, 18 compiler and four worker recovery tests
with no skips. Final checks and hosted review remain open.

## 2026-12-29 · Review of 97060d2

Four new SafeStepTest cases reproduced the rejection of a present optional
product after a dynamic reply. A fifth case checks absence. Use a comparison
in the condition because a literal true or false removes the optional branch
during checking. All 42 SafeStepTest cases now pass. Independent re-review
cleared the fix.

On `97060d2` plus fixes (838 input digest
`532d0d5b81c146df5dd1ba093fc214048248e819c6676cfd98dbb50aec8f8e8f`),
`./gradlew --continue :relang-core:test :relang-runner:test --tests '*.SafeRecoveryTest' --tests '*Product*Test'`
passed 1,741 core and four runner recovery tests without skips. Hosted
review and final verification remain open.

## 2026-12-29 · Final qualification

Tested [6461e08](https://github.com/geomagilles/relang/commit/6461e08a9893f1f3f62c66d49899c6d9a5756500)
against `7c5097c` on macOS arm64 with the Gradle wrapper, JDK 21 and
GraalVM Community 25.6.5.1. The input digest stayed unchanged before and
after both runs (838 paths outside development and specs,
`532d0d5b81c146df5dd1ba093fc214048248e819c6676cfd98dbb50aec8f8e8f`).
This section closes the pending local checks above. The final development
records go through hosted verification and review on their own commit.

- `./gradlew --continue verifyAll` passed in 7m37s. 35 tasks ran and 58
  reused outputs. All 2,420 JUnit tests passed without skips (1,741 core,
  508 runner, 18 compiler, 48 LSP, 17 IntelliJ, 88 docs). Core and IntelliJ
  reused matching results. All 159 JVM cases, 13 adapter checks and 40 Python
  tests passed. TextMate, VS Code client tests and unpacked and installed
  hosts passed. Both extension hosts exited zero despite MCP discovery warnings.
  Writerside built the site and search index. Both archives contain the new
  parsing section. IntelliJ skipped the conditional configuration-error check
  and three searchable-options tasks. These do not run editor tests.
- All seven findings on [PR #74](https://github.com/geomagilles/relang/pull/74)
  have regressions and were resolved. Review and hosted Verification cleared
  the implementation before native qualification.
- `./gradlew --continue --parallel --max-workers=4 :relang-native:runnerTest verifyNative`
  passed in 9m14s. 23 tasks ran and 36 reused outputs. All 50 native JUnit
  tests passed without skips (22 interpreter, 15 runner bytecode, 13 compiled
  programs). All 159 native cases, the standalone compiler fixtures, external
  JVM reference host, managed C runner and 71 installed Python wheel tests
  passed. The reference host exercises both 014 value and recovery fixtures.
- Both skill audits, 28 script checks, specification fingerprint and branch
  history checks passed. No saved format, tag or specification change. This
  qualifies the current build on this host. Release qualification and legacy
  upgrade testing are outside this increment. Product flattening remains
  until 015. Decimal text syntax is the choice recorded in the plan.
