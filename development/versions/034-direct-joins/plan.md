# 034 — Join without canceling siblings

The [step validator](../../../relang-core/src/main/java/com/relang/bytecode/StepValidator.java)
currently excludes composite waits. This increment must support a working join in the external runner.

- [ ] Start from [handles/join](../../../conformance/handles/join/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Preserve direct edges, aggregate identity and decisive cause in the same commit. Restart before caller cancellation and compare effects in the native step runner.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
