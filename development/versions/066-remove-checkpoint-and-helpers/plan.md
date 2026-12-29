# 066 — Remove `checkpoint`, `resolved(value)` and `pending()`

- [ ] Verify 063 and inventory manual checkpoints and helper calls in ReLang sources, embedded programs, benchmarks, shared skills, documentation and tooling. Start with `conformance/handles/race` and `StepProgramTest`. Distinguish runtime methods from source calls.
- [ ] Cover both statement spellings and legal identifier uses. Remove the grammar alternative, type checker visitor, lowering and manual statement execution path. Remove keyword highlighting and completions. Preserve host resume and automatic persistence.
- [ ] Replace manual suspension in examples, debugger scenarios, benchmarks and recovery tests with waits on controlled events. Check live locals and partially evaluated operands before and after restart. Exercise the 063 runner on both sides of commit.
- [ ] Add failing tests for unbound `resolved(1)` and `pending()` with exact spans and positive tests for user-defined functions of the same names. Remove built-in registrations, dispatch and editor entries.
- [ ] Migrate positive cases in place. Drive timers, receives and requests with deterministic events. For already settled handles, complete the operation before the observation under test. Preserve race order, failure paths and partial operand recovery.
- [ ] For compiled steps, await `dispatch("quote", value)` or another named action. Update the action names and payload assertions in `experiments/native-runtime` including quote.re, quote-v2.re, retain.re, consume.re, CheckGraph, CheckReference and CheckVersions. Run `:relang-native:runnerTest` via `$native` and record results separately.
- [ ] Exercise shared cases across applicable modes, the JVM step API and worker, including uninterrupted and fresh-process runs. Check correlation, one event per transition and no duplicate commands.
- [ ] Add a regression check for manual checkpoint statements and removed built-ins in runnable examples and snippets. Verify LSP diagnostics, TextMate and packaged editors. Build docs and run examples.
- [ ] Apply the [Definition of Done](../../../AGENTS.md#definition-of-done), update the inventory and both compliance tables and record verification.
