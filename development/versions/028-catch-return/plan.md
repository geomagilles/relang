# 028 — Bound handlers and early return

- [ ] Start from [handles/propagate](../../../conformance/handles/propagate/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Carry the failure binding, chosen arm and partial return through inline frames. Exercise a multiline catch, handler chaining and a fallback object.
- [ ] Migrate `(await h)!` propagation to `await h catch return` with the same enclosing return type. Test chained suspended fallbacks with the same failure ID and absence bypassing both. Keep the 000 propagation spelling working through this step.
- [ ] Migrate the 011 echo fixtures to `await h catch return` inside a fallible entry before consuming an Int. Preserve the queued command order, and return the original failure instead of evaluating later arithmetic on that path.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
