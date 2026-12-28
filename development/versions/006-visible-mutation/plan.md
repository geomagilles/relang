# 006 — Immutable let and mutable var

- [x] Start from [VariableReassignmentTest](../../../relang-core/src/test/java/com/relang/variables/VariableReassignmentTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Track declarations and writes by resolved binding, lower mutable slots, test mutation across a checkpoint and offer only a proven declaration edit.
- [x] Assert a never-written var produces a warning and a successful result. Reassigning under a nested conditional silences it. Keep immutable parameter errors distinct and repeat with immediate traversal captures in 045.
- [x] For mutable bindings reject `var x = 0.0` followed by `x = 1` and the reverse mismatch. Keep `x = 1 as Float` valid for the Float variable. Check captured updates again at 045.
- [x] Run `./gradlew :relang-core:test` including VariableReassignmentTest and the new focused tests.
- [x] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).

## Implementation and evidence

Start from the reviewed 005 head `a5e9bfc`, integrated by `2b3b8b1`. Only
the protected None rules differ on the target. Neither those rules nor the
optional navigation update changes the pinned binding contract in §5.1.

1. Reproduce mutable let and the missing var syntax. Check `var x = 1; x = x + 1; x`
   yields 2. At the assignment target reject writes to immutable bindings.
   Preserve RL2012 for parameters. Check declaration ranges and shadowing.
2. Share StatementLet parsing and lowering in ReLang.g4 and BytecodeLowering.
   Use resolved declaration ranges in ReLangTypeChecker. Verify slot identity
   before and after checkpoint, no repeated effects and no new persisted tags.
3. Migrate executable reassignment examples and tests. Preserve wrong-type
   tests. Exercise JVM worker, step API and fresh restart via the shared corpus.
4. Verify hover, diagnostics, UTF-16 edits, TextMate and packaged editor tests.
   Run the README examples and Writerside. Update inventory and both compliance
   tables. Run `verifyFast` then `verifyAll`. Native qualification is on demand.
