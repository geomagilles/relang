# 088 — Verification

## 2027-01-02 UTC — Focused and fast verification

Implementation `a5b554314ff3ffda4166b26f588bb332940c3a19` from `b6844eb58f0f03da48acc1247f5d57b6651e3238`.
The [pinned scope](README.md) matches the target specification tree.

Before 088 the per-feature tests did not combine child creation, signal
acceptance, provider reconciliation and late replies or replay the fourth
map reply through each queue. The first run failed to parse the test
conditional. The next rejected an unqualified signal in the linked module.
Corrected the fixture to compare with false and use http.Approval.
No production changes were required.

WorkerRecoveryTest compares each stored response, checkpoint and
command with a direct JVM step. Independent review added losses after
a claim and a reservation, a fenced first attempt, a confirmed replacement
and SQL checks for both receipts. WorkerCompetitionTest exercises stale
claims across JVMs. WorkerMapRecoveryTest halts the process after the
fourth admission before acknowledgment and verifies the saved prefix,
four resolutions and total 20 on redelivery. The 12 cases passed with
no skips. See [restart guidance](../../../relang-docs/topics/reference-worker.md#restarting-after-interruption).
Applied [Lemline fixture patterns](../076-worker-boundary/reuse.md) to
the existing ReLang deployment fixtures without importing licensed code.
No new guest syntax, diagnostics, lowering, Language Guide behavior,
editor features, persisted formats or compatibility changes.

## Recovery matrix

Ran `./gradlew :relang-worker:test --tests '*WorkerRecoveryTest' --tests '*WorkerCompetitionTest' --tests '*WorkerMapRecoveryTest' verifyExecutionGraph`.
The [fixture matrix](../../../relang-worker/README.md#reproducing-worker-recovery)
lists the image tags and JDBC, Kafka and AMQP client versions.
Image identities from `docker image inspect` on this host follow.

| Queue and database | Parent and receipts | Publisher competition | Fourth map reply | Image SHA-256 |
| --- | --- | --- | --- | --- |
| SQLite JDBC 3.54.1.0 | Pass | Pass | Pass | Local file |
| PGMQ 1.8.1 on PostgreSQL 17.7 | Pass | Pass | Pass | `f38e323c4817b5aa4116eb74b102279211cd344d81335d5fdfe3d4f0c8034a99` |
| Kafka 4.1.1 with PostgreSQL 17.10 | Pass | Pass | Pass | `0bc1bb2478f45b6cea78864df86acdc11e8df2c5172477819a4d12942cbe5d40` |
| RabbitMQ 4.2.3 with PostgreSQL 17.10 | Pass | Pass | Pass | `e831b3cdc1e6a3abd86bb67a75a54b319f5a2fc4dc3adf68e73417bbd266ef8b` |

Both external brokers used PostgreSQL image
`2203e6282d9e7de7c24d7da234e2a744fb325df366a3fd8ed940e8abbee39527`.
Single-node tests use deterministic clocks, a provider fixture and injected
publication errors. Cluster failover, retention beyond an outage and live
HTTP services are outside these results.

## Standard checks before publication


Ran `./gradlew --no-daemon --continue :relang-worker:test verifyExecutionGraph`
and `./gradlew --no-daemon --continue verifyFast` on macOS arm64 with the Java 21
toolchain, Node 24 and Python 3.13. Aggregate checks used an isolated copy
of indexed inputs excluding unrelated untracked delivery examples.
191 worker tests and 286 JVM conformance cases passed.
All five independent review perspectives cleared. Skill, roadmap,
automation and specification checks passed. Claude review and full
verification pending.

## Native qualification

[Combined qualification passed](#combined-native-results) for 076–088.

## 2027-01-02 UTC — Integrated target

Claude cleared 890c9f67. Its verifyAll passed including all 181 Writerside
pages. The final-stage verifyNative run on that candidate passed the
275 eligible interpreter cases, compiled programs, library, managed and
external runners and 143 Python tests. The isolated test selection excluded
045–047 pending 049. During that run, 048 merged on main. These results
apply only to the earlier candidate.

Integrated 12bc8bfe at 1cdb0383. Kept both worker README sections and
both dashboard records. The specification pin still matches. All five
review perspectives cleared again. Repeated :relang-worker:test
verifyExecutionGraph and verifyFast using the commands above. Passed
193 worker tests, including all 12 matrix cases, 289 JVM conformance
cases, 2590 core, 948 runner, 19 compiler, 387 docs and 63 LSP tests.
Repeat full and eligible native verification after review. Keep the
separate 045–048 native deferral through 049.

## 2027-01-02 UTC — Standard verification

Claude cleared `5aa993ada16a485155598b2c2724ca824a85181b`. Ran
`./gradlew --no-daemon --continue verifyAll` on that revision in the
environment above. All required checks passed including 289 JVM cases,
packaged editors and Writerside. Optional Kotlin configuration and searchable
options tasks skipped. TextMate and native default tests have no sources.
Dedicated tokenization checks passed. Only development records changed after the combined checks.

193 worker tests, 47 IntelliJ tests and 181 Writerside inspections passed. The worker module runs on the JVM.

## Combined native results

On 2027-01-02 UTC, `./gradlew --no-daemon --continue verifyNative`
passed in 42m26s on macOS arm64 with GraalVM CE 25.6.5.1+2.1 and
native-image 25.0.5.1. Production inputs matched reviewed revision
`5aa993ada16a485155598b2c2724ca824a85181b`.

This run covers 076–088. The independent 045–048 native deferral
through 049 remains in effect. To reproduce the eligible selection,
use an isolated copy. Exclude the 14 interpreter fixtures and four
event directories added under conformance since e1182ca7. Use the
test registrations from e1182ca7 in relang-compiler/build.gradle,
CompiledProgramTest.java, recovery.py, CheckReference.java,
CheckEvents.java, CheckManifest.java and relang-python/tests/test_core.py.
The only differences are tests for the held increments. No changes
to production inputs or the repository test selection. The unfiltered
native aggregate remains due with 049.

All 275 eligible interpreter cases passed. NativeInterpreterTest passed
30 cases, compiledProgramTest 43 and nativeBytecodeTest 23 with zero
errors, failures or skips. nativeCompilerTest passed. All 143 selected
Python tests passed. The managed runner reproduced both queued traces.
The external runner passed nine event scenarios and matched JVM steps
in both orders across restart. Verified arm64 artifacts under
`relang-native/build/native/nativeCompile/relang`,
`relang-compiler/build/native/nativeCompile/relangc` and
`relang-native/build/native/stepLibrary/librelang.dylib`.

| Origin | Passed host regression on the revision above |
| --- | --- |
| 076 | Interpreter and standalone execution, compiled steps and shared library loading |
| 077 | JVM and native checkpoint round trips and restored continuations |
| 078 | Managed C queued traces and external runner command correlation |
| 079 | Queued event replay across interpreter restarts |
| 080 | Managed runner recovery after interrupted journal writes |
| 081 | Reference runner comparison of both event orders |
| 082 | External runner restart and duplicate handling |
| 083 | One-event compiled and shared library transitions with queued replies |
| 084 | TimerScenario and timer reopen with explicit inputs |
| 085 | PaymentScenario, HttpScenario and provider reconciliation |
| 086 | SpawnScenario and separate child recovery through raw steps |
| 087 | ApprovalScenario and early signal receipt through the installed wheel |
| 088 | Integrated interpreter, standalone, library, external runner and Python host checks |

The [JVM matrix](#recovery-matrix) exercises the actual worker transports.
The native checks cover the underlying host behavior. There is no native
worker or native database adapter. Child creation still requires an
external scheduler with raw steps. No release qualification was run.
