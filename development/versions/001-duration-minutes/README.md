# 001 — Minute literals and digit separators

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76`

[§4.1](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#41-values-and-literals) · [Grammar](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/ReLangV01.g4)

**Requires** 000

**Inventory** [NUM, DIAG, EDIT](../../LANGUAGE.md)

## Acceptance

- `1m` and `1min` both yield `60000ms`. `1_0m` yields `600000ms`.
- `1ms` remains one millisecond. Reject `153722867280913m` with RL2021 starting at 1:1.

## Compatibility and limits

Additive. Check adjacency to identifiers and retain all four existing suffixes. No change to Duration storage.

## Examples on the 000 entry path

Run each line as a separate program. Offsets below use one-based CLI columns.

| Source | Expected observation |
| --- | --- |
| `0m` | `0ms` |
| `1ms` | `1ms`, one token |
| `1_0min` | `600000ms`, same as `1_0m` |
| `153722867280912m` | `9223372036854720000ms`, largest representable whole minute |
| `153722867280913m` | RL2021 covering the duration at columns 1–16 inclusive |
| `1__0m` | Reject the misplaced separator at the first invalid digit boundary. No evaluation. |

For a managed timer, start at a fixed instant, create `timer(1m)`, then await it.
Expect one pending timer with a deadline 60,000 ms later. Restore in another process
and deliver one firing. Compare the result and count with `timer(1min)`.
Use pure duration results for the step library until timer events are supported.
This slice leaves other numeric tokens to 002 and timer semantics to 040.
