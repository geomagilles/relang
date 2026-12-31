# 036 — Collect a list by input position

- [x] Start from [events/queued](../../../conformance/events/queued/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Persist positions and partial results, feed replies out of order one at a time and verify restart before and after each reply. Compare the inferred list type in the editor.
- [x] Reuse the [033 withdrawal fixture](../033-explicit-cancel/plan.md) on both hosts. Cancel unsent `a` explicitly, then collect `[a, a, b]`. Restart after withdrawal and before the reply for `b`. Assert zero sends for `a`, the same cancellation in both alias positions and one successful send for `b`.
- [x] Keep events/queued as a regression and add a list case with a repeated handle, reversed replies and a failed item. Run both via the shared scenario adapter from 011 in GoldenRecoveryTest under both worker codecs. Check the reported case IDs. The ordinary conformance adapter excludes event cases.
- [x] Reuse the typed managed and step echo bindings from 011 and the 028 failure migration. Compare equivalent observable traces for both source adapters. Keep list failures in position even when ordinary inline calls would propagate them. The application binding feature in 037 is independent.
- [x] Run `./gradlew conformanceJvm :relang-runner:test --tests '*.GoldenRecoveryTest'` and the new focused tests.
- [x] Run conformanceNative and :relang-native:runnerTest on [merged 036](verification.md#combined-native-qualification). Check both queued and positional-await case IDs in the report.
- [x] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).

## Language Guide coverage

- [Collecting a list](../../../relang-docs/topics/reference-list-await.md)
  covers input order, repeated handles, failure, cancellation, typed
  empty lists, mixed sources, optional narrowing and invalid operands.
- [Step replies](../../../relang-docs/topics/reference-step.md#collecting-command-results)
  compare reversed completion and unsent withdrawal. [State](../../../relang-docs/topics/reference-state-format.md#list-collection)
  describes the cursor and observed prefix. [Editors](../../../relang-docs/topics/reference-editors.md)
  covers hover types and diagnostic ranges.
