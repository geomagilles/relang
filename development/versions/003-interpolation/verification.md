# 003 — Verification

## 2026-12-27 — Migration and independent review

Based on [002](../002-literal-boundaries/verification.md) at
`9eb5c8e654db6a07d91eefe3c3408a85570c1115` during review. The verified
[000 baseline](../000-baseline/verification.md) satisfies the prerequisite.
No drift under specs from the [scope pin](README.md). Local macOS arm64,
GraalVM Community 25.6.5.1, JDK 21 toolchain, Node 24.22.1 and npm 11.19.1.

Before this change the installed launcher returned the text `$x` even with x
bound. It accepted a stray dollar and silently dropped the @ in the lexer
fixture. Malformed expressions highlighted the entire string. The 003
launcher passed all 81 shared cases, including 15 new ones. Use an escaped
dollar for literal text and escaped line breaks for the former multiline input.
The CLI now converts ANTLR positions to the same UTF-16 columns as the LSP.

Independent reviews covered semantics, migration, core and runtime, recovery,
hosts, editor behavior, examples and test discovery. They found raw CR/LF,
lookahead obscuring earlier errors, truncated frames after Unicode separators,
short ranges across whitespace and highlighting gaps. Updated the grammar,
first-error selection, ranges, and editor scopes with regressions.
An LSP fixture had a raw newline in a quoted string. Migrated it to escaped
text inside a multiline function and retained the edit application check.
The updated LSP, StringInterpolationTest and both fresh-process recovery
tests passed in the focused Gradle run.

No new opcode, suspension site, persisted field, runtime tag or ABI. The checker
retains parsed expressions and existing string lowering saves the running prefix.
The previous build remains the fallback for executions started with the old syntax.
Byte strings are separate. Module constants and literal keys are outside this scope.

## 2026-12-28 — Integrated verification

Reapplied the reviewed implementation above the 002 fixes at
`5ef5ba72b4b27744d87c92c5e06fea61ad63208e`. Independent inspection confirmed
both migration sections and both checker changes. The 524 inputs by the
[000 method](../000-baseline/verification.md) had SHA-256
`cfd5b8bb4e6b86c8fed43c9263eb3fe1fae23b06ec499ea90322484fbe4663d4`
before and after testing. Only development records changed afterwards.

On the same host, ./gradlew --continue verifyFast verifyAll passed in 8m44s,
70 tasks executed and 22 reused. Both file launchers passed 82 cases,
including types/optional-family. All 1,575 JUnit executions passed with
no skips or errors in module build/test-results (core 1,467, native bytecode
14, compiler 19, docs 36, IntelliJ 8, LSP 12, native 19). The Kotlin guard
and disabled searchable options tasks were skipped. Writerside passed 181
inspections. The native compiler built interpolated, which printed 2 = 2.
CheckReference rejected malformed interpolation before dispatch and the
external runner matched both event orders and restart checks.

The original combined IntelliJ scope test exposed a limitation of the bundled
2024.3.7.1 TextMate lexer. It can miss nearby tokens after a supplementary
character. See [the reproduction](../../../relang-intellij/README.md).
The host verifies nesting and offsets after an emoji in separate fixtures.
Both npm tokenizer tests and the installed VSIX passed. CLI and LSP agree
on the invalid @ at UTF-16 column 7. IntelliJ has no semantic LSP client.
