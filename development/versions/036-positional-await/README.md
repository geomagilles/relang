# 036 — Collect a list by input position

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a`

[§6.1](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#61-effect-boundary) · [§6.2](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#62-wait-await-and-propagation) · [§9.2](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)

**Requires** 032, 033

**Inventory** [LIST, HANDLE, FAIL, STEP](../../LANGUAGE.md)

## Acceptance

- `await [a, a, b]` yields three outcomes even when b fails first. Only two requests are created. Failures and cancellations remain in their positions.
- In a separate run, call `a.cancel()` before dispatch under [§6.7](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#67-ownership-cancellation-and-observation). Both aliases collect the same `ActionCanceled` and `b` keeps its own result.
- A typed empty list resolves to `[]` immediately. No outer failure or recursive collection of handles inside successful business data.

## Compatibility and limits

Widen mixed successes and visible sources independently. Any hidden source hides the merged source. Preserve original aliases, registrations and identities. Require unwrapping optional handles first.
