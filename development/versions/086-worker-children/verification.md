# 086 — Verification

## 2027-01-02 UTC — Focused and fast verification

Implementation `4c2c4e6b1f3013a67bebe38a978402e1765f47a2` from `451d75f8f70fa1c76ced1b13be5a55069689702c`.
The [pinned scope](README.md) matches the target specification tree.

WorkerChildTest and WorkerChildPolicyTest initially failed to compile
without the child API. Repeated :relang-worker:test --tests '*WorkerChild*'
verifyExecutionGraph for restart after child completion, competing workers,
suspending defaults, successful closure, delayed panic, deadline and
manual policy repair. Independent review identified automatic retry
of oversized first child evaluation. A preliminary fix changed two existing
WorkerTransitionTest results. Preserved the existing empty return and
host control handling, stored the diagnostic separately, and verified
that parent cancellation drains both owners. All worker tests passed.
Backend fixtures used SQLite JDBC 3.54.1.0, PostgreSQL 17, PGMQ 1.8.1, Kafka 4.1.1 and RabbitMQ 4.2.3.

Adapted Lemline ParentRepository correlation to the Core identity and
creation fence per RFC 037. See [running a child](../../../relang-docs/topics/reference-worker.md#running-a-child-execution)
and [worker guide](../../../relang-worker/README.md). Existing compiled spawn
semantics, grammar, diagnostics, tooling and Core state codec are unchanged.
No child work runs in the action provider.

Ran `./gradlew --no-daemon --continue :relang-worker:test verifyExecutionGraph`
and `./gradlew --no-daemon --continue verifyFast` on macOS arm64 with the Java 21
toolchain, Node 24 and Python 3.13. Aggregate checks used an isolated copy
of indexed inputs excluding unrelated untracked delivery examples.
161 worker tests and 282 JVM conformance cases passed.
All five independent review perspectives cleared. Skill, roadmap,
automation and specification checks passed. Claude review and full
verification pending.

## Native qualification

086 UNVERIFIED through 088. Run verifyNative on the combined reviewed
candidate to compare Core interpreter and compiled step recovery,
the managed runner, shared library and Python hosts. The worker module
targets the JVM.

## 2027-01-02 UTC — PR #135 review

Added durable diagnostics and documented cancellation and deadline recovery. WorkerChildTest covers unsupported payment, PROGRAM_FAILED, child depth 33 and parent report depth 32. Focused tests, independent recheck and verifyFast passed with 165 worker tests.

## 2027-01-02 UTC — Standard verification

Claude cleared `493637ef6593dc42eff1b2fe3d1db1acca84c196`. Ran
`./gradlew --no-daemon --continue verifyAll` on that revision in the
environment above. All required checks passed including 282 JVM cases,
packaged editors and Writerside. Optional Kotlin configuration and searchable
options tasks skipped. TextMate and native default tests have no sources.
Dedicated tokenization checks passed. Native execution remains deferred
to 088. Only development records changed afterward.

165 worker tests, 45 IntelliJ tests and 181 Writerside pages passed. The preceding 165-test fast run used the implementation published at 493637ef.
