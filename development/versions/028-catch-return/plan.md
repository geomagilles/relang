# 028 — Bound handlers and early return

- [ ] Start from [handles/propagate](../../../conformance/handles/propagate/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Carry the failure binding, chosen arm and partial return through inline frames. Exercise a multiline catch, handler chaining and a fallback object.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
