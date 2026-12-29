# 016 — Constructor calls and field defaults

- [x] Start from [types/record](../../../conformance/types/record/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Replace constructor expressions in the production grammar with calls. Remove lookup-dependent brace parsing. Bind calls to fields by declaration position or label. Eliminate shorthand initializers. Evaluate supplied fields once in source order then defaults in declaration order. Suspend between them and compare restored field names.
- [x] Migrate UserTypeTest, existing signal and variant sources, docs, editor snippets and host fixtures by name. Test qualified calls and imported aliases. Check that the step consumer and compiled program see unchanged field names regardless of source order. Reject a failure variant as a user constructor when runtime ownership lands in 026.
- [x] Supply fields in reverse declaration order, suspend in argument two, then again in a missing field default. Record each effect once, preserve earlier typed values and resume the next default by declaration order. Repeat the warning test with two AccountId fields and a distinct PaymentId control.
- [x] Confirm the RL2011 brace scan is absent in LspQuickFixSuggester and replace the old fixture. With `User(name: s)` missing age before `if ok { work() }`, require no insertion into the block or guessed value. Check wire and installed VSIX behavior with adjacent lambdas and arm bindings. On valid calls reparse the suggested labels against the same signature and verify unchanged evaluation.
- [x] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [x] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
