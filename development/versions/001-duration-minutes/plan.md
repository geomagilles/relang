# 001 — Minute literals and digit separators

[Scope and fixtures](README.md) · [Verification](verification.md)

- [ ] Verify 000 and compare the pinned grammar with the active checkout. Extend
  [duration](../../../conformance/primitives/duration) and [overflow](../../../conformance/diagnostics/duration)
  with separate positive and negative cases. Capture how the current lexer handles `1m` and malformed separators.
- [ ] In [ReLang.g4](../../../relang-core/src/main/antlr/com/relang/parser/ReLang.g4), allow a single
  underscore between digits and the short suffix. Preserve longest matches for `ms` and `min`.
  Update [Literals.durationMillis](../../../relang-core/src/main/java/com/relang/parser/Literals.java)
  to strip validated separators, share the checked minute scale and preserve RL2021.
- [ ] Check the same Duration type and span through ReLangTypeChecker, ReLangTruffleParser,
  BytecodeLowering and BytecodeCompiler. Add a focused duration test. Compare old fixtures
  and restored locals without changing the saved millisecond representation.
- [ ] Run `./gradlew :relang-core:test conformanceJvm conformanceNative`. Compare the managed
  timer trace in both worker codecs. Pass a duration through the external native consumer
  and a standalone compiled sample. Check the existing runner rejects unsupported timers
  before emitting a command and still delivers one reply per transition.
- [ ] Update [TextMate](../../../relang-textmate/syntaxes/relang.tmLanguage.json) and assert a
  single token for each suffix. Test the overflow range as UTF-16 offsets [0, 16) over LSP
  and in the VSIX. Check the installed IntelliJ grammar. Run the new minute example in the docs.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment), including
  `./gradlew --continue verifyAll`, and record results before changing delivery status.
