# 076 — Verification

## 2027-01-01 UTC — Focused and fast verification

Implementation `768fb60f708e8042ee0de3ef2c2c2505489e31ae` from `d69c36a3cbc5482c2e7c56c29f22286d8a321b98`.
The [pinned scope](README.md) matches the target specification tree.

The initial test task could not resolve the missing module. WorkerEngineTest
now compares direct Core with a fresh process, including a suspended
operand, explicit overdue timer delivery and a wrong module. Independent
review identified missing terminal projection APIs. Reproduced the missing
methods and added panic and detached settlement tests. Graph validation
checks Core isolation. No new syntax, guest semantics, tooling surface,
persisted format or compatibility change. Existing CLI and managed
paths remain in place under RFC 008 and 009. See the [reuse assessment](reuse.md)
and [worker reference](../../../relang-docs/topics/reference-worker.md)
with the existing byte-count trace. No Lemline source was imported.

The first fast attempts failed on a PyPI timeout and Python wheel selection.
Used cached pinned dependencies and selected Python 3.13 explicitly.

Ran `./gradlew --no-daemon --continue :relang-worker:test verifyExecutionGraph`
and `./gradlew --no-daemon --continue verifyFast` on macOS arm64 with the Java 21
toolchain, Node 24 and Python 3.13. Aggregate checks used an isolated copy
of indexed inputs excluding unrelated untracked delivery examples.
3 worker, 2,465 core, 920 runner, 363 documentation, 63 LSP and 73 Python tests passed with 275 JVM conformance cases.
All five independent review perspectives cleared. Skill, roadmap,
automation and specification checks passed. Claude review and full
verification pending.

## Native qualification

076 UNVERIFIED through 088. Run verifyNative on the combined reviewed
candidate to compare Core interpreter and compiled step recovery,
the managed runner, shared library and Python hosts. The worker module
targets the JVM.

## 2027-01-01 UTC — PR #122 review

Added script and named entry compilation, IOException handling and recovery with the original Core build. Checked the overloads and identity guard, reran :relang-docs:checkExamples and cleared the independent documentation recheck.

## 2027-01-01 UTC — Standard verification

Claude cleared `d6d59b530fb8d0c14837f090cac4e91126263b27`. Ran
`./gradlew --no-daemon --continue verifyAll` on that revision in the
environment above. All required checks passed including 275 JVM cases,
packaged editors and Writerside. Optional Kotlin configuration and searchable
options tasks skipped. TextMate and native default tests have no sources.
Dedicated tokenization checks passed. Native execution remains deferred
to 088. Only development records changed afterward.

Writerside passed 181 inspections and IntelliJ passed 43 tests. VS Code
reported a marketplace receipt warning but the installed extension tests passed.
Under RFC 008 the existing managed CLI and file journal stay in the runner.
RFC 009 keeps the combined native library edge unchanged. This JVM adapter
delegates to StepProgram.step and its terminal projections. No amendment
is needed for 076. Revisit ownership before transferring coordination in 083.
Storage, transport, outbox, fencing and scheduling remain planned work.
