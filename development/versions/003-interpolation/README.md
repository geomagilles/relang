# 003 — Checked string interpolation

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a`

[§10.2](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#102-strings-and-expressions) · [Grammar](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/ReLangV01.g4)

**Requires** 000

**Inventory** [VAL, SRC, SAVE](../../LANGUAGE.md)

## Acceptance

- With `n = 2`, `"$n = ${1 + 1}"` yields `"2 = 2"`. Escape a dollar and balance a block inside braces.
- Reject a stray dollar, empty braces, nested quoted strings and `"${1+}"`. Map errors back to the original string after a non-BMP character.
- The 000 program `let x = 1; "$x"` yields the literal `$x`. After migration `"\$x"` must preserve that text, while `"$x"` interpolates 1.

## Compatibility and limits

Escape literal dollars in migrated strings. Leave byte literals and constant restrictions separate.

## Host and migration cases

The 002 lexer accepted raw line breaks. The pinned TEXT fragment excludes CR and LF.
Use escaped line breaks. Keep Unicode line separators inside the text.
A short interpolation needs an ASCII identifier, excluding reserved words.
Reject skipped characters, trailing tokens and incomplete expressions at their
original locations. In particular, the invalid @ after an emoji in the shared
lexer case is at one-based UTF-16 column 7. A file with an invalid interpolation
must create no commands, even when its embedded call would dispatch.
