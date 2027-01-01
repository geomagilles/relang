# 045 — Sequential map with suspending bodies

- [ ] Exercise 068 inside an immediate lambda. Suspend in the right operand of `total += delta(it)`. Resume once per position and verify the enclosing variable and write analysis.
- [ ] Start from [collections/predicates](../../../conformance/collections/predicates/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Resolve trailing braces by built-in signature. Preserve fresh locals and enclosing slots. Warn through helpers about serial fresh requests, never for observing existing handles.
- [ ] Resume a shared total partway through position two and repeat with a shadowed local. Invalidate optional guard facts after a write from a traversal. A write reachable only in a fallback still counts for var diagnostics. Confirm an explicit return abandons every nested immediate traversal.
- [ ] Crash while a helper for the fourth item awaits a sent operation. Restore the earlier prefix and active frame. Reconcile under 038 before any permitted retry, retaining the original identity and policy.
- [ ] Preserve the lambda parse of `xs.map { it }` without name lookup. Check the same parse on `Point { x }` and a located error for an invalid target. Compare constructor and lambda expressions inside interpolation.
- [ ] Use the [088 recovery suite](../088-worker-recovery/README.md) to redeliver the fourth item’s reply after a crash. Verify the saved prefix and exactly one update to the shared total across all four transports.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
