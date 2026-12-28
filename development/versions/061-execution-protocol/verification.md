# 061 — Verification

## 2026-12-28 — Focused JVM checks

macOS arm64, JDK 21. Base `3574bf9` plus the 061 protocol, adapters and
tests in this branch. The specification tree matches `3195b86`.
Before adding adapters, ran `./gradlew --continue :relang-core:test --tests '*.StepProgramTest' --tests '*.WorkerLifecycleTest'`.
Both suites passed. Neither entry point previously exposed the common result.

Ran `./gradlew --continue :relang-core:test --tests '*.ExecutionProtocolTest' --tests '*.StepProtocolTest' --tests '*.ManagedProtocolTest' --tests '*.StepProgramTest' --tests '*.WorkerLifecycleTest'`.
The first integrated run passed 91 tests. Independent reviews identified
misattributed events, late confirmations mistaken for expiry, and work
withdrawn in the creating step. During regression development an intermediate
`./gradlew --continue verifyFast` run saw nine failures against the earlier
adapter classes. After recompilation and fixes all 96 focused tests passed
without skips. See `relang-core/build/test-results/test`.

- StepProtocolTest and ManagedProtocolTest observe both orders of
  `conformance/events/queued`. Only 7 creates 700, both yield 705. The
  worker runs JSON and protobuf restart checks. It retains a verified
  receipt across guest failure without publishing speculative work.
- The raw compiled guest error retains a correctable input. The JVM test
  reapplies a replacement at the original time. CheckJournal exercises
  the separate reference host's correction transaction.
- ExecutionProtocolTest models the two resource outcomes. Compatible profile
  replacement and integer enforcement are future work. The managed adapter
  projects validated adjacent snapshots. The compiled adapter has no proof
  of provider delivery, portable receive or timer commands. See the
  [mapping](../../../relang-core/README.md#event-driven-execution).
- No schema, stored invariant, runtime tag, syntax or language diagnostic
  changed. The host journal keeps the accepted reply clock and publication
  records. Managed inputs have no generic durable inbox or event envelope.
  Review any allocation needed for later work before changing persistence.

Full verification, hosted checks and final review remain open.

## 2026-12-28 — Integrated checks before publication

The corrected working tree on `3574bf9` passed `./gradlew --continue verifyFast`
(1,791 core, 69 documentation and 47 LSP JUnit cases without skips, 148 JVM
conformance cases, tokenizer and VS Code client checks). Separate native
qualification via `./gradlew --continue :relang-native:runnerTest` with
GraalVM Community 25.6.5.1 passed CheckJournal including retry and recovery
across processes. JVM and native event transitions matched byte for byte.
Input digest excluding development records and the separately protected
specification tree was `9f6b8fc12281358a8b20182fea46d29f4040198d1205fe8a09b3c3c2b8411a2e`.
The two independent reviews cleared the fixes. Full verification and hosted
review remain pending at publication.

## 2026-12-28 — Review of 329b733

The stored blocker name regenerates a generic description. None of the
three schemas persists an event-specific Blocked diagnostic. The 013 plan
requires allocation review and restart coverage before budget enforcement.
The 061 resource test models that boundary. The reference host test uses
a real blocked named root and describes it in another process.

The logical duplicate projection is a no-op. The current worker throws on
a second confirmation and preserves the file. The 062 plan tracks alignment.
RFC 008 now distinguishes cleanup of existing siblings from new guest work
after guest failure. Withdrawn represents the original sender removing its
proven unsent provisional attempt.

Reran the same five focused suites (100 passed), `./gradlew --continue verifyFast`
(1,795 core, 69 documentation and 47 LSP tests without skips, 148 JVM cases)
and `./gradlew --continue :relang-native:runnerTest` (including CheckReference
description after restart and CheckJournal). All passed on 329b733 plus the
review fixes. Input digest `b2353e5e46b314ef99d0f03c25153887d695fddbb24219ee9adc045c0ea8043b`.
Both independent reviews cleared the fixes. Full verification remains pending.

## 2026-12-28 — Clarifications after 66a2b98

Clarified sibling cleanup, non-invocation evidence and stale withdrawals
in the RFC, acceptance criteria and core README. No implementation or test
inputs changed for the native suite. Repeated `./gradlew --continue verifyFast`,
skill and roadmap audits and 28 Python tests. All passed. Full verification
remains pending on the reviewed candidate.

## 2026-12-28 — API comments after 6b39130

Updated two Javadocs for sender-proven withdrawal. Core source bytes affect
RuntimeIdentity, so repeated `./gradlew --continue verifyFast :relang-native:runnerTest`
with JDK 21 and GraalVM Community 25.6.5.1. Both passed including 148 JVM
cases, native transition parity and journal recovery. Input digest
`6db1a92cd4f41440e05fafcfae7e6b5d3926b038b3d67ba5d1759d0357d7e49d`.
Full verification remains pending.
