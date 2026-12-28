# 007 — Lines, blocks and loop control

- [x] Start from [control/range](../../../conformance/control/range/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Test longest valid parses, block results and lexical targets in ReLang.g4, the resolver and execution. Restore a nested loop after continue and verify inclusive and exclusive ends.
- [x] Evaluate the iterable once. Retain the list, current index, locals and active expression across a suspended iteration. Exercise break and continue. Add destructuring in 015 and 016.
- [x] Use explicit final expressions in examples and tests that rely on statement results, including a final binding to a suspended call. Compare inference and declared results on both paths.
- [x] In StepProgramTest distinguish a final declaration from a returned handle. Exercise a local handle followed by a final read as the negative case. Check that the declaration alone now produces Unit without losing its queued command.
- [x] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [x] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).

## Integration checks

Use the installed 006 launcher to compare leading and trailing minus,
bare return, final statements and typed empty lists. Check a list producer
that suspends once and a nested range that continues before each suspended
addition. Expect four checkpoints, no commands and 113 after reloading each
step. Check both worker codecs. Keep the current script entry and separators.
Index suffixes belong to 020. The fetched target at 9bd804e changes optional
indexing and None terminology without changing the 007 line rules.
