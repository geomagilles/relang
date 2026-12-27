# 046 — Filter and short-circuit traversals

- [ ] Start from [collections/find](../../../conformance/collections/find/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Share immediate traversal frames, restore a suspended predicate inside a nested traversal and compare visited indices, outer writes and operation IDs with uninterrupted runs.
- [ ] For find, filter, any and all, warn for serial fresh work even through a helper. Observing existing handles, causing effects alone or stopping early warrants no such warning. Do not hoist requests.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
