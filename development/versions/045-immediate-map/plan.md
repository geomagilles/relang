# 045 — Sequential map with suspending bodies

- [ ] Start from [collections/predicates](../../../conformance/collections/predicates/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Resolve trailing braces by built-in signature. Preserve fresh locals and enclosing slots. Warn through helpers about serial fresh requests, never for observing existing handles.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
