# 036 — Collect a list by input position

- [ ] Start from [events/queued](../../../conformance/events/queued/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Persist positions and partial results, feed replies out of order one at a time and verify restart before and after each reply. Compare the inferred list type in the editor.
- [ ] Reuse the [033 withdrawal fixture](../033-explicit-cancel/plan.md) on both hosts. Cancel unsent `a` explicitly, then collect `[a, a, b]`. Restart after withdrawal and before the reply for `b`. Assert zero sends for `a`, the same cancellation in both alias positions and one successful send for `b`.
- [ ] Keep events/queued as a regression and add a list case with a repeated handle, reversed replies and a failed item. Run both via the shared scenario adapter from 011 in GoldenRecoveryTest under both worker codecs and through runnerTest. Assert their case IDs in each report. The ordinary conformance adapter excludes event cases.
- [ ] Reuse the typed managed and step echo bindings from 011 and the 028 failure migration. Compare equivalent observable traces for both source adapters. Keep list failures in position even when ordinary inline calls would propagate them. The application binding feature in 037 is independent.
- [ ] Run `./gradlew conformanceJvm conformanceNative :relang-native:runnerTest :relang-runner:test --tests '*.GoldenRecoveryTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
