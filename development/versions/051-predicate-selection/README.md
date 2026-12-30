# 051 — Select against an evolving snapshot

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8`

[§5.2](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#52-inline-lambdas) · [§6.8](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#68-selecting-from-a-list) · [§9.1](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§9.2](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)

**Requires** 044, 050

**Inventory** [JOIN, CALL, HANDLE, SAVE](../../LANGUAGE.md)

## Acceptance

- `tasks.earliest(2) { not it.isResolved() }` can decide before collection. Wait returns the chosen handles. Await retains their order even when they settle in reverse.
- Reject mutable captures, random reads, suspension, nonlocal return and effects through helpers. Zero skips the predicate. A final shortfall is none even if a captured handle is pending.
- For one pending candidate with a true predicate, `isResolved()` and `value()` before activation do not run the predicate. A dependent wait selects immediately. The decision is then resolved with its value still absent. Collecting it may suspend again.
- Race the selection against a timer. The selection can win while participants are pending. Restore the selected IDs and collect two responses in reverse order, keeping the failed member at its accepted position.
- For `s = [a].earliest(1) { not it.isResolved() }` and `j = s and b`, let b succeed first. A dependent wait returns the original pair `(s & b)`. The join is resolved with `value()` still absent. Collecting j suspends on a.

## Compatibility and limits

Preserve first acceptance, including when another captured handle changes. Snapshot reads remain pure. Predicate panic terminates the owner.
