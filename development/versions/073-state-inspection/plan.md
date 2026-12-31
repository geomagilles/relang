# 073 — Work plan

[Scope](README.md) · [Evidence](verification.md)

- [ ] Specify the CLI and the supported storage formats. Inspect a consistent committed snapshot without the normal writer-open reconciliation. Document what cannot be inferred.
- [ ] Check the 026 root failure versus a completed value containing a failure. Put distinct sentinel values in the message, payload and nested causes and assert their absence from both output streams.
- [ ] Exercise JSON and Protobuf with fresh processes, an active writer and a prepared event. Assert zero writes and sends with test doubles. Cross-check operation identifiers against 072.
- [ ] Run the [cross-component checks](../../ROADMAP.md#every-increment). Record the tested revision, commands, results, skips and host limitations. Update current examples, the dashboard and both coverage tables on delivery.

## Managed store boundary

1. Run `./gradlew :relang-runner:test --tests '*LauncherProcessTest.inspectState*'`.
   Inspect a pending timer using `--inspect-state run.json` without source
   or a worker. Expect JSON on stdout and exit 0. Reject mixed run, debugger,
   step and inspection options before opening a file. The file launcher owns
   this command. Compiled entry programs and the raw step ABI are excluded.
2. Share committed snapshot validation in CheckpointStore. Exercise
   `*ReadOnlyStoreTest` without reconciliation or lock creation. Never treat a
   pending input as consumed. Compare the active journal generation and report
   concurrent access. Keep the existing persistence and compatibility contract.
3. In `*StateInspectionTest`, compare payload-free status with the worker and
   trace across lifecycle states in fresh processes. No change to grammar,
   typing, lowering, evaluation, source diagnostics or editor protocols.
4. Explain the JSON fields, failure boundary and operational limitations in
   the CLI and recovery references. Run verifyFast and verifyAll including
   shared language cases, editors and Writerside. Run verifyNative on the
   reviewed candidate, including the deferred 072 trace tests.
