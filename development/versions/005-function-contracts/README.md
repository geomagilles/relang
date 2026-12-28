# 005 — Typed functions and ordered defaults

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a`

[§5.1](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#51-named-functions) · [§10.1](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#101-statement-and-brace-boundaries) · [Grammar](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/ReLangV01.g4)

[ADR 10.2](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/design-decisions.md#adr-102--require-explicit-numeric-conversions) · [ADR 12.1](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/design-decisions.md#adr-121--use-positional-and-named-arguments-for-construction)

**Requires** 002, 004

**Inventory** [CALL, BIND, SAVE, TYPES, DIAG, HOST](../../LANGUAGE.md)

## Acceptance

- `fn f(a: Int, b: Int = a): Int = b` returns 2 for `f(a: 2)`. Evaluate supplied arguments in textual order before omitted defaults in declaration order.
- Reject duplicate, missing, unknown or misplaced arguments, user overloads and ambiguous built-ins. Filter runtime signatures by names and arity, discard any requiring conversion, then require exactly one static match. Optional parameters without a declared default remain required.
- `fn f(a: Int = 1, b: Int): Int = a + b` accepts `f(b: 2)` and yields 3. Reject `f()` for missing b. Reject `fn f(): Int { true }` at the implicit return.
- Reject an unknown annotation at its declaration. Keep `fn f(): Int { let n = 7 }` consistent with the then-current 000 block value until 007 changes it to unit. Audit fixtures that rely on a false Unit annotation and migrate them before enabling the check.
- For `scale(x: Float)`, accept `scale(42.0)` and `scale(42 as Float)`. Reject `scale(42)`, `scale(x: 42)`, a default of 42 and the reverse mismatches. Reject a Float return annotation on an Int result. Check initializers, reassignments, existing fields and collection elements the same way.
- For `fn pick(a: Int, s: String, b: Int): Int = a`, `pick(1, "x", 2)` returns 1 with one warning. Naming b removes it. Report both positions, parameter names and normalized types. Suggest labels through the last positional argument in source order for review only.

## Compatibility and limits

Untyped parameters already fail with RL2005. Preserve this check. Replace RL2020 for a required parameter after a default with per-parameter binding. Correct mismatched implicit results before enforcing block annotations. In 007 recheck block typing as final statements change to unit.

An annotation must admit a `Failure` returned by the current postfix `!`,
including a Failure produced by an omitted default. Continue using the current
postfix syntax until its own migration. For dynamic host replies, validate an
explicit numeric destination before using the value in subsequent expressions.
Keep the original runtime and bindings available for its existing checkpoints.
See [compatibility and rollout](../../decisions/001-typed-function-and-signal-compatibility.md).

Existing `break` and `continue` branches still transfer control to the loop
without supplying a value to an enclosing `if` or `match` expression. A list inferred
from an empty literal can still be assigned and used at a typed destination.
That destination checks the list's current elements, including after restore.
