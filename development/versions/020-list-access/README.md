# 020 — List construction, indexing and slices

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `f46a8185358809e9bab17a0146d4a2379bd40b20`

[§4.3](https://github.com/geomagilles/relang/blob/f46a8185358809e9bab17a0146d4a2379bd40b20/specs/v0.1/relang-spec-v0.1-canonique.md#43-collections) · [§10.2](https://github.com/geomagilles/relang/blob/f46a8185358809e9bab17a0146d4a2379bd40b20/specs/v0.1/relang-spec-v0.1-canonique.md#102-strings-and-expressions) · [Grammar](https://github.com/geomagilles/relang/blob/f46a8185358809e9bab17a0146d4a2379bd40b20/specs/v0.1/ReLangV01.g4)

[§5.1 Evaluation order](https://github.com/geomagilles/relang/blob/f46a8185358809e9bab17a0146d4a2379bd40b20/specs/v0.1/relang-spec-v0.1-canonique.md#51-named-functions) · [§10.1 Line boundaries](https://github.com/geomagilles/relang/blob/f46a8185358809e9bab17a0146d4a2379bd40b20/specs/v0.1/relang-spec-v0.1-canonique.md#101-statement-and-brace-boundaries) · [ADR 3c.2.3](https://github.com/geomagilles/relang/blob/f46a8185358809e9bab17a0146d4a2379bd40b20/specs/v0.1/design-decisions.md#adr-3c23--mark-optional-access-at-the-opening-bracket) · [ADR 3c.2.6](https://github.com/geomagilles/relang/blob/f46a8185358809e9bab17a0146d4a2379bd40b20/specs/v0.1/design-decisions.md#adr-3c26--compose-optional-navigation-steps) · [ADR 14.1](https://github.com/geomagilles/relang/blob/f46a8185358809e9bab17a0146d4a2379bd40b20/specs/v0.1/design-decisions.md#adr-141--classify-source-changes-independently-of-resume-compatibility)

**Requires** 013, 019

**Inventory** [LIST, OPS, SAVE](../../LANGUAGE.md)

## Acceptance

- `[10, 20][-1]` yields 20. Test inclusive, exclusive and open bounds, typed empty lists, immutable append and source order.
- For `[T]` or `[T]?`, `items?[i]` yields `T?` and `items?[a..b]` yields `[T]?`. Accept `Int` and `Int?` selectors. An absent supplied selector or invalid position yields `none`. Omitted bounds keep their defaults. Check `[10, 20]?[-1]` → `20`, `[10, 20]?[..1]` → `[10]` and `[10, 20]?[0..=1]` → `[10, 20]`.
- Strict access requires a present list and present integer selectors. An invalid strict index or slice panics. For a list of optional records, `items[i]?.name` still panics on a bad index while `items?[i]?.name` yields `none`. In `matrix?[i]?[j]`, an absent row skips `j`.
- Evaluate the receiver once. In `items?[readIndex()]`, an absent list skips the call entirely. A present empty list calls it once and yields `none` for any returned integer. A panic in the call still panics.
- In `items?[lo()..hi()]`, an absent list skips both calls. Otherwise evaluate both once in order, even when `lo()` returns `none`. Panic or early return stops evaluation. Type-check skipped selectors and reject `items?["bad"]` at the string literal even for an absent list.
- Verify `xs` followed by `[1]` on a new line produces a separate list expression. Preserve same-line indexing and check a multiline leading dot after an index.

## Compatibility and limits

[PR #47](https://github.com/geomagilles/relang/pull/47) supersedes the earlier draft spellings `items[i]?` and `items[a..b]?`. Reject the trailing `?` in both. Preserve `[T]?` in type syntax. To retain eager effects when migrating examples, bind the receiver first, then each selector in order before access. No snapshot format change is expected. Keep exact-build resume checks.

This scope supersedes the [historical recovery check for 020](../../audits/roadmap-v0.1/1a2bbc0/dependencies.md#before-and-after-each-increment). An absent list skips both bounds, so neither can suspend. Test recovery with a present list by suspending in `hi()` after `lo()` returns `none`.

**Open map coverage gap.** [021](../021-map-json/README.md) still targets `2f7998c` and omits `m?[k]`. Before starting 021, update its pin to `f46a818`, add 020 as a prerequisite for `?[` and cover optional map lookup under §4.3. An absent map skips the key expression. On a present map, test absent and missing keys and resume inside the key expression without repeating effects. List tests in 020 cannot establish map coverage.

Do not change range-loop bounds. Confirm edge and empty-slice semantics with the pinned guides before adding optimizations.
