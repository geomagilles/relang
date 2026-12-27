# 004 — Located diagnostics across hosts

- [ ] Start from [diagnostics/type](../../../conformance/diagnostics/type/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Share stable code, severity, explanation, smallest range, expected and actual types or effects and ordered related locations. Test cascading suppression, wire edits and runtime locations.
- [ ] Change diagnostics/type and CompilerTest together from RL2001 at 1:1 to the mismatched value at 1:14. Check exact ranges and ordered related sites, including a non-BMP character and CRLF. Add stable diagnostic help and compare CLI and LSP output.
- [ ] Carry nonfatal warnings through checking, compilation and execution. Extend conformance expectations to assert successful output with an expected warning and successful output with no warnings. Exercise the first real var warning in 006.
- [ ] Recompute edits against the current document URI, version and text. Reject stale actions. Keep guessed declarations or values and removal of effectful arguments out of automatic and preferred actions. Replace the VSIX test requiring a guessed declaration with a reviewed suggestion and a proven safe control.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
