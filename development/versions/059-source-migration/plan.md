# 059 — Complete the source migration

- [ ] Start from [SpecificationGrammarTest](../../../relang-core/src/test/java/com/relang/spec/SpecificationGrammarTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Reconcile production parsing with the pinned grammar, including rejection fixtures. Replace helper-only examples and document host-only APIs, extension associations and a tested rollback path.
- [ ] Map every old example to a passing successor or a reviewed removal. Include mutable let, implicit script results, manual suspension, pending and resolved helpers, failure construction, propagating bang, operand inspection, implicit loser cancellation and host-specific dispatch.
- [ ] Prove that the same source receives the same parse and meaning on every supporting host. Preserve originals for replay on matching builds. Reject stale source with an actionable diagnostic wherever the old meaning would be ambiguous.
- [ ] Run `./gradlew :relang-core:test --tests '*.SpecificationGrammarTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
