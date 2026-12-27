# 007 — Lines, blocks and loop control

- [ ] Start from [control/range](../../../conformance/control/range/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Test longest valid parses, block results and lexical targets in ReLang.g4, the resolver and execution. Restore a nested loop after continue and verify inclusive and exclusive ends.
- [ ] Evaluate the iterable once. Retain the list, current index, locals and active expression across a suspended iteration. Exercise break and continue. Add destructuring in 015 and 016.
- [ ] Migrate relied-on statement results to explicit final expressions, including a final binding to a suspended call. Compare inference and declared results on both paths.
- [ ] In StepProgramTest distinguish a final declaration from a returned handle. Exercise a local handle followed by a final read as the negative case. Check that the declaration alone now produces Unit without losing its queued command.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
