# 045 — Sequential map with suspending bodies

- [x] Exercise 068 inside an immediate lambda. Suspend in the right operand of `total += delta(it)`. Resume once per position and verify the enclosing variable and write analysis.
- [x] Start from [collections/predicates](../../../conformance/collections/predicates/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Resolve trailing braces by built-in signature. Preserve fresh locals and enclosing slots. Warn through helpers about serial fresh requests, never for observing existing handles.
- [x] Resume a shared total partway through position two and repeat with a shadowed local. Invalidate optional guard facts after a write from a traversal. A write reachable only in a fallback still counts for var diagnostics. Confirm an explicit return abandons every nested immediate traversal.
- [x] Crash while a helper for the fourth item awaits a sent operation. Restore the earlier prefix and active frame. Reconcile under 038 before any permitted retry, retaining the original identity and policy.
- [x] Preserve the lambda parse of `xs.map { it }` without name lookup. Check the same parse on `Point { x }` and a located error for an invalid target. Compare constructor and lambda expressions inside interpolation.
- [x] Run `./gradlew conformanceJvm` and the new focused JVM tests.
- [x] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).

## Delivery checks

- [x] Recheck §5.2 against `7d333274648dfa8f3c44bf84fb611be9ec9364be`. The updated record binding uses `let { x } = p`. Keep rejection of `Point { x }` in expressions. Cover trailing bodies only in this increment.
- [x] Assign fourth-reply redelivery across transports to [088](../088-worker-recovery/plan.md). Keep direct JVM, managed worker and restart cases here.
- [x] Run `./gradlew :relang-core:test --tests '*ImmediateMap*' --tests '*StepMapRecoveryTest' --tests '*SequentialRequestsTest'`. Verify source ranges, nested exits, mixed handles and rejection of invalid saved progress.
- [x] Run `./gradlew :relang-runner:test --tests '*ImmediateMapRecoveryTest' --tests '*ManagedProtocolTest' --tests '*GoldenRecoveryTest.replaysEveryQueuedEchoOrder'`. Check four ordered replies yield 20 and only one update per command.
- [x] Check [Lists](../../../relang-docs/topics/reference-lists.md#mapping-each-item) for item typing, shadowing, empty and optional receivers, suspension, helper waits and lexical exits. Check [Functions](../../../relang-docs/topics/reference-functions.md), [Loops](../../../relang-docs/topics/reference-loops.md) and [list waits](../../../relang-docs/topics/reference-list-await.md) for boundaries and mixed handles. Verify the three map examples and the RL2031 warning and silence pair in the CLI and editors.
- [ ] At 055 only, run the native cases in [verification](verification.md#native-qualification).
