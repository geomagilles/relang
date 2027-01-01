# 078 — Verification

## 2027-01-01 UTC — Focused and fast verification

Implementation `e5c61ec83079fc1462489be24dcb9579ab4e6fc3` from `f9b79ab3b2b71de0223abcbd8dadfc623a850a11`.
The [pinned scope](README.md) matches the target specification tree.

The initial HandoffTest failed compilation without the delivery API.
TransportContract and MemoryTransportTest exercise duplicate publications,
reordered attempts, shutdown, capacity, redelivery and stale settlement.
EnvelopeTest checks exact bytes, version refusal and 64 MiB limits.
HandoffTest interrupts a fresh JVM after SQLite admission before ack
and replays the frame in a second JVM. The queue is process-local.
The test explicitly republishes the same frame. The database retains
the original receipt and order. 077 is therefore a direct prerequisite.

Independent review led to typed conflict handling in Handoff.admitEvent
and another retry after a stale acknowledgment. Repeated focused and fast
checks passed. See [RFC 029](../../decisions/029-delivery-envelope.md)
for Lemline decisions and the [worker reference](../../../relang-docs/topics/reference-worker.md)
for host integration. No language syntax, editor changes or guest
examples needed. The existing byte count example remains applicable.
No real transport is qualified in this increment.

Ran `./gradlew --no-daemon --continue :relang-worker:test verifyExecutionGraph`
and `./gradlew --no-daemon --continue verifyFast` on macOS arm64 with the Java 21
toolchain, Node 24 and Python 3.13. Aggregate checks used an isolated copy
of indexed inputs excluding unrelated untracked delivery examples.
34 worker tests and 275 JVM conformance cases passed.
All five independent review perspectives cleared. Skill, roadmap,
automation and specification checks passed. Claude review and full
verification pending.

## Native qualification

078 UNVERIFIED through 088. Run verifyNative on the combined reviewed
candidate to compare Core interpreter and compiled step recovery,
the managed runner, shared library and Python hosts. The worker module
targets the JVM.

## 2027-01-01 UTC — PR #124 review

Added restart decoding and exact pending input guidance in the worker reference. Ran :relang-docs:checkExamples successfully. No runtime changes.

## 2027-01-01 UTC — Standard verification

Claude cleared `255d535440d8bfc28775682fe01d3840b0f8105f`. Ran
`./gradlew --no-daemon --continue verifyAll` on that revision in the
environment above. All required checks passed including 275 JVM cases,
packaged editors and Writerside. Optional Kotlin configuration and searchable
options tasks skipped. TextMate and native default tests have no sources.
Dedicated tokenization checks passed. Native execution remains deferred
to 088. Only development records changed afterward.

34 worker tests, 43 IntelliJ tests and 181 Writerside pages passed.
