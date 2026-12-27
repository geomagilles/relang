# 030 — Show transitive suspension and purity

- [ ] Start from [durability/nested](../../../conformance/durability/nested/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Compute effects to a fixed point. Show results, suspension, purity and conditional snapshot reads in hover. Add configurable implicit-wait and collection hints. Trace forbidden calls through helpers.
- [ ] Negotiate hover and inlay hints over the wire. Change settings and an imported callee, then require refreshed values, stale hint removal and working definition navigation. Re-run the effect path through an imported helper in 051 and 052, with related sites in separate files.
- [ ] Use semantic effect analysis independent of the bounded synchronousFunctions optimization. Check a pure recursive cycle and a chain of 33 helpers. Recheck after adding an omitted suspending default or an await on an already resolved handle. Exercise the same paths in predicates in 051.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
