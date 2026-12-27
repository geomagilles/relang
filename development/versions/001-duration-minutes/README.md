# 001 — Minute literals and digit separators

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a`

[§4.1](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#41-values-and-literals) · [Grammar](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/ReLangV01.g4)

**Requires** 000

**Inventory** [NUM, DIAG, EDIT](../../LANGUAGE.md)

## Acceptance

- `1m` and `1min` encode 60,000 milliseconds. `1_0m` encodes 600,000. Assert these through Java’s `ReLangDuration.toMillis()`.
- `1ms` remains one millisecond. Reject `153722867280913m` with RL2021 starting at 1:1.

## Compatibility and limits

Lexical and observable change. In 000, `let m = 7; 1m` is two final expressions and returns the Int 7. After this change the result is a Duration. Before upgrading, flag adjacent number and identifier pairs whose tokenization changes. Separate intended statements with a newline (`1` then `m`) or the existing semicolon. Preserve the four existing suffixes and millisecond representation. Keep the matching build for old executions.

## Examples on the 000 entry path

Run each line as a separate program. Expect the displayed result after `Result: `. Offsets below use one-based CLI columns.

| Source | Expected observation |
| --- | --- |
| `0m` | `0h` |
| `1ms` | `1ms`, one token |
| `1m` | `1min`, same as `1min` |
| `1_0min` | `10min`, same as `1_0m` |
| `153722867280912m` | `153722867280912min`, or 9,223,372,036,854,720,000 ms internally |
| `153722867280913m` | RL2021 covering the duration at columns 1–16 inclusive |
| `let m = 7; let __0m = 8; (1__0m)` | Reject the trailing token inside the parentheses. Never form a Duration. Contrast the block control below. |

On the 000 script path a trailing identifier after a function can start another
command. With `m` and `__0m` bound, `fn invalid() = 1__0m` can therefore leave a final read of `m` or `__0m` on that path. Enclose the expression in parentheses to exclude this case. In the pinned
module grammar `fn invalid() = 1__0m` fails without parentheses too. A block
permits adjacent statements. `fn f(__0m: Int): Int { 1__0m }` has two statements,
`1` then `__0m`, and returns its argument. Check this final tokenization when 002
is present. Until then, preserve ordinary integer splitting and the bound `m`
control. Prefer a newline for intentional separation. Record any stricter proposal
as a discrepancy requiring review before changing the language.

For a managed timer, start at a fixed instant, create `timer(1m)`, then await it.
Expect one pending timer with a deadline 60,000 ms later. Restore in another process
and deliver one firing. Compare the result and count with `timer(1min)`.
Use pure duration results for the step library until timer events are supported.
This slice leaves other numeric tokens to 002 and timer semantics to 040.
