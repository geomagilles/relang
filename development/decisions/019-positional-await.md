# RFC 019 — Restore positional list collection

**2026-12-31 · Accepted after independent review, PR 108 review and JVM verification for [036](../versions/036-positional-await/README.md)**

[§6.2 and §9.2 at 2f7998c](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#62-wait-await-and-propagation)
require a single evaluation, independent outcomes and recovery in input
order. A join would propagate an early failure. Replaying a list expression
would repeat effects. Instead, use ordinary single-handle waits over a
retained list and materialize the outcomes once from the original handles.

## Representation

Use module tag ReLang-step/16/truffle-25.6.5.1 for new lowering operations
and resume slots. Worker snapshot 7 retains its existing frame map,
operation table and matching build requirement. Store the original list
with repeated references under $positions and the current zero-based
index under $position. The observed prefix has settled outcomes in the
operation table. Verify handle membership, the prefix, the cursor bounds
and the awaited ID on recovery. Emit no additional operation or command.
A completed collection is ordinary list data. Preserve failures and
cancellations in place.

## Compatibility and rollback

Follow [policy 05](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md)
and [RFC 018](018-direct-races.md). Reject mismatched builds and older
or newer module tags before execution. Deploy runtime, compiler and
bindings together. Keep each store paired with its archived build for
rollback. Never relabel a module. Require tag refusal, invalid continuation
and crash recovery tests before acceptance. Maintainers update
[08](../../specs/v0.1/contracts/08-snapshot-v1.md) and
[10](../../specs/v0.1/contracts/10-runtime-compatibility.md) separately.

## 2026-12-31 JVM evidence

[036 verification](../versions/036-positional-await/verification.md)
covers the repeated alias and reversed failure in both managed codecs
and fresh step loads. StepProgramTest rejects tags 15 and 17 and
preflights the 47 versus 48 scalar join operands inside a list.
StepPositionalTest and DurableWorkerTest reject corrupted positions
and undercounted observations, including a deferred policy change.
RunnerSessionTest confirms a rejected reply leaves the store intact.
Reserve two levels on each active list path before propagating the
deepest requirement through pending joins. Repeated references share
the reservation. Reopen original artifacts with their paired build.
