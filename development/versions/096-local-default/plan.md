# 096 — Make SQLite the default for JVM script runs

- [ ] Reproduce the [acceptance case](README.md#acceptance) as a failing process test and record the affected hosts.
- [ ] Define option precedence and exit codes. Preserve explicit file checkpoints, binary step mode, module arguments, REPL and debugger behavior. Reject ambiguous combinations before creating state. Cover file names that resemble subcommands.
- [ ] Check all currently runnable script forms against the compiled path. Resolve unsupported execution behaviors before switching the default. Update launcher help, guides, examples, benchmarks, editor launchers and conformance harnesses to use isolated stores.
- [ ] Compare both hosts for the same accepted inputs and prove that the local command exits without draining unrelated work.
- [ ] Assert startup order, bounded demand and shutdown. Drain committed publications, release unfinished claims and close database resources on normal and interrupted exits.
- [ ] Compare the 109 Quarkus command prototype and standalone bootstrap on identical JVM workloads. Measure cold start, peak memory and installed size for help, list, inspect, a short script and resume. Reject background consumers or database mutations on read-only commands. Record the CLI choice and its rationale before switching defaults.
- [ ] Compare uninterrupted execution with fresh-process recovery. Record the event order, stored revisions, effect counts and refusal paths. Verify that observation alone makes no progress.
- [ ] Update affected examples, fixtures, help and Writerside references. Follow the [RFC procedure](../../decisions/README.md#snapshot-and-runtime-compatibility-rfcs) before persistence or compatibility changes.
- [ ] Run focused tests, `verifyFast` and `verifyAll`. Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done), including applicable native checks under the delivery timing rules. Explain exclusions and record [results](verification.md).
