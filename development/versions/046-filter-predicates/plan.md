# 046 — Filter and short-circuit traversals

- [x] Start from [collections/find](../../../conformance/collections/find/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Share immediate traversal frames, restore a suspended predicate inside a nested traversal and compare visited indices, outer writes and operation IDs with uninterrupted runs.
- [x] For find, filter, any and all, warn for serial fresh work even through a helper. Observing existing handles, causing effects alone or stopping early warrants no such warning. Do not hoist requests.
- [x] Run `./gradlew conformanceJvm` and the new focused tests.
- [x] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
- [x] Verify non-Boolean bodies, lexical return, loop boundaries, optional receivers and empty lists. Check `*Predicate*` tests and existing map cases.
- [x] Check the [Lists guide](../../../relang-docs/topics/reference-lists.md#searching-a-list), cross-links to functions and loops, executable examples and packaged editor behavior.
- [ ] At 055 only, run the [native cases](verification.md#native-qualification).
