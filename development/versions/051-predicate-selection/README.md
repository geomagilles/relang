# 051 — Select against an evolving snapshot

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a`

[§5.2](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#52-inline-lambdas) · [§6.8](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#68-selecting-from-a-list) · [§9.1](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§9.2](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)

**Requires** 044, 050

**Inventory** [JOIN, CALL, HANDLE, SAVE](../../LANGUAGE.md)

## Acceptance

- `tasks.earliest(2) { not it.isResolved() }` can decide before collection. Wait returns the chosen handles. Await retains their order even when they settle in reverse.
- Reject mutable captures, random reads, suspension, nonlocal return and effects through helpers. Zero skips the predicate. A final shortfall is none even if a captured handle is pending.
- For one pending candidate with a true predicate, `isResolved()` and `data()` before activation do not run the predicate. A dependent wait selects immediately. The decision is then resolved with data still absent. Collecting it may suspend again.
- Race the selection against a timer. The selection can win while participants are pending. Restore the selected IDs and collect two responses in reverse order, keeping the failed member at its accepted position.
- For `s = [a].earliest(1) { not it.isResolved() }` and `j = s and b`, let b succeed first. A dependent wait returns the original pair `(s & b)`. The join is resolved with `data()` still absent. Collecting j suspends on a.

## Compatibility and limits

Preserve first acceptance, including when another captured handle changes. Snapshot reads remain pure. Predicate panic terminates the owner.
