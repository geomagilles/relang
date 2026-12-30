# 067 — Recognize matching positional names

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§10.3](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#103-compiler-and-editor-diagnostics) · [§5.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#51-named-functions) · [UX discussion #91](https://github.com/geomagilles/relang/issues/91)

**Requires** 005, 016, 025

**Inventory** [CALL, DATA, DIAG, EDIT](../../LANGUAGE.md)

Implement [#90](https://github.com/geomagilles/relang/issues/90) without changing binding, evaluation or the syntax of arguments. Preserve the existing choice of labels for review.

## Acceptance

- With `type Centimes = Int` and parameters `prix: Centimes, quantite: Int`, accept `ligne(prix, quantite)` silently. Warn once for swapped names, `prix, q`, `Prix, quantite`, `(prix), quantite`, a field access or two literals. Explicit labels stay silent.
- Check nonadjacent positions and two repeated groups. In `f(x, a, y, other)` for `(x: Int, a: String, y: Int, b: String)`, flag 2 and 4 and suggest labels for positions 2 through 4 in order.
- Exclude receivers, named arguments and omitted defaults. Require a known name for each exemption. A failed call keeps its primary diagnostic. Preserve the value and order of calls with effects.
