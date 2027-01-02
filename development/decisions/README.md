# Implementation decisions

[ADR 09](09-interpreter.md) records the interpreter choice and rollback procedure.

- [001 — Typed function and signal compatibility](001-typed-function-and-signal-compatibility.md) (accepted 2026-12-28)
- [002 — Named entry contracts](002-named-entry-contracts.md) (accepted 2026-12-28)
- [003 — Linked module bundles](003-linked-module-bundles.md) (accepted 2026-12-28)
- [004 — Matching-build recovery](004-matching-build.md) (accepted 2026-12-28)
- [005 — Atomic event commits](005-event-commit.md) (accepted 2026-12-28)
- [006 — Execution lifecycle](006-execution-lifecycle.md) (accepted 2026-12-28)
- [008 — Unified execution and a separate relang-runner](008-unified-execution.md) (accepted 2026-12-28, increments 061–063)
- [009 — Native managed ABI](009-native-runner.md) (accepted 2026-12-29, increments 064 and 065)

Use a numbered `NNN-slug.md` for a consequential implementation decision. Record the date, status,
affected increments, constraints, alternatives, decision, consequences and verification or rollback
strategy. Link superseded decisions. Keep proposals clearly marked until accepted.

Reference the governing specification by revision and section. Record discrepancies as open questions.
An implementation decision does not change the target language.

## Snapshot and runtime compatibility RFCs

- [RFC 007 — Exact integer snapshots and resource limits](007-arbitrary-integer-snapshots.md) (accepted 2026-12-28, [recovery amendment accepted 2026-12-28](007-arbitrary-integer-snapshots.md#recovery-amendment-for-013))

- [RFC 010 — Terminal panic and retained host diagnostics](010-panic-record.md) (accepted 2026-12-29 for 013 after [crash recovery verification](../versions/013-integer-panic/verification.md)). The [023 amendment](010-panic-record.md#numeric-casts-in-023) adding `INVALID_NUMERIC_CAST` was accepted after [recovery checks](../versions/023-numeric-casts/verification.md). The [020 amendment](010-panic-record.md#list-bounds-in-020) adding `LIST_BOUNDS` was accepted after [JVM recovery checks](../versions/020-list-access/verification.md).

The [024 amendment](010-panic-record.md#record-decoding-in-024) adds a bounded diagnostic for failed record casts, accepted after [024 JVM recovery checks](../versions/024-record-decoding/verification.md).

- [RFC 011 — Immutable map snapshots](011-immutable-map-snapshots.md) (revised allocations accepted by delegation after 021 JVM recovery checks)
- [RFC 012 — Ordered product snapshots](012-ordered-products.md) (accepted 2026-12-29 after 015 recovery verification)

- [RFC 013 — Transfer contracts in compiled programs](013-transfer-contract.md) (025, accepted by delegation after [recovery checks](../versions/025-transfer-boundary/verification.md))

The [RFC 013 declaration amendment](013-transfer-contract.md#declaration-metadata-amendment) reserves the empty parent slot and restricts declaration kinds after the 017 syntax change.

- [RFC 014 — Runtime failures and composite operands](014-runtime-failures.md) (accepted 2026-12-30 with the [010 amendment](010-panic-record.md#absent-optionals-in-026) after [026 verification](../versions/026-runtime-failures/verification.md))

- [RFC 015 — Successful opaque replies](015-catch-success.md) (accepted 2026-12-30 after [027 verification](../versions/027-fallible-defaults/verification.md))

- [RFC 016 — Explicit cancellation across recovery](016-explicit-cancellation.md) (accepted 2026-12-31 after [033 recovery verification](../versions/033-explicit-cancel/verification.md))

- [RFC 017 — Preserve direct joins in step execution](017-step-composites.md) (accepted for 034)
- [RFC 018 — Keep direct race decisions through recovery](018-direct-races.md) (accepted for 035)
- [RFC 019 — Restore positional list collection](019-positional-await.md) (accepted for 036)

- [RFC 020 — Pin linked payment actions](020-payment-actions.md) (accepted for 037)
- [RFC 021 — Persist explicit step timers](021-step-timers.md) (accepted for 040)
- [RFC 022 — Reconcile uncertain attempts](022-reconciliation.md) (accepted for 038)
- [RFC 023 — Bind deterministic HTTP GET](023-http-get.md) (accepted for 039)
- [RFC 024 — Durable step signals](024-signals.md) (accepted for 041)
- [RFC 025 — Named child executions](025-spawn.md) (accepted for 042)
- [RFC 026 — Child deadlines](026-child-deadlines.md) (accepted for 043)
- [RFC 027 — Replayable random draws](027-replay-random.md) (accepted for 044)

- [RFC 028 — Worker database transactions](028-worker-storage.md) (accepted for 077)

- [RFC 029 — Worker delivery envelope](029-delivery-envelope.md) (accepted for 078)
- [RFC 030 — SQLite queue storage](030-sqlite-queue.md) (accepted for 079)
- [RFC 031 — PGMQ delivery](031-pgmq-delivery.md) (accepted for 080)
- [RFC 032 — Kafka delivery](032-kafka-delivery.md) (accepted for 081)
- [RFC 033 — RabbitMQ delivery](033-rabbit-delivery.md) (accepted for 082)
- [RFC 034 — Worker transitions](034-worker-transitions.md) (accepted for 083)
- [RFC 035 — Worker timers and deadline ticks](035-worker-timers.md) (accepted for 084)
- [RFC 036 — Durable runner attempts](036-worker-actions.md) (accepted for 085)
- [RFC 037 — Serialize spawn creation and cancellation](037-worker-children.md) (accepted for 086)
- [RFC 038 — Separate durable signal acceptance from matching](038-worker-signals.md) (accepted for 087)

- [RFC 039 — Dispatch limits](039-dispatch-limits.md) (accepted for 048)

Draft new RFCs and proposed amendments to contracts 08 and 10 here as numbered decisions.
Link the affected contract and revision, the implementation increment and the
[snapshot policy](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md). Describe the exact
schema or invariant change, migration, fallback or explicit rejection, rollout and rollback.
Include concrete passing backward, forward and crash recovery tests and link the reviewed RFC in
the implementation PR. A draft cannot satisfy the policy's pre-merge review requirement.

Maintainers update canonical governance files in a separate specification PR on explicit request.
Link that work when a runtime tag or contract changes. Keep implementation-facing READMEs accurate
for the delivered revision and flag discrepancies while the canonical update is pending.

## Earlier implementation guidance

- [Snapshot RFC policy](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md)
- [Diagnostic quality](06-diagnostic-quality-playbook.md) and [parser diagnostics](07-parser-diagnostic-flow.md)
- [Interpreter decision](09-interpreter.md) and [migration evidence](../history/bytecode-dsl-migration.md)
