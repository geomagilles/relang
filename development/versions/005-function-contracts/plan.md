# 005 — Typed functions and ordered defaults

- [ ] Start from [functions/named](../../../conformance/functions/named/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Unify signature lookup and invocation lowering. Suspend inside a default after two named arguments and count evaluations through recursive calls.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
