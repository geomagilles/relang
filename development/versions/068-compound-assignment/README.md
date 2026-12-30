# 068 — Update mutable locals with compound assignment

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§5.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#51-named-functions) · [§10.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#101-statement-and-brace-boundaries) · [Grammar](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/ReLangV01.g4) · [§4.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#41-values-and-literals) · [§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [UX discussion #91](https://github.com/geomagilles/relang/issues/91)

**Requires** 006, 013, 025

**Inventory** [SRC, BIND, OPS, SAVE, DIAG](../../LANGUAGE.md)

Implement the five statement forms with the same strict arithmetic and assignment checks as their expanded forms. Preserve the original left value across right-side evaluation.

## Acceptance

- Run `adjust()` from the specification and obtain `2`. Cover negative division and remainder, a large exact integer, a valid duration scale and a result incompatible with the binding. Check that the update counts as a write.
- Reject immutable names, parameters, loop bindings, member and index targets, chained assignments, split operators and mixed numeric types. A zero integer divisor panics at `/=` or `%=`. A failure inside the operand keeps its own location.
- [068-R1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/design-decisions.md#integration-checklist) starts `total` at `10`. In the right operand of `total += …`, write `40` to `total` and then suspend on one request. Restart in another process and deliver the same success event carrying `3` twice. Require `13`, one logical request and one final store. Rereading the target would give `43`. In a separate run return `total` early after the inner write. Expect `40` and no outer store.
- Reject `return total += 1`, `return total = 1` and `return let x = 1` on one line. A new statement on the next line after bare `return` remains syntactically valid.
