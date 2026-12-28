# 007 — Verification

## 2026-12-28 — Lines, blocks and loop control

The working changes build on `a8e0fb5`, merged into `specs` by `9bd804e`.
The two trees agree outside protected specifications. Target changes since
`2f7998c` do not change the pinned line and block rules. Tests ran on macOS
arm64 with GraalVM Community 25.6.5.1 and the Gradle wrapper.

### Focused checks

- The installed 006 launcher failed seven of eight initial cases. A leading
  minus continued subtraction, a bare return consumed the next line, three
  final statements yielded values and two list loops failed to parse.
  A trailing minus already continued subtraction.
- All four StatementBoundaryExecutionTest cases failed before implementation.
  The first integrated run found two fixtures and four tests depending on
  declaration or assignment results. Explicit final reads now preserve the
  intended values. The native samples use the same rule.
- The next `verifyFast` passed all 123 JVM cases then present. Added six
  launcher cases for a leading dot, a split call, an annotated final
  statement, orphan loop control and an invalid iterable.
- StepProgramTest checks that binding a dispatch returns Unit with one
  command, while exposing the handle as the final result is rejected.
  Two equal items require distinct operation IDs and yield 42 after
  separate completions. The shared list-loop program visits both copies
  of 1, skips 2, adds 3 and breaks at 4. It resumes four times without
  commands and returns 113. Both JSON and Protobuf workers reload it.
- Lowering reuses existing list operations, control flow and frame slots.
  The loop retains its input, cursor and limit. No persisted layout,
  runtime tag or matching-build rule changes.
- The TCP LSP suite checks CRLF returns, RL2017, incomplete input,
  corrected source and inferred declaration types. TextMate and IntelliJ
  check lexical support. IntelliJ has no semantic client.

### Integrated verification

Independent reviews covered the grammar, checker, compiler, persistence,
hosts, tests and docs. Review regressions check untyped empty list aliases,
integer conversions through list-valued calls, nested lists and record fields,
and typed empty collections. Dynamic inputs remain ineligible for a proven
conversion. All 137 focused core tests passed. Host review identified native
examples relying on final declarations and clarified the typed empty example.

`./gradlew --continue verifyAll verifyNative` passed in 9m44s.
The input SHA-256 excluding development records and specifications was
`cf9ef9029f4bdc2d00378d6f63893dd3252cf7159e8143a413d721e023b7f069`
before and after verification.

- All 129 conformance cases passed on each launcher. The standard test
  reports cover 1,597 core, 40 LSP, 10 compiler, 57 docs and 12 IntelliJ
  tests. Both VS Code phases, grammar tests, packaging and Writerside passed.
- Native reports cover 11 standalone compiler, 15 bytecode and 20 interpreter
  tests. No JUnit skips or failures. See each module's `build/test-results/`.
  The compiled list loop and external runner both returned 113 after four
  checkpoints. The runner also passed both event orders and restart checks.
- No release was requested. Indexing and record destructuring remain
  separate increments. No specification edits or compatibility RFC required.

## 2026-12-28 — Review of 998eef0

- CLI probes confirmed that targeting a loop outside an `any` predicate
  produces RL2017. StatementBoundaryTypingTest checks both control statements
  and allows a loop inside the predicate. The reference and inventory now
  spell out the boundary for `find`, `any` and `all`.
- Field-chain and traversal-item conversions returned 1.0 and true.
  The reference now describes both forms. The checker still requires a
  proven integer and rejects unproven dynamic inputs.
- Before the fix, parentheses, lists and call arguments all produced generic
  syntax advice for a leading minus. The nested empty list example described
  a nonempty outer list as empty.
- Both new diagnostic tests failed before the patch. All 68 focused tests
  passed after the fix, including controls for malformed declarations.
  Independent follow-up reviews found no blockers. The two new CLI cases
  check exact locations and help for RL1001 and RL2001 on both launchers.
- `./gradlew --continue verifyAll verifyNative` passed in 9m42s with
  1,723 standard and 46 native JUnit tests, no failures or skips.
  Both launchers passed 131 cases. All 62 documentation tests passed.
  The input digest with the same exclusions was
  `5008c4716b428ccf9c653c4390def421630aaef3663595495cd004210141b3ac`.

## 2026-12-28 — Review of 262248a

Reproduced missing subtraction hints in record fields and predicates and
a misleading hint after an unfinished member access. The new regression
failed before correction. All three CLI probes and 69 focused tests passed
after checking the preceding operand. Independent review found no blockers.

`./gradlew --continue verifyAll conformanceNative` passed in 3m02s with
1,724 standard JUnit tests, no failures or skips and all 131 cases on both
launchers. Full native host results above apply to 262248a. The follow-up
changes parser advice and docs only. Input digest with the same exclusions
was `23be458975fc660026aae0a0841400302329d36ac8e4b94bc72293171e85d0c9`.

## 2026-12-28 — Review of 7bdcdb0

The new negative-pattern test failed before the change. A completed block
arm now gets comma guidance. For an expression arm the hint covers both
subtraction and a new pattern. CLI probes and 70 focused tests passed.
Independent review found no regressions. `verifyAll conformanceNative`
passed in 3m02s with 1,725 standard JUnit tests, no failures or skips,
and 131 cases per launcher. Full native host evidence remains at 262248a.
The input digest with the same exclusions was
`94e6b174d909682613156c3594ed5d1486d048813d737cbd9da2eb294096c9ca`.
