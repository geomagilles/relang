# 038 — Reconcile uncertain external outcomes

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76`

[§3.3](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#33-resume) · [§9.1](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§9.2](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation) · [§9.3](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#93-policy-visibility) · [§9.4](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#94-runtime-diagnostics)

**Requires** 035, 037

**Inventory** [WORK, HOST, JOIN, SAVE](../../LANGUAGE.md)

## Acceptance

- Lose acknowledgements for two sends. Record a timer winner while `Suspended(OutcomeUnknown)`. Resume once after both IDs resolve, respecting the earlier decision.
- A key, missing record, deadline or cancellation alone permits no unsafe resend. Test late evidence after closure and a stale writer trying to send.

## Compatibility and limits

Keep workflow code paused until uncertainty clears. Continue eligible event recording and defer conflicting matches and replacements for a ready waiter. Retain the existing local replay profile.
