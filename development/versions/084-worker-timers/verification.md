# 084 — Verification

## 2027-01-01 UTC — Focused and fast verification

Local pre-rebase implementation `68699147e2a39c3dd541222bd289ba88786ab483` from `3c9a9e7c76e4800e2140a6053423df0eaa205079`.
Published as `ed4ce91d0795d412396610b19bad204b769bb1b7` with identical worker sources.
The [pinned scope](README.md) matches the target specification tree.

WorkerTimerTest began with the missing enqueueDue API. Recover after process
loss, race pollers, roll back admission, reject premature and duplicate
fires and check timer ordering, withdrawal, Tick and overflow. PostgreSQL
startup initially exhausted Docker space. Removing unused test volumes
restored the fixture. WorkerTransitionTest reproduced three failures for
undersized policy starts and cancellation across queued resumes. Reject
unrecoverable starts and malformed controls before dropping blocked work.
Recover previously claimed pure echo outcomes across cancellation.
Adapt Lemline wait scheduling through explicit polling per RFC 035.

See [worker reference](../../../relang-docs/topics/reference-worker.md)
and [module guide](../../../relang-worker/README.md). Host-only scheduling
uses existing Core events. No guest syntax, lowering, state codec, runner
execution semantics or editor surface changed.

Ran `./gradlew --no-daemon --continue :relang-worker:test verifyExecutionGraph`
and `./gradlew --no-daemon --continue verifyFast` on macOS arm64 with the Java 21
toolchain, Node 24 and Python 3.13. Aggregate checks used an isolated copy
of indexed inputs excluding unrelated untracked delivery examples.
131 worker tests and 275 JVM conformance cases passed.
All five independent review perspectives cleared. Skill, roadmap,
automation and specification checks passed. Claude review and full
verification pending.

## Native qualification

084 UNVERIFIED through 088. Run verifyNative on the combined reviewed
candidate to compare Core interpreter and compiled step recovery,
the managed runner, shared library and Python hosts. The worker module
targets the JVM.

## Integration with 045

Rebased before publication onto 46cab935. Repeated verifyFast on
dbc7223f with 278 JVM conformance cases and 131 worker tests passing.
Only dashboard context overlapped. Retain the 045 regression for 088.

## 2027-01-01 UTC — PR #131 review

Verified the pre-rebase parent with git rev-parse and compared worker trees. Documented control rejection and resubmission after repair. :relang-docs:checkExamples passed.

## 2027-01-01 UTC — Standard verification

Claude cleared `171144deddec6ee6414c0c60de3a723a69bcc3cf`. Ran
`./gradlew --no-daemon --continue verifyAll` on that revision in the
environment above. All required checks passed including 278 JVM cases,
packaged editors and Writerside. Optional Kotlin configuration and searchable
options tasks skipped. TextMate and native default tests have no sources.
Dedicated tokenization checks passed. Native execution remains deferred
to 088. Only development records changed afterward.

131 worker tests, 44 IntelliJ tests and 181 Writerside pages passed.

## 2027-01-01 UTC — PR #131 review

Added §9.3 scope and policy evidence. The verifyAll run used SQLite JDBC 3.54.1.0, PostgreSQL 17, PGMQ 1.8.1, Kafka 4.1.1 and RabbitMQ 4.2.3. Timer recovery and poller competition ran on SQLite and PostgreSQL. Record-only changes.
