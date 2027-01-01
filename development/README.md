# ReLang development status

| Question | Current answer |
| --- | --- |
| What is the target? | [ReLang v0.1](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/README.md) at `2f7998c`. The numeric, navigation, absence and recovery updates for 012–015, 019–024, 026, 029, 037, 040–043, 048, 050 and 059–066 target `3195b86`. Record bindings, union aliases and handle inspection target `2c307b3`. For 067–068 use `c3a1ea9`. See the [planning basis](ROADMAP.md#planning-basis). |
| What has been delivered? | Through [036 — Collect a list by input position](versions/036-positional-await/README.md), plus [061 — Unified execution protocol](versions/061-execution-protocol/README.md), [062 — Deterministic transition engine](versions/062-transition-engine/README.md), [063 — Separate relang-runner module](versions/063-runner-module/README.md), [066 — Remove manual checkpoints and handle helpers](versions/066-remove-checkpoint-and-helpers/README.md), [064 — Core and runner in one librelang](versions/064-native-runner/README.md), [065 — Python SDK](versions/065-python-sdk/README.md), [067 — Matching positional names](versions/067-positional-names/README.md), [068 — Compound assignment](versions/068-compound-assignment/README.md), [072 — Trace execution events and commands](versions/072-execution-trace/README.md), [073 — Inspect saved executions without effects](versions/073-state-inspection/README.md), [075 — Require explicit CLI events](versions/075-explicit-cli-events/README.md), [037 — Typed actions and captured delivery policy](versions/037-action-bindings/README.md), [040 — UTC reads and absolute timers](versions/040-durable-clock/README.md), [038 — Reconcile uncertain external outcomes](versions/038-reconciliation/README.md), [039 — HTTP request and business response](versions/039-http-action/README.md), [041 — Durable signals and approval deadlines](versions/041-approval-signals/README.md), [042 — Spawn an isolated named child](versions/042-spawn/README.md), [043 — Competing child deadlines and cancellation](versions/043-child-deadlines/README.md), [044 — Replayable random values](versions/044-replay-random/README.md) and [076 — Define the worker boundary and Lemline reuse](versions/076-worker-boundary/README.md), **Done** |
| What is active? | None |
| Which execution decision applies? | [RFC 008](decisions/008-unified-execution.md) is accepted for 061–063. [RFC 009](decisions/009-native-runner.md) amends the native library dependency for 064. |
| What follows 076? | [077 — Persist worker transactions in SQLite and PostgreSQL](versions/077-worker-storage/README.md). |
| What precedes 045? | [Worker increments 076–088](ROADMAP.md#worker-and-messaging) cover SQLite, PostgreSQL/PGMQ, Kafka and RabbitMQ. |
| How far does the plan go? | [85 increments after 000](ROADMAP.md#reading-the-sequence), through [060 — v0.1 readiness](versions/060-v01-readiness/README.md). |
| Which decisions are pending? | [056–058](ROADMAP.md#decisions-needed-for-full-compensation) need rules for overlapping registrations, winning selections and late child effects. They block full readiness. [074](versions/074-offline-replay/README.md) also requires a reviewed history RFC. |
| Last full verification | [2027-01-01, macOS arm64](versions/076-worker-boundary/verification.md) |
| Current functional compliance | [20 behavior families](COMPLIANCE.md). All required local suites passed. Direct evidence varies by host. |
| Pending native qualification | UNVERIFIED through 088. [076](versions/076-worker-boundary/verification.md#native-qualification). [037–044 passed](versions/044-replay-random/verification.md#native-qualification) on macOS arm64 at `4e5d024`. [075 passed](versions/075-explicit-cli-events/verification.md#native-qualification) on macOS arm64 at `f93c2cd`. [072–073 passed](versions/073-state-inspection/verification.md#combined-native-qualification) on macOS arm64 at `660b8a0`. [026–036 passed on merged 036](versions/036-positional-await/verification.md#combined-native-qualification) on macOS arm64 at `a6a790f`, including the installed wheel and external consumer. |
| Which persistence decisions are pending? | [RFC 027](decisions/027-replay-random.md) accepted after [044](versions/044-replay-random/verification.md). [RFC 026](decisions/026-child-deadlines.md) accepted after [043](versions/043-child-deadlines/verification.md). [RFC 025](decisions/025-spawn.md) accepted after [042](versions/042-spawn/verification.md). [RFC 024](decisions/024-signals.md) accepted after [041](versions/041-approval-signals/verification.md). [RFC 023](decisions/023-http-get.md) accepted after [039](versions/039-http-action/verification.md). [RFC 022](decisions/022-reconciliation.md) accepted after [038](versions/038-reconciliation/verification.md). [RFC 021](decisions/021-step-timers.md) accepted after [040](versions/040-durable-clock/verification.md). [RFC 020](decisions/020-payment-actions.md) accepted after [037](versions/037-action-bindings/verification.md). [RFC 019](decisions/019-positional-await.md) is accepted after [036 recovery checks](versions/036-positional-await/verification.md). [RFC 018](decisions/018-direct-races.md) is accepted after [035 recovery checks](versions/035-direct-races/verification.md). [RFC 017](decisions/017-step-composites.md) is accepted after [034 recovery checks](versions/034-direct-joins/verification.md). [RFC 016](decisions/016-explicit-cancellation.md) is accepted after [033 recovery checks](versions/033-explicit-cancel/verification.md). [RFC 015](decisions/015-catch-success.md) is accepted after [027](versions/027-fallible-defaults/verification.md) recovery and refusal checks. [RFC 014](decisions/014-runtime-failures.md) and the [026 amendment](decisions/010-panic-record.md#absent-optionals-in-026) for `ABSENT_OPTIONAL` are accepted after [026 recovery checks](versions/026-runtime-failures/verification.md). Canonical updates to contracts 08 and 10 remain pending. [RFC 012](decisions/012-ordered-products.md) is accepted after 015 recovery checks. [RFC 010](decisions/010-panic-record.md) is accepted for 013 after passing crash recovery tests. The [023 amendment](decisions/010-panic-record.md#numeric-casts-in-023) adding `INVALID_NUMERIC_CAST` is accepted after recovery checks. The [020 amendment](decisions/010-panic-record.md#list-bounds-in-020) adding `LIST_BOUNDS` is accepted after JVM recovery checks. [RFC 011](decisions/011-immutable-map-snapshots.md) is accepted after 021 JVM recovery checks. Native qualification passed in 025. [RFC 013](decisions/013-transfer-contract.md) is accepted after JVM and native recovery checks. The [024 amendment](decisions/010-panic-record.md#record-decoding-in-024) is accepted after JVM recovery checks. The [RFC 007 recovery amendment](decisions/007-arbitrary-integer-snapshots.md#recovery-amendment-for-013) is accepted. |
| Target coverage | [Partial](COMPLIANCE.md#target-coverage). The register maps 74 validated decisions and 16 governance IDs. The audit assigns 67 decision cases and 55 recovery traces. Overall denominator unknown. |

## Where to look

| Record | Purpose |
| --- | --- |
| [Roadmap](ROADMAP.md) | Increment order, dependencies, status and next selection |
| [Roadmap audit](audits/roadmap-v0.1/1a2bbc0/README.md) | Independent review, migration cases, workflow simulations and verification |
| [Language](LANGUAGE.md) | Current syntax, semantics and limitations |
| [Compliance](COMPLIANCE.md) | Evidence by execution mode and coverage of target requirements |
| [Changelog](CHANGELOG.md) | Delivered behavior grouped by increment and release |
| [Decisions](decisions/README.md) | Implementation choices, rationale and consequences |
| [User documentation](../relang-docs/README.md) | How to use the language |

## Keeping records consistent

The roadmap owns ordering and status. This page summarizes it. Each `versions/NNN-slug/` directory owns
the scope in `README.md`, the work checklist in `plan.md` and the evidence in `verification.md`.
Copy the structure of 000 for a new increment, replacing its content. Keep completed records historical.
Use stable increment IDs in all cross-references. Release tags are independent of these IDs.

Record the target version and full Git commit containing the specification used for each plan.
Keep this pin separate from the revision tested. Identify uncommitted inputs explicitly.
When the target evolves, use `$spec-diff` to assess impact. Record gaps here in development records
and schedule follow-up work without rewriting completed increments or modifying `specs/`.

Use `$dev-status` for a read-only summary. A stale dashboard, missing evidence or later regression
must be reported even if the roadmap says Done.
