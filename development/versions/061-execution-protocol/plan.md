# 061 — Unified execution protocol

- [x] Verify 012 is complete before implementation. Follow [RFC 008](../../decisions/008-unified-execution.md) and the [acceptance cases](README.md#acceptance).
- [x] Capture StepProgramTest and WorkerLifecycleTest traces before changing adapters. Record unsupported event families per host.
- [x] Map step.proto, resumable_state.proto and runner_journal.proto to the logical contract. Identify missing context, correlation keys, ordering and publication evidence. Obtain review of any necessary allocation amendment before changing persistence.
- [x] Define immutable core types and exhaustive adapter tests for every event and command. Separate rejection, blocked input, evidence-only commit and committed outcome. Verify duplicate and conflicting completions and byte-preserving codec round trips.
- [x] Iterate with `./gradlew :relang-core:test --tests '*.StepProgramTest' --tests '*.WorkerLifecycleTest'`. Add the new focused tests to the same run.
- [ ] On demand via `$native`, round-trip compiled requests through the shared library and check unknown events before dispatch. Record native evidence separately. Require `verifyRelease` for release.
- [ ] Follow [every increment](../../ROADMAP.md#every-increment). Syntax and types stay unchanged, so run parser, diagnostics and editor regressions. Update affected examples, API docs, inventory and both compliance tables with evidence. Run `./gradlew verifyAll` before merge and record revision, outcomes, skips and limitations in [verification](verification.md). Update the dashboard, roadmap and changelog only on verified completion.
