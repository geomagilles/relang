# 097 — Package the durable runtime for the native interpreter

- [ ] Reproduce the [acceptance case](README.md#acceptance) as a failing process test and record the affected hosts.
- [ ] Resolve native SQLite library packaging, driver initialization and filesystem access on supported platforms. Test missing dependencies and unwritable storage without silent fallback or partial execution.
- [ ] Record actual native and JVM processes, exact build identities and separate restart evidence. Test cross-host restoration only where the reviewed contract permits it. Otherwise demonstrate safe refusal.
- [ ] Run the installed native host without broker libraries or services and verify SQLite recovery after restart.
- [ ] Verify discovery of connector metadata, migration resources, coroutine bridges and lifecycle hooks in the installed image. Fail packaging on missing services or accidental remote connector dependencies.
- [ ] Measure cold start, peak memory and image size on the same CLI workloads as 096. Verify the selected bootstrap closes cleanly and keeps read-only commands passive. Reconsider the bootstrap if native discovery, isolation or recovery fails.
- [ ] Compare uninterrupted execution with fresh-process recovery. Record the event order, stored revisions, effect counts and refusal paths. Verify that observation alone makes no progress.
- [ ] Update affected examples, fixtures, help and Writerside references. Follow the [RFC procedure](../../decisions/README.md#snapshot-and-runtime-compatibility-rfcs) before persistence or compatibility changes.
- [ ] Run focused tests, `verifyFast` and `verifyAll`. Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done), including applicable native checks under the delivery timing rules. Explain exclusions and record [results](verification.md).
