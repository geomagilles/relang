# ReLang IntelliJ plugin

The plugin registers `.re` and `.relang` files through IntelliJ's bundled TextMate plugin.
It supplies the [shared grammar](../relang-textmate/README.md), reports unmatched
delimiters and folds multiline blocks. The editor ignores delimiters inside
line comments and quoted literals.

## Building and testing

From the repository root, run

```sh
./gradlew :relang-intellij:buildPlugin :relang-intellij:test
```

The build targets IntelliJ IDEA Community 2024.3.7.1 and needs a Java 21 toolchain.
The test loads the plugin JAR from the unpacked ZIP and runs in the IntelliJ platform test application with TextMate enabled.
It checks import and re-export aliases, module paths, list loop keywords, minus signs across lines, safe arithmetic, `Int.parse`, durations, numbers, byte escapes, casts and interpolation scopes and offsets
in `.re` and `.relang` files. Separate cases check nested braces and UTF-16 offsets after an emoji.
The [handle example](../relang-textmate/test/handle-sources.re)
checks the `Awaitable` type name, identity operators and recovery from
a missing closing parenthesis. The language server checks source types.
The [selection example](../relang-textmate/test/wait-await.re) checks
both control keywords in `await wait alarm` and the local diagnostic for an
unfinished `wait (alarm`.
The [list collection example](../relang-textmate/test/list-await.re)
checks `Awaitable` and `await` highlighting and recovery from an unfinished list.
The [race example](../relang-textmate/test/race.re) checks `or`, `wait` and
`await` and recovery after closing the parentheses around a race.
The [join example](../relang-textmate/test/join.re) checks highlighting
for `and`, `wait` and `await` and recovery from an unfinished pair.
The [cancellation example](../relang-textmate/test/cancel.re) checks that
both calls to `cancel` use method highlighting and that closing the
parenthesis clears the local diagnostic.
The [batch limit](../relang-textmate/test/dispatch-limit.re) checks
method highlighting and the closing parenthesis. The syntax plugin
leaves late-limit warnings to the compiler.

The [fold and sort example](../relang-textmate/test/fold-sort.re) checks
method highlighting for `reduce`, `sorted` and `sortedBy`. Closing the
key selector clears the local delimiter error. Type checks and sequential
request warnings require the language server.
The [predicate example](../relang-textmate/test/immediate-predicates.re)
checks method highlighting for `filter`, `find`, `any` and `all` and
the local diagnostic for an unfinished body. Connect the language server
to check the predicate's result type and see sequential request warnings.
The [sequential map example](../relang-textmate/test/immediate-map.re)
checks method highlighting for `map` before a brace and recovery after
closing the body. Warning `RL2031` for sequential requests requires the
language server.
The [compound assignment fixture](../relang-textmate/test/compound-assignment.re)
checks that each update operator forms one token next to a variable and a number.
The [record fixture](../relang-textmate/test/records.re) checks
constructor calls and field bindings in local declarations and loops.
The [record and lambda fixture](../relang-textmate/test/record-fields.re)
also checks braces beside a constructor and a binding in a match arm.
The [match fixture](../relang-textmate/test/match.re) checks `is not`, `is`
in an arm, the typed binding and the arm arrow. This local scope test uses
`ok` in place of the emoji for the offset limitation described below.
The [effects fixture](../relang-textmate/test/effects.re) checks ordinary
call highlighting for `rows()` and its default helper. Hover information
and inlay hints for suspension and inferred collections require a separate
language client with the corresponding LSP capabilities.
The [unwrap fixture](../relang-textmate/test/unwrap.re) checks both
postfix operators in `item!.count!` and the prefix of `!Int?`. The LSP
server can check whether an operand actually admits absence.

The [optional access fixture](../relang-textmate/test/optionals.re) uses
the same substitution and checks distinct scopes for `?`, `?.`, `as?` and `??`.
The [fallible result fixture](../relang-textmate/test/fallible.re) checks
`!Int`, `await`, `catch return` and the handler binding `problem`. The local annotator marks the unmatched parenthesis
in `read(42) catch (0` until you close it.
The [failure fixture](../relang-textmate/test/failures.re) checks type
highlighting for `Failure`, `AndFailed` and `FailureMeta`.
The [transfer fixture](../relang-textmate/test/transfer.re) checks the
`signal` keyword, the declared name `Update` and the item type in `[Int]`.
The [record decoding fixture](../relang-textmate/test/record-decoding.re)
checks the `Json` type and the cast operators in `raw as? User` and `raw as User`.
The [comparison fixture](../relang-textmate/test/equality.re) checks all six
comparison operators and both explicit conversions beside a comparison.
The [list fixture](../relang-textmate/test/list-access.re) checks `?[` as
a single operator alongside strict brackets, `..` and `..=`. In the unfinished
edit `items?[0`, the local annotator marks the opening bracket until you type `]`.
The [diagnostic fixture](../conformance/diagnostics/type-unicode/program.re)
checks the type scope and the exact range of a delimiter typed after an emoji.
The editor normalizes CRLF to LF. A [nested expression](../conformance/diagnostics/interpolation-effect/program.re)
checks the invalid token scope on `@`. These checks use the local grammar and annotator.
The test also opens a valid `if` expression, types an unmatched delimiter,
corrects the edit and checks folding around strings and comments.

Use `./gradlew :relang-intellij:runIde` for interactive testing.
For installation, choose **Settings → Plugins → Install Plugin from Disk** and
select the ZIP under `relang-intellij/build/distributions/`. Enable TextMate Bundles.

## Highlighting after emoji

IntelliJ IDEA 2024.3.7.1's bundled TextMate lexer can skip nearby tokens after
a character outside the Unicode basic multilingual plane. For example, in
`"😀$n = ${if true { n } else { 0 }}"` the first closing brace can appear as
plain interpolation text. The IDE counts each UTF-16 surrogate separately
when converting offsets to UTF-8 bytes. This affects highlighting only.
The plugin tests check nested braces without an emoji and check the exact
offsets of `$n` and `${  n  }` with an emoji on the same line.

In the diagnostic fixture, IDEA reports the start of the `Int` token at
offset 32 instead of 33 after newline normalization. The tests replace
`😀` with `ok` for the TextMate checks on `Int` and `@`, preserving both
UTF-16 offsets. The delimiter checks use the original emoji in both files.
The record and lambda fixture uses the same substitution for local token
checks. The LSP and VS Code tests use the original emoji.

## Optional language server

The plugin has no built-in LSP client. A separate client such as LSP4IJ requires
manual configuration for `.re` and `.relang` files and the [ReLang TCP server](../relang-lsp/README.md)
at `127.0.0.1:8123`. The plugin tests cover local editor features only.
The [variant fixture](../relang-textmate/test/variants.re) checks highlighting
of `type`, the union alias, the separator and a constructor call.
Variant completion requires a configured language client.

## Map access

The [map example](../relang-textmate/test/map-access.re) checks highlighting of `Map`, `?[`, `?.` and `??` in the installed plugin.
