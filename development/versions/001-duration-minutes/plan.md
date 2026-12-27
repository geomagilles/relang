# 001 — Minute literals and digit separators

[Scope and fixtures](README.md) · [Verification](verification.md)

- [x] Verify 000 and compare the pinned grammar with the active checkout. Extend
  [duration](../../../conformance/primitives/duration) and [overflow](../../../conformance/diagnostics/duration)
  with separate positive and negative cases. Capture how the current lexer handles `1m` and malformed separators.
- [x] In [ReLang.g4](../../../relang-core/src/main/antlr/com/relang/parser/ReLang.g4), allow a single
  underscore between digits and the short suffix. Preserve longest matches for `ms` and `min`.
  Update [Literals.durationMillis](../../../relang-core/src/main/java/com/relang/parser/Literals.java)
  to strip validated separators, share the checked minute scale and preserve RL2021.
- [x] Check the same Duration type and span through ReLangTypeChecker, ReLangTruffleParser,
  BytecodeLowering and BytecodeCompiler. Add a focused duration test. Compare old fixtures
  and restored locals without changing the saved millisecond representation.
- [x] Compare token streams for bound suffix names and longer identifiers before migration. With 000 integer rules `let m = 7; 1__0m` yields 7. Check both this split and the final bound `__0m` split in the scope. Reject a malformed duration in an expression-only context, even with both names bound. 002 owns the rerun after its integer change. Never use an undefined-name error as syntax evidence.
- [x] Record exact token spans in both hosts. Add a clean-profile VSIX installation and activation check alongside the current unpacked development-path host. In the packaged IntelliJ sandbox inspect actual token scopes in a .re file and retain delimiter and folding coverage. Document the two editor capabilities separately.
- [x] Check the code and range on the **same** diagnostic in conformance/check.py. A different diagnostic at 1:1 combined with RL2021 at 1:12 must fail the overflow test. Run the new program under relangc and the external consumer directly, beyond the existing hello and nested samples.
- [x] Run `./gradlew :relang-core:test conformanceJvm conformanceNative`. Compare the managed
  timer trace in both worker codecs. Pass a duration through the external native consumer
  and a standalone compiled sample. Check the existing runner rejects unsupported timers
  before emitting a command and still delivers one reply per transition.
- [x] Update [TextMate](../../../relang-textmate/syntaxes/relang.tmLanguage.json) and assert a
  single token for each suffix. Test the overflow range as UTF-16 offsets [0, 16) over LSP
  and in the VSIX. Check the installed IntelliJ grammar. Run the new minute example in the docs.
- [x] Complete the [cross-component checks](../../ROADMAP.md#every-increment), including
  `./gradlew --continue verifyAll`, and record results before changing delivery status.

## Integration checks

Use `./gradlew :relang-core:test --tests '*DurationLiteralTest'` to compare
`ReLangDuration.toMillis()` and source ranges, including overflow after separators.
Compare `let more = 5; let ore = 6; 1more` before and after the change (5 then 6).
No new lookup rule, effect, runtime tag or snapshot field is needed. Verify the
existing constant path and both codecs with a duration live across the timer wait.
Run `./gradlew --continue verifyFast` before the full aggregate.
