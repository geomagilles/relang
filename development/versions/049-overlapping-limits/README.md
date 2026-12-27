# 049 — Combine limits across shared graphs

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76`

[§6.10](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#610-limiting-action-dispatch) · [§6.7](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#67-ownership-cancellation-and-observation) · [§9.2](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation) · [§9.4](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#94-runtime-diagnostics)

**Requires** 043, 048

**Inventory** [WORK, JOIN, HOST, SAVE](../../LANGUAGE.md)

## Acceptance

- Create A, B, C in order. With caps of one on BA and BC, admit A and C, then B only after both slots free. Apply the tightest repeated limit.
- Test a losing branch under a resolved composite and an unrelated wait. A duplicate reply frees nothing. Preserve reservations after successful closure.

## Compatibility and limits

Show limits, occupied slots, waiting IDs, ordinal and all full groups. Distinguish reservations from provider queues. Reject partial reservations on restore.
