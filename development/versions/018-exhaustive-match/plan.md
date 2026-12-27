# 018 — Exhaustive match and type tests

- [ ] Start from [control/match](../../../conformance/control/match/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Count every reachable variant once after alias expansion, including overlapping group arms. Preserve the subject and selected arm through suspension. List missing variants without adding wildcards.
- [ ] Convert legacy expression patterns to a saved subject and ordered equality conditions with a final wildcard. Re-run the suspending subject-pattern case in DurableContinuationTest. Check the subject runs once and the skipped condition has no effects.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
