# 003 — Checked string interpolation

- [x] Start from [primitives/interpolation](../../../conformance/primitives/interpolation/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Share interpolation parsing to EOF and source offsets. Suspend in the second embedded expression and compare the saved prefix and effect count.
- [x] Implement with 004 if already present, and repeat these controls when both are available. Reject `"${1@}"` even though the current Literals lexer can skip the invalid character. Report the lexer error at @, alongside separate parser and trailing-token controls.
- [x] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [x] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).

## Integration order

Compare the installed 002 launcher with the new fixtures. Check the production
lexer and parser, Literals and ReLangTypeChecker before reusing the checked
parts in BytecodeLowering.string. Use RL2014 at the first invalid character,
token or closing brace. Compare UTF-16 offsets after an emoji in CLI and LSP.
Check that a saved prefix survives the next embedded call in both worker
codecs. Test the pure case in the step consumer and native compiler.
Run ./gradlew --continue verifyFast verifyAll with both installed hosts.
No new persisted value or instruction is needed.
