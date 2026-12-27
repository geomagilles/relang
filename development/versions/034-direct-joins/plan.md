# 034 — Join without canceling siblings

The [step validator](../../../relang-core/src/main/java/com/relang/bytecode/StepValidator.java)
currently excludes composite waits. This increment must support a working join in the external runner.

- [ ] Start from [handles/join](../../../conformance/handles/join/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Preserve direct edges, aggregate identity and decisive cause in the same commit. Restart before caller cancellation and compare effects in the native step runner.
- [ ] Remove the failed-join automatic cancellation path. Exercise two joins sharing a pending receive. Explicitly canceling a graph reaches shared primitives. Retain the shared reference and withdraw only private leaves where required. Compare the legacy and migrated traces before and after restart.
- [ ] Check a failed join under a still-live owner with a later sibling success, and separately a top-level failure that closes the owner. Distinguish cancellation at owner closure from a decision inside the graph.
- [ ] Recompute the saved wait after propagating leaf replies rather than comparing just the incoming and awaited IDs. Retain all reachable operation-table edges through snapshot pruning, even when only the join remains live.
- [ ] Contrast `a and b and c` with `a and (b and c)` and `a and namedBC` for namedBC bound to b and c. Repeat through a source-hiding annotation. The chain has three direct operands with left-associated results. Each nested case selects the original inner handle at the second position. Compare IDs and collected values before and after restart.
- [ ] Share b across `a or b` and `b and c` while waiting on the join. Document and exercise any remaining legacy race cancellation when a wins. Exclude unsafe mixed graphs before effects until 035. Do not promise noncancellation of races here.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
