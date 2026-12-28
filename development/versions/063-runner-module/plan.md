# 063 — Separate relang-runner module

- [ ] Verify 062 is complete before implementation. Follow [RFC 008](../../decisions/008-unified-execution.md) and the [acceptance cases](README.md#acceptance).
- [ ] Pin LauncherProcessTest, WorkerLifecycleTest and reference journal behavior. Add a dependency check that core compiles and runs without runner classes.
- [ ] Register relang-runner in Gradle. Move DurableWorker, concrete stores, runner_journal.proto, publication, scheduler, FileRunner and launch composition together. Move host tests and update classpaths, service metadata, distributions, CI and embedding examples. Keep semantic codecs in core.
- [ ] Implement fenced inbox and outbox commits around the 062 engine. Exercise replacement writers, interrupted sends, stale confirmations and provider deduplication. Retire duplicated transitions. Check compiler, LSP, CLI exit codes and relocated distributions. Record the resulting format inventory for 013.
- [ ] Iterate with `./gradlew :relang-runner:test :relang-core:test :relang-compiler:test :relang-native:runnerTest`. Add the new focused tests to the same run.
- [ ] On demand via `$native`, check relocated standalone and interpreter launches, library ABI, journal recovery and reference runner parity. Record native evidence separately. Require `verifyRelease` for release.
- [ ] Follow [every increment](../../ROADMAP.md#every-increment). Syntax and types stay unchanged, so run parser, diagnostics and editor regressions. Update affected examples, API docs, inventory and both compliance tables with evidence. Run `./gradlew verifyAll` before merge and record revision, outcomes, skips and limitations in [verification](verification.md). Update the dashboard, roadmap and changelog only on verified completion.
