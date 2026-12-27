# 036 — Collect a list by input position

- [ ] Start from [events/queued](../../../conformance/events/queued/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Persist positions and partial results, feed replies out of order one at a time and verify restart before and after each reply. Compare the inferred list type in the editor.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
