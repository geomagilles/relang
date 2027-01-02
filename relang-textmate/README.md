# ReLang TextMate Grammar

Shared TextMate grammar for ReLang syntax highlighting, used by both VS Code and IntelliJ extensions.

## Overview

This module provides:

- **TextMate Grammar** (`relang.tmLanguage.json`) - Defines syntax highlighting rules
- **Language Configuration** (`language-configuration.json`) - Defines bracket matching, comments, etc.

## Files

```
relang-textmate/
├── syntaxes/
│   └── relang.tmLanguage.json    # TextMate grammar
├── language-configuration.json    # Editor behavior
└── README.md
```

## Grammar Scope

The grammar uses the scope `source.relang` and defines highlighting for:

The [identifier fixture](test/identifiers.re) uses `checkpoint` as a local name
and string interpolation reference. It declares `pending` and `resolved` as
ordinary functions. Both editors use the shared scopes for these identifiers.

### Keywords

| Token | Scope |
|-------|-------|
| `if`, `else`, `while`, `return`, `for`, `in`, `match`, [`wait`](test/wait-await.re), [`await`](test/list-await.re), `catch`, `receive`, `break`, `continue` | `keyword.control.relang` |
| `fn` | `keyword.declaration.function.relang` |
| `let`, `var`, `private`, `const` | `keyword.declaration.relang` |
| `import`, `export`, `from`, alias `as` | `keyword.control.module.relang` |
| Import wildcard `*` | `keyword.operator.wildcard.relang` |
| Module path in `from shop.items` | `entity.name.namespace.relang` |
| `type`, `signal` | `keyword.declaration.type.relang` |

### Type Names

| Token | Scope |
|-------|-------|
| `Int`, `Float`, `Bool`, `String`, `Unit`, `None`, `Bytes`, `Duration`, `Timestamp`, `Json`, `Map`, [`Awaitable`](test/handle-sources.re), `Failure` and its runtime-owned variants and member types | `support.type.relang` |

### Literals

| Token | Scope |
|-------|-------|
| Integers (`42`, `1_000`) | `constant.numeric.integer.relang` |
| Floats (`3.14`, `1e-2`, `1_2.5e+0_1`) | `constant.numeric.float.relang` |
| Durations (`5s`, `100ms`, `2h`, `1_0m`, `10min`) | `constant.numeric.duration.relang` |
| Strings (`"hello"`) | `string.quoted.double.relang` |
| Bytes (`b"\x00\xff"`) | `string.quoted.other.bytes.relang` |
| String interpolation (`$name`, `${expr}`) | `meta.interpolation.relang` |
| Escape sequences (`\n`, `\t`, `\"`, `\$`) | `constant.character.escape.relang` |
| `true`, `false` | `constant.language.boolean.relang` |
| `none`, `unit` | `constant.language.relang` |

Separate digits with a single underscore. In `1__0`, highlighting splits the
integer `1` from the identifier `__0`. Byte strings support hex escapes such as
`b"\x41"`. Invalid escapes use `invalid.illegal.escape.relang`.

Inside strings, `$name` highlights the name as a variable. Braced expressions
can contain nested blocks. Their closing braces stay distinct from the final
interpolation delimiter. Write `\$name` for literal text. Byte strings keep
dollar signs literal.

### Type Declarations

| Pattern | Scope |
|---------|-------|
| `type Name` | type name → `entity.name.type.relang` |
| `type Decision = Approved \| Declined` | `type` → `keyword.declaration.type.relang`, `Decision` → `entity.name.type.relang` |

In the [union example](test/variants.re), each record has its own
`type` declaration. `Approved()` uses the ordinary call scope. The language
server resolves each name independently and checks the union alternatives.

### Identifiers

| Context | Scope |
|---------|-------|
| Function definition (`fn foo(`) | `entity.name.function.relang` |
| Function or method call ([`cancel()`](test/cancel.re), [`concurrency(n)`](test/dispatch-limit.re), [`.map { … }`](test/immediate-map.re), [`filter`, `find`, `any`, `all`](test/immediate-predicates.re), [`reduce`, `sorted`, `sortedBy`](test/fold-sort.re)) | `entity.name.function.call.relang` |
| Variable | `variable.other.relang` |

