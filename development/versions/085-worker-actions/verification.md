# 085 — Verification

## 2027-01-01 UTC — Focused and fast verification

Implementation `2383e506152e83507b1006f4e819be6b1362766d` from `22017e85aec349c6a1b390391bcfe9a8564c716d`.
The [pinned scope](README.md) matches the target specification tree.

WorkerActionTest and ActionRunnerTest cover process death after payment,
duplicate delivery, stale sender fencing, timer winners, policy overflow,
lost replies, exhausted attempts, typed HTTP failure and late receipts.
The initial focused build failed without WorkerActions and then lacked
TruffleObject at compile time. Added the worker implementation and compile-only
Truffle API. Ran :relang-worker:test --tests '*WorkerActionTest'
:relang-runner:test --tests '*ActionRunnerTest' verifyExecutionGraph.
Review led to explicit retirement of historical outcomes, linked policy repair
and post-I/O clock sampling. Focused and complete worker checks passed again.
Backend fixtures used SQLite JDBC 3.54.1.0, PostgreSQL 17, PGMQ 1.8.1, Kafka 4.1.1 and RabbitMQ 4.2.3.

Adapted Lemline request separation and retry scheduling independently
under the [reuse assessment](../076-worker-boundary/reuse.md) and RFC 036.
See [linked actions](../../../relang-docs/topics/reference-worker.md#running-linked-actions),
[runner](../../../relang-runner/README.md) and [worker](../../../relang-worker/README.md).
Host adapters use the existing typed guest bindings, diagnostics and Core steps.
No guest grammar, lowering, editor support or Core snapshot changes.

Ran `./gradlew --no-daemon --continue :relang-worker:test verifyExecutionGraph`
and `./gradlew --no-daemon --continue verifyFast` on macOS arm64 with the Java 21
toolchain, Node 24 and Python 3.13. Aggregate checks used an isolated copy
of indexed inputs excluding unrelated untracked delivery examples.
143 worker tests, 929 runner tests and 278 JVM conformance cases passed.
All five independent review perspectives cleared. Skill, roadmap,
automation and specification checks passed. Claude review and full
verification pending.

## Native qualification

085 UNVERIFIED through 088. Run verifyNative on the combined reviewed
candidate to compare Core interpreter and compiled step recovery,
the managed runner, shared library and Python hosts. The worker module
targets the JVM.

## 2027-01-01 UTC — PR #133 review

Two WorkerActionTest regressions failed before the priority and routing changes and passed afterward. Documented HTTP response fields and command routing. Independent rechecks and verifyFast passed with 144 worker tests.

## 2027-01-02 UTC — Integrated target

Integrated 046 (0a55b210) at 0e1ce518. Only the dashboard required conflict resolution. verifyFast passed with 282 JVM conformance cases, 931 runner tests and 144 worker tests.

## 2027-01-02 UTC — Standard verification

Claude cleared `58a05f4a8cd5b6dda95f01b46a64ae73777f28e6`. Ran
`./gradlew --no-daemon --continue verifyAll` on that revision in the
environment above. All required checks passed including 282 JVM cases,
packaged editors and Writerside. Optional Kotlin configuration and searchable
options tasks skipped. TextMate and native default tests have no sources.
Dedicated tokenization checks passed. Native execution remains deferred
to 088. Only development records changed afterward.

144 worker tests, 931 runner tests, 45 IntelliJ tests and 181 Writerside pages passed.

## 2027-01-02 UTC — PR #133 review

Recorded the reviewed priority, routing and delayed sender rules in RFC 036. These are the behaviors tested at 58a05f4a by priorOutcomeDoesNotBlockResumeAfterFence, misroutedEchoRemainsAvailable and staleSenderCannotConsumeReplacementAttempt.
