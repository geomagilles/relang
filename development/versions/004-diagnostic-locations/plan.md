# 004 — Located diagnostics across hosts

- [ ] Start from [diagnostics/type](../../../conformance/diagnostics/type/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Share stable code, severity, explanation, smallest range, expected and actual types or effects and ordered related locations. Test cascading suppression, wire edits and runtime locations.
- [ ] Change diagnostics/type and CompilerTest together from RL2001 at 1:1 to the mismatched value at 1:14. Check exact ranges and ordered related sites, including a non-BMP character and CRLF. Add stable diagnostic help and compare CLI and LSP output.
- [ ] Carry nonfatal warnings through checking, compilation and execution. Extend conformance expectations to assert successful output with an expected warning and successful output with no warnings. Use a diagnostic fixture here, then exercise positional warnings in 005 and var warnings in 006.
- [ ] Recompute edits against the current document URI, version and text. Reject stale actions. Keep guessed declarations or values and removal of effectful arguments out of automatic and preferred actions. Replace the VSIX test requiring a guessed declaration with a reviewed suggestion and a proven safe control.
- [ ] For numeric mismatches show both types, possible rounding or failed range and integrality checks. Never insert a conversion. Exercise one existing rejected Float-to-Int assignment and extend to both directions in 005.
- [ ] Whichever of 003 and 004 lands first must surface lexer errors in existing braced interpolations. The second repeats these controls. Compare the original UTF-16 location of @ in `"😀${1@}"` across the CLI and LSP. Repeat with an effectful expression followed by @ and verify no commands are created.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
