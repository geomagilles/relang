# 004 — Located diagnostics across hosts

- [x] Start from [diagnostics/type](../../../conformance/diagnostics/type/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Share stable code, severity, explanation, smallest range, expected and actual types or effects and ordered related locations. Test cascading suppression, wire edits and runtime locations.
- [x] Change diagnostics/type and CompilerTest together from RL2001 at 1:1 to the mismatched value at 1:14. Check exact ranges and ordered related sites, including a non-BMP character and CRLF. Add stable diagnostic help and compare CLI and LSP output.
- [x] Carry nonfatal warnings through checking, compilation and execution. Extend conformance expectations to assert successful output with an expected warning and successful output with no warnings. Use a diagnostic fixture here, then exercise positional warnings in 005 and var warnings in 006.
- [x] Recompute edits against the current document URI, version and text. Reject stale actions. Keep guessed declarations or values and removal of effectful arguments out of automatic and preferred actions. Replace the VSIX test requiring a guessed declaration with a reviewed suggestion and a proven safe control.
- [x] For numeric mismatches show both types, possible rounding or failed range and integrality checks. Never insert a conversion. Exercise one existing rejected Float-to-Int assignment and extend to both directions in 005.
- [x] Whichever of 003 and 004 lands first must surface lexer errors in existing braced interpolations. The second repeats these controls. Compare the original UTF-16 location of @ in `"😀${1@}"` across the CLI and LSP. Repeat with an effectful expression followed by @ and verify no commands are created.
- [x] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [x] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).

## Integration and limits

Use the checked 003 parser and source mapping. Capture the old column in
diagnostics/type, then change ReLangTypeChecker, TypeDiagnostics and the CLI
and LSP renderers together. Check the annotation at 1:8 and value at 1:14.
Use LocatedDiagnosticTest and the type-unicode case for supplementary
characters, related locations and CRLF. Follow with WarningPipelineTest,
LspCodeActionMapperTest and ReLangLspSessionTest. Keep the synthetic warning
outside production. Positional and mutation rules begin in 005 and 006.

In the installed extension, inspect help without applying guessed edits.
Remove only a duplicate final semicolon after rechecking the corrected source.
Check IntelliJ delimiter locations separately from TextMate highlighting.
Compare runtime errors with and without a checkpoint and across the serialized
step module. Check no dispatch for a malformed interpolation in CheckReference.
No grammar, new suspension, persisted layout, tag or ABI change is intended.
Durable panic records, effect traces and exhaustiveness depend on later steps.
Run ./gradlew --continue verifyFast verifyAll with the full specification grammar.

## String migration feedback on [PR #38](https://github.com/geomagilles/relang/pull/38)

For the 003 rejection of a physical line break in a quoted string, replace
the generic pair of errors with one RL1000 at the opening quote. Suggest
closing on that line or writing an escaped newline. Test CR, LF, CRLF and
EOF in StringInterpolationTest, the original one-based 1:9 example in
diagnostics/string-line and the LSP range in ReLangDiagnosticsEngineTest.
Keep an invalid escape separate and point at the backslash.
