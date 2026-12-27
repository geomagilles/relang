# 002 — Scalar tokens and explicit conversion to Float

- [x] Start from [primitives/minimum](../../../conformance/primitives/minimum/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Compare numeric and byte rules in ReLang.g4 with the pinned fragments. Align Literals and both constant emitters, round-trip boundary bits after restart.
- [x] Migrate `1__0` (10 in 000) to `1_0` before tightening validation. On the script path use `let e = 7; (1e)` to exclude a trailing command. Without parentheses the program can read e. In the pinned module grammar contrast `fn f() = 1e` with `fn f(e: Int): Int { 1e }`. Only the latter permits two statements. Repeat for `1__0` with `__0` bound and `1__0m` with `__0m` bound. Test a newline and space control. Inspect the tokens and compare with 001 in either order. Keep a valid adjacent range as a control.
- [x] Introduce the total Int-to-Float operation at cast precedence. Check `-n as Float` and `a + b as Float` by tree and execution with a Float a and Int b. Identify existing bindings named `as` before reserving it and reject `as!`. Preserve the existing mixed arithmetic controls until 013. Leave narrowing and optional casts to 023.
- [x] Before enabling the cast, reject absence in required slots, including defaults, fields, nested elements, arguments and returns. Preserve `none` in compatible optionals and unions. Move all three RL3001 cases for `let x: Int = none` in ExecutionSemanticsTest (loop, addition and inequality) to compile-time errors at the initializer. Keep dynamic type errors as separate controls. Migrate sentinels to optional types with explicit match arms. Retest the normalized types at 015.
- [x] Require a proven Int at the cast. Reject `let n: Int = none; n as Float`, an invalid default and an unverified call result such as `fn f(): Int { true }` used in a cast. Until 005 checks implicit results and inferred calls, refuse unproven operands before execution. Exercise a computed integer from a known literal expression and a local input. Repeat through forward calls in 005.
- [x] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [x] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).

## Integration order

Build on the verified 001 head. Exercise the lexer, tree and numeric types in
ScalarLiteralTest before checking the widening operation in BytecodeLowering
and the existing numeric path in DurableRoot. Run both GoldenRecoveryTest codecs across a child JVM and inspect
the live integer and rounded Float. Check the same conversion through the native
compiler, external runner and both launchers. No new persisted field is needed.
Run ./gradlew --continue verifyFast and ./gradlew --continue verifyAll, including
the installed editors and the Writerside examples. Recheck 001 residual identifiers.
