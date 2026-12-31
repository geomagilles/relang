# 072 — Work plan

[Scope](README.md) · [Evidence](verification.md)

- [x] Define a CLI flag and output stream separate from the result. Consume existing protocol observations in the runner. Do not introduce I/O in core.
- [x] Compare normalized JVM and native traces with deterministic clocks [at 073](../073-state-inspection/verification.md#combined-native-qualification).
- [x] Check disabled tracing, sink failure, cancellation and restart. Document trace gaps and distinguish observation from an authoritative event history.
- [x] Run the [cross-component checks](../../ROADMAP.md#every-increment). Record the tested revision, commands, results, skips and host limitations. Update current examples, the dashboard and both coverage tables on delivery.

## Managed launch and recovery

1. Run `./gradlew :relang-runner:test --tests '*LauncherProcessTest.trace*'`.
   For `await timer(0ms); 42` use `--trace --state-out run.pb`, then also
   `--state-in run.pb`. Expect suspension then 42, normal stdout and JSON
   observations on stderr. Reject tracing a preview, a direct run or a raw step.
   Use LaunchOptions and FileRunner for interpreter and embedded launchers.
2. Run `./gradlew :relang-runner:test --tests '*ExecutionTraceTest'` for worker
   transitions, retries and sink isolation. Observe committed command order
   without changing the engine, persisted bytes, bindings or compatibility rules.
3. Document the flag, command identity and gaps in the CLI reference. There is
   no source syntax, editor, evaluation or lowering change. Check these consumers
   for regressions in verifyFast and verifyAll.
4. Defer native parity to the reviewed candidate of 073 with verifyNative.
   The acceptance cases here use the JVM managed host. No native dependency
   blocks read-only inspection.
