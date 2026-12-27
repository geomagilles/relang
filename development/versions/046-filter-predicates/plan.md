# 046 — Filter and short-circuit traversals

- [ ] Start from [collections/find](../../../conformance/collections/find/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Share immediate traversal frames, restore a suspended predicate inside a nested traversal and compare visited indices, outer writes and operation IDs with uninterrupted runs.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
