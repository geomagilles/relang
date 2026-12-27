# 039 — HTTP request and business response

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a`

[§6.1](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#61-effect-boundary) · [§7.2](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#72-business-and-infrastructure-outcomes) · [§11](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#11-short-canonical-example) · [Failure §3](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-failures-proposal.md#3-action-families-language-level)

**Requires** 038

**Inventory** [WORK, VAL, FAIL, HOST](../../LANGUAGE.md)

## Acceptance

- Against a deterministic local binding, `await http.get(url)` produces a typed HttpResponse. For the selected guide binding a final 404 produces HttpStatus through the typed family error. Contrast the explicit payment adapter in 037 that maps known declines to data.
- Distinguish invalid inputs, family errors, enforced deadline and an uncertain response. Replay a recorded success without another logical GET.

## Compatibility and limits

The HTTP guide informs the fixture. Provider-specific authentication, streaming and every possible client generator are outside this example’s promise.
