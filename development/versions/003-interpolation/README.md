# 003 — Checked string interpolation

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76`

[§10.2](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#102-strings-and-expressions) · [Grammar](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/ReLangV01.g4)

**Requires** 000

**Inventory** [VAL, SRC, SAVE](../../LANGUAGE.md)

## Acceptance

- With `n = 2`, `"$n = ${1 + 1}"` yields `"2 = 2"`. Escape a dollar and balance a block inside braces.
- Reject a stray dollar, empty braces, nested quoted strings and `"${1+}"`. Map errors back to the original string after a non-BMP character.
- The 000 program `let x = 1; "$x"` yields the literal `$x`. After migration `"\$x"` must preserve that text, while `"$x"` interpolates 1.

## Compatibility and limits

Escape literal dollars in migrated strings. Leave byte literals and constant restrictions separate.
