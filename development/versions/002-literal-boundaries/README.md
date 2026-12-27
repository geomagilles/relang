# 002 — Scalar tokens and explicit conversion to Float

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a`

[§4.1](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#41-values-and-literals) · [§10.2](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#102-strings-and-expressions) · [Grammar](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/ReLangV01.g4)

[ADR 10.2](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/design-decisions.md#adr-102--require-explicit-numeric-conversions)

**Requires** 000

**Inventory** [NUM, VAL, SRC, OPS, SAVE, TYPES](../../LANGUAGE.md)

## Acceptance

- `1_2.5e+0_1` yields 125.0. Preserve the signed minimum with separators and decode a hex byte escape once.
- In a single-expression body reject trailing tokens from misplaced separators or incomplete exponents. Reject unrepresentable integers and malformed byte escapes. Keep `1..2` a range.
- `42` is Int. Both `42.0` and `42e0` are Float. Preserve the type through constant folding even under an expected type.
- `9007199254740993 as Float` rounds to 9007199254740992.0. Convert a computed Int once, suspend after conversion and restore both the original Int and the rounded Float. Reject unsupported casts until their owning step.

## Compatibility and limits

The 000 binding `let as = 3; as` returns 3. Rename the binding and references before reserving `as`. Move the required-slot check for absence forward from 015 so an Int conversion cannot receive `none`. Tightening token boundaries can split old inputs differently. Detect formerly accepted spellings and document repairs before rejection.

## Integration with 001

On the script path, `let m = 7; let __0m = 8; 1__0m` changes from 7 to 8.
A parenthesized `(1__0m)` still fails, now at the complete residual name.
Neither form is a duration literal. Keep `1_0m` as the ten-minute spelling.
A dynamic input or unchecked function result does not prove an Int, even
with an Int annotation. Use RL2022 for unsupported or unproven conversions
and RL2001 at a directly supplied absent value in a required Int binding.
Mixed arithmetic and existing numeric slot rules remain until their owning steps.
