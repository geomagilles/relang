# 053 — Correct shared graphs and late successes

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5`

[§6.9](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#69-explicit-compensation) · [§6.10](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#610-limiting-action-dispatch) · [§9.2](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation) · [§9.4](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#94-runtime-diagnostics) · [§10.3](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#103-compiler-and-editor-diagnostics) · [Failure §4.9](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-failures-proposal.md#49-compensation-failures)

**Requires** 043, 050, 052

**Inventory** [JOIN, WORK, HOST, FAIL](../../LANGUAGE.md)

## Acceptance

- A full call on a list or failed join reaches every registered operation once, including all race and selection inputs. Correct known successes immediately and late successes as they arrive.
- Request cancellation of pending registered targets together. Withdraw unsent targets and await actual outcomes for dispatched work. Leave unregistered work untouched. Reconcile unknown sends. A late child report cannot turn FunctionTimedOut into success.

## Compatibility and limits

Show withdrawals, late successes, corrections and uncertainty by ID. Trace uncovered aliases and siblings in warnings. Exclude covered and failed targets. Defer ambiguous cases to 056 and 058.
