# 030 — Show transitive suspension and purity

- [x] Start from [durability/nested](../../../conformance/durability/nested/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Compute effects to a fixed point. Show results, suspension, purity and conditional snapshot reads in hover. Add configurable implicit-wait and collection hints. Trace forbidden calls through helpers.
- [x] Negotiate hover and inlay hints over the wire. Change settings and an imported callee, then require refreshed values, stale hint removal and working definition navigation. Re-run the effect path through an imported helper in 051 and 052, with related sites in separate files.
- [x] Use semantic effect analysis independent of the bounded synchronousFunctions optimization. Check a pure recursive cycle and a chain of 33 helpers. Recheck after adding an omitted suspending default or an await on an already resolved handle. Exercise the same paths in predicates in 051.
- [x] Run `./gradlew conformanceJvm` and the new focused tests. The [combined native checks](../036-positional-await/verification.md#combined-native-qualification) included `conformanceNative` after 036 merged.
- [x] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).

## Language Guide coverage

- [Which calls can suspend](../../../relang-docs/topics/reference-functions.md#which-calls-can-suspend) covers ordinary calls, mutual recursion and fallbacks. The extra-await example is rejected.
- [Purity and snapshot reads](../../../relang-docs/topics/reference-functions.md#purity-and-snapshot-reads) contrasts observing a handle with creating work.
- [Defaults](../../../relang-docs/topics/reference-functions.md#when-a-default-suspends) distinguishes supplied arguments from omitted defaults.
- [Function hover](../../../relang-docs/topics/reference-editors.md#reading-function-effects) and [inlay hints](../../../relang-docs/topics/reference-editors.md#inlay-hints) describe editor support, configuration and imported edits.
