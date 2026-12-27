# 059 — Complete the source migration

- [ ] Start from [SpecificationGrammarTest](../../../relang-core/src/test/java/com/relang/spec/SpecificationGrammarTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Reconcile production parsing with the pinned grammar, including rejection fixtures. Replace helper-only examples and document host-only APIs, extension associations and a tested rollback path.
- [ ] Map every old example to a passing successor or a reviewed removal. Include mutable let, implicit script results, manual suspension, pending and resolved helpers, failure construction, propagating bang, operand inspection, implicit loser cancellation and host-specific dispatch.
- [ ] Prove that the same source receives the same parse and meaning on every supporting host. Preserve originals for replay on matching builds. Reject stale source with an actionable diagnostic wherever the old meaning would be ambiguous.
- [ ] Resolve the grammar and example tree by commit. Fail the comparison on a stale or missing pin. Feed pinned program, statement, interpolation and rejection fixtures through the production pipeline with explicit entry contexts and typed bindings. Retain the checkout grammar test as an independent regression check. Never generate into specs/.
- [ ] Migrate or replace script, mutable-let and checkpoint workloads under benchmarks. Record an explicit disposition for old debugger and recovery scenarios. Retain the old matching builds and source fixtures for archival replay.
- [ ] Include decoded nested Json samples from 024 and validate the strict diagnostic path after module migration. Require working successors for the old script fixtures before removal.
- [ ] Run the loser-only and capped multi-correction examples now that 054 and 055 are present. Keep the unresolved 056–058 combinations outside this source migration. Exercise their final runtime behavior in 060 against the clarified target.
- [ ] Run the pinned grammar harness with its matching grammar and examples in isolation. Keep all generated inputs and outputs outside both specification trees. Record missing dependencies as open evidence and reconcile the executable examples separately.
- [ ] Run `./gradlew :relang-core:test --tests '*.SpecificationGrammarTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
