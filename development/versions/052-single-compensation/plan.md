# 052 — Correct one registered success

- [ ] Start from [GoldenRecoveryTest](../../../relang-runner/src/test/java/com/relang/nodes/GoldenRecoveryTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Persist handler and immutable inputs before dispatch. Commit a correction once and wait durably for its result. Restore through an alias after the registering helper returns.
- [ ] Initially admit a single registration on a primitive with a single corrective handle. Reject unsupported composite registrations before effects. Confirm the warning reaches an implicit failure return via an alias, skips a failed primitive and stays silent on success.
- [ ] Contrast registration with creation against later registration after a committed dispatch. Later registration cannot protect an earlier send retroactively. Crash after refund dispatch but before recording a reply. Reconcile under its original ID, then retry compensation through an alias with no second refund.
- [ ] A single correction may itself be an and handle. Warn immediately about its one decisive cause even through an alias or helper. A product result alone warrants no warning. Repeat for lists in 055.
- [ ] For coverage warnings, compare explicit failure returns, catch return and implicit returns. Include the registration location. Suppress the warning for already corrected work, failed primitives and a successful business decline.
- [ ] Complete golden line 69 with a registered confirmation handler left unused at Completed. Crash before and after the discarded notification send. Reconcile without invoking the handler or advancing the closed parent.
- [ ] Supply the handler half of decision example 25. Permit a local accumulator inside the corrective handler and its nested map, reject captured mutable bindings and preserve an immutable copy. The corresponding predicate control belongs to 051.
- [ ] Cancel a pending registered target through explicit compensation. Check compensation as the effective reason on the live cancellation, distinct from a request that loses to success.
- [ ] Reuse the child from 042. Reject a corrective spawn with a suspending omitted default in the registering execution. Accept the spawn when the caller supplies that argument explicitly, even if the child body suspends. Verify the parent queues exactly one corrective child.
- [ ] Run `./gradlew :relang-runner:test --tests '*.GoldenRecoveryTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
