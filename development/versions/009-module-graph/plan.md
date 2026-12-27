# 009 — Imports, visibility and re-exports

- [ ] Start from [FunctionRecursionTest](../../../relang-core/src/test/java/com/relang/functions/FunctionRecursionTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Build a deterministic dependency closure shared by compilation and LSP definition lookup. Change an imported body and prove stale callers are invalidated.
- [ ] Restore a suspended cross-module call on the unchanged bundle. Refuse a changed dependency before dispatch, then resume on the original bundle.
- [ ] Run `./gradlew :relang-core:test --tests '*.FunctionRecursionTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
