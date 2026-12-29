# 018 — Exhaustive match and type tests

- [ ] Start from [control/match](../../../conformance/control/match/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Count every reachable variant once after alias expansion, including overlapping group arms. Preserve the subject and selected arm through suspension. List missing variants without adding wildcards.
- [ ] Convert legacy expression patterns to a saved subject and ordered equality conditions with a final wildcard. Re-run the suspending subject-pattern case in DurableContinuationTest. Check the subject runs once and the skipped condition has no effects.
- [ ] Test a decision returned by an effectful expression, then suspend inside the arm. Restore the whole value and extracted field without repeating the subject. Repeat with the typed action and Failure arm at 037.
- [ ] Run `./gradlew conformanceJvm` and the new focused tests. Run conformanceNative with the rest of the batch in 025.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).

## Integration cases

- Check audit scenarios 31–32 with explicit and whole-group arms before and
  after adding a member. Cover aliases, Failure, absence, overlapping groups,
  ordered product patterns, nested whole-record bindings and rejected field patterns.
- Move the old fallthrough guest-error fixtures to a dynamic type guard.
  Preserve the same retry, receipt, cancellation and crash assertions on both codecs.
- Test missing alternatives, type spans, narrowing and wildcard handling through
  the CLI, LSP, TextMate and packaged editors. Verify the syntax reference, JVM
  restart and compiled step. Register the native cases in the 025 checklist.
