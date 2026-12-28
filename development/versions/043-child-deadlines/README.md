# 043 — Competing child deadlines and cancellation

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `3195b864788809ef6384afd13fcf26a0c424f2ac`

[§6.7](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#67-ownership-cancellation-and-observation) · [§9.2](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation) · [Failure §4.4](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-failures-proposal.md#44-propagation-across-spawn-boundary-spawn-f)

**Requires** 042

**Inventory** [WORK, FAIL, SAVE](../../LANGUAGE.md)

## Acceptance

- An invalid configured deadline suspends the parent with `InvalidPolicy` before creating a handle or queuing a spawn (§9.3).
- When the deadline wins, commit FunctionTimedOut and a cancellation request together. A late successful child remains visible to describe without changing the parent result.
- When completion wins, ignore the deadline. Deliver duplicate reports and cancellation in both orders. A timer race does not impose a child deadline.
- Until 058, enable deadline policies only on child paths proven unable to leave external effects. Reject an unproven path before dispatch, including effects through helpers, defaults and nested spawns. Keep ordinary spawns usable. Simulate a delayed report from a pure child to exercise a late success.

## Compatibility and limits

Keep deadlines distinct from timers. A timeout before creation blocks stale creation. Responsibility for late child effects is isolated in 058.
