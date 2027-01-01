# 042 — Spawn an isolated named child

- [x] Run the 042 scenario in the [RFC 007 acceptance gate](../../decisions/007-arbitrary-integer-snapshots.md#evidence-and-acceptance-gate). Migrate the parent after committing the spawn intent and verify delayed admission and retries keep the original child profile.
- [x] Start from [DurableContinuationTest](../../../relang-runner/src/test/java/com/relang/bytecode/DurableContinuationTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Drop the default from 128 to 64 bits after committing a 100-bit argument. Check compatible placement, retries, deduplication and one child. Test a migrated child returning an oversized result.
- [x] Commit creation intent with evaluated arguments. Fault around creation and completion delivery. Prove inline failure identity differs from wrapping at the child boundary.
- [x] Crash at successful parent closure before a committed child is created. Recover by parent and ordinal, preserve budgets and permit only the original child. Test cancellation on each side of the creation fence.
- [x] Have a child return an ActionCanceled failure directly, propagate it and return it nested in a list. Expect two FunctionFailed wrappers and one successful list. Contrast effective child cancellation and a child panic.
- [x] Apply argument checks to spawned functions. Reject numeric coercion before dispatch. Compare positional AccountId arguments separated by another type with a named recipient and distinct nominal types. Apply [067](../067-positional-names/README.md) with one warning for unmatched repeated groups and silence for exact bare names. Check one committed intent with the original argument order. Reject spawning constructors, including imported aliases.
- [x] Propagate effective cancellation from a parent into a running child with a pending action. Observe its parent reason separately from the parent-side FunctionCanceled result.
- [x] Give a child a caller parameter defaulting to `self.id` and an Int parameter defaulting to a helper that waits on a timer. With both omitted, preserve the parent ID and suspend the parent with no child intent. Recover the caller and queue a single spawn with both values. Require the child to return the parent ID. Contrast explicit arguments.
- [x] Run `./gradlew :relang-runner:test --tests '*.DurableContinuationTest'` and the new focused tests.
- [x] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
- [x] Run deferred native verification with 044, including SpawnScenario and installed wheel child recovery.
