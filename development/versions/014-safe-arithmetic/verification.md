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