[Record constructors](test/records.re) use the ordinary call scope, including
named arguments such as `Point(x: 1)`. Braces still delimit declarations,
field bindings such as `let { x } = point` and loop bodies.

A pattern binding such as `rejection: Declined` uses the variable scope.
The language server checks coverage and reports the missing variants.

In the [product fixture](test/products.re), the grammar highlights the alias
declaration `Pair` as a type name, `None` as a built-in type and `none`
as a literal. After a dot, as in `ShellOutputMode.None`, `None` is a member.

### Operators

| Token | Scope |
|-------|-------|
| `+`, `-`, `*`, `/`, `%` and their safe forms `+?`, `-?`, `*?`, `/?`, `%?` | `keyword.operator.arithmetic.relang` |
| `==`, `!=`, `<`, `<=`, `>`, `>=` in [comparisons](test/equality.re) | `keyword.operator.comparison.relang` |
| `signal` and `Update` in [a transferable payload](test/transfer.re) | `keyword.declaration.type.relang` and `entity.name.type.relang` |
| `as`, `as?` in [record decoding](test/record-decoding.re) | `keyword.operator.cast.relang` |
| `as`, `as?` in [numeric casts](test/casts.re) | `keyword.operator.cast.relang` |
| `as!` | `invalid.illegal.cast.relang` |
| `?` in `(T?)?` | `keyword.operator.optional.relang` |
| `?.` in [optional navigation](test/optionals.re) and `?[` in [list access](test/list-access.re) and [map lookup](test/map-access.re) | `keyword.operator.optional-access.relang` |
| `??` in `score as? Int ?? 0` | `keyword.operator.coalesce.relang` |
| Prefix `!` in `!Int` and postfix `!` in [optional unwrapping](test/unwrap.re) such as `item!.count!` | `keyword.operator.bang.relang` |
| `=` and [compound assignments](test/compound-assignment.re) `+=`, `-=`, `*=`, `/=`, `%=` | `keyword.operator.assignment.relang` |
| `is` in [match arms and type tests](test/match.re) | `keyword.operator.type-test.relang` |
| [`and`](test/join.re), [`or`](test/race.re), `not` (including `is not`) | `keyword.operator.logical.relang` |
| `..`, `..=` | `keyword.operator.range.relang` |
| `->` | `keyword.operator.arrow.relang` |
| `&` | `keyword.operator.product.relang` |
| `\|` | `keyword.operator.union.relang` |

### Punctuation

| Token | Scope |
|-------|-------|
| `(`, `)` | `punctuation.section.parens.relang` |
| `{`, `}` | `punctuation.section.block.relang` |
| `[`, `]` | `punctuation.section.brackets.relang` |
| `,` | `punctuation.separator.comma.relang` |
| `:` | `punctuation.separator.colon.relang` |
| `;` | `punctuation.terminator.statement.relang` |
| `.` | `punctuation.accessor.relang` |
| `_` | `constant.language.wildcard.relang` |

## Language configuration and testing

The [configuration](language-configuration.json) defines line comments (`//`),
bracket and quote pairing, interpolation, indentation and folding.

From the repository root, run the tokenizer and copy checks with Node.js 24.

```sh
(cd relang-vscode && npm ci && npm test)
```

The tests load `source.relang` with vscode-textmate and Oniguruma.
Order matters when two patterns match at the same offset. Keep function declarations
ahead of the standalone `fn` keyword and comparison operators ahead of `!`.

After changing the grammar, run the [VS Code](../relang-vscode/README.md#verification)
and [IntelliJ](../relang-intellij/README.md) package and host checks.

The [effects fixture](test/effects.re) checks that `rows()` and the call
in its parameter default use ordinary function call highlighting. The
language server infers which calls can suspend.
