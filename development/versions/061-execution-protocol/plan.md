# 061 — Unified execution protocol

- [x] Verify 012 is complete before implementation. Follow [RFC 008](../../decisions/008-unified-execution.md) and the [acceptance cases](README.md#acceptance).
- [x] Capture StepProgramTest and WorkerLifecycleTest traces before changing adapters. Record unsupported event families per host.
- [x] Map step.proto, resumable_state.proto and runner_journal.proto to the logical contract. Identify missing context, correlation keys, ordering and publication evidence. Obtain review of any necessary allocation amendment before changing persistence.
- [x] Define immutable core types and exhaustive adapter tests for every event and command. Separate rejection, blocked input, evidence-only commit and committed outcome. Verify duplicate and conflicting completions and byte-preserving codec round trips.
- [x] Iterate with `./gradlew :relang-core:test --tests '*.StepProgramTest' --tests '*.WorkerLifecycleTest'`. Add the new focused tests to the same run.

## Event time and runner responsibilities

Extend the [acceptance cases](README.md#acceptance) with executable protocol
fixtures for [008](../../decisions/008-unified-execution.md#event-time-and-deadlines).
Keep the current execution paths and wire formats. Model unsupported cases
separately from adapter evidence. Portable timers remain in 040.

- [x] Map root creation, receipt, first emission and firing time on both paths. Document gaps in the journal's accepted reply clock and the managed worker's missing durable event envelope. Specify how the runner saves the event ID, payload and UTC emission timestamp before evaluation. Flag any new stored invariant for review.
- [x] Assert all `now()` reads within one transition equal `event.timestamp`. Vary process clocks across replay, retained-input retry and `correctNext`. Require identical time for the same event. Check a new Resume after a consumed Start uses its own timestamp and preserves root creation time.
- [x] Receive at 13:30 UTC and emit at 14:00. Compare a one-hour timer with an absolute 15:00 timer. Both must produce the same ID and absolute deadline from the same prior state. Check overflow before registration. Verify action timeouts preserve any duration needed for diagnostics.
- [x] Recover at 16:00 on both sides of commit. Replay the original event before commit or restore the registration after commit. Require immediate eligibility, no restarted delay, rejection of early firing and one resolution at the observed firing time despite duplicate delivery. Test delayed emission separately.
- [x] Map each blocker to its detector and runner-owned recovery action. Exercise core limit checks, encoded size exhaustion, invalid deployment deadlines and uncertain delivery. Verify no speculative commands escape. Preserve the prior continuation and apply the correct Start or retained-input rule.
- [x] With two blockers, record a timer win while a send is uncertain. Preserve the winner across restart without resuming guest code or refilling slots. Check cancellation remains available. In a separate trace clear one blocker at a time and advance only once all clear and the wait is ready.
- [x] Record the discrepancy between event time, the pinned `now()` wording and 007's fresh retry clock for maintainer review. Run the new fixtures with ExecutionProtocolTest, StepProtocolTest and ManagedProtocolTest and record results separately from earlier checks.

## Idempotency keys

Add [008 idempotency](../../decisions/008-unified-execution.md#idempotency-keys)
fixtures to the focused protocol suites. Identify gaps in current adapters
and persistence separately from the logical contract.

- [x] Race two distinct starts claiming the same `executionId` in one namespace. Admit only one and reject reassignment after closure. Verify restart and failover preserve the namespace and both IDs.
- [x] Require distinct `eventId` values within one execution across producers and event kinds, including runner-generated events. Allow the same `eventId` in two executions and assert distinct command keys at index zero. With identical local IDs in independent namespaces, verify distinct external keys at a shared provider and stable keys after failover.
- [x] Trace source delivery ID, event ID and consumption evidence across restart. Redeliver before and after commit. Require one pending envelope, the original emission timestamp and one committed transition. Reject conflicting payloads and keep explicit `correctNext` separate. Check distinct events with equal payloads and the same event ID in different executions.
- [x] Derive `(executionId, eventId, commandIndex)` from the final ordered core batch. Test two identical payments, mixed command kinds, cleanup after guest failure and empty results. Restart numbering at zero for a new event. Preserve operation IDs for correlation and give cancellation its own command ID.
- [x] Replay before commit and recover a partially acknowledged batch after commit. Verify keys survive adapter filtering, reordering during delivery, clock changes and retries triggered by later events. Map storage gaps for the original keys and deduplication records. Review any new stored invariant before implementation.
- [x] Deliver each command twice to a recording consumer across restart. Require one effect per key, reject changed content under a committed key and prevent stale registration after release. Simulate a lost acknowledgment with and without provider deduplication. Reuse the original key on authorized retries and retain uncertainty when no safe retry exists.

## Remaining verification

- [x] On demand via `$native`, round-trip compiled requests through the shared library and check unknown events before dispatch. Record native evidence separately. Require `verifyRelease` for release.
- [x] Follow [every increment](../../ROADMAP.md#every-increment). Syntax and types stay unchanged, so run parser, diagnostics and editor regressions. Update affected examples, API docs, inventory and both compliance tables with evidence. Run `./gradlew verifyAll` before merge and record revision, outcomes, skips and limitations in [verification](verification.md). Update the dashboard, roadmap and changelog only on verified completion.
