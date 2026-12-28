# 048 — Limit a batch of actions

- [ ] Start from [CheckEvents](../../../experiments/native-runtime/tests/CheckEvents.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Compare the exact limit before narrowing or allocating slots. Use two distinct actions with a provider able to start both. Restore the original limit and memberships and check that neither count wraps to one.
- [ ] Commit distinct uncommitted members and reservations. Refill after caller withdrawals. Hold slots during retries or uncertainty. Warn about provably late calls and possible commit inside map.
- [ ] Drive four requests with a limit of three. Admit A, B and C. Fail B before A returns. D can start once B settles, but a sequential map over existing handles must not run B’s fallback until A returns.
- [ ] Before the first dispatch, validate the entire supported limit configuration. Reject unsupported overlap before publishing the affected commands. On successful closure preserve the cap, occupied slots and pending queue. Check a failed owner sends nothing new.
- [ ] Exercise 045 with a child per row. Preserve each captured index at creation across restart and reject a lambda spawn target. A pending child never consumes the parent’s action budget.
- [ ] Run `./gradlew :relang-native:runnerTest` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
