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

## 2026-12-29 — Decision 008 protocol checks

Local macOS arm64, JDK 21, base `5e13349` plus the working changes.
The specification matches the 061 pin. No numbered roadmap audit case is
assigned exclusively to 061. The focused run used `./gradlew --continue
:relang-core:test` with class filters for ExecutionProtocolTest, StepProtocolTest,
ManagedProtocolTest, CommandIdentityTest, EventTimeTest, ProtocolBlockerTest,
StepProgramTest and WorkerLifecycleTest. A missing Gradle binary report
interrupted the first run. Subsequent runs used `-I /private/tmp/relang-061-reports.gradle`
to isolate binary, HTML and XML outputs under `/private/tmp/relang-061-results`.
All 121 focused tests passed after the fix. RunnerIdentityTest ran in the full suite.

| Case | Expected and observed on JVM |
| --- | --- |
| EventTimeTest | Replaying a 14:00 event at 16:00 kept its 15:00 timer. Before the fix both JSON and Protobuf projections accepted an envelope retimed to 16:00. Both now reject it and a foreign execution. Early firing, delayed delivery, overflow and late action diagnostics passed. |
| ManagedProtocolTest | The envelope identifies the execution even on guest failure. Only committed sibling cleanup received command keys. A foreign envelope could neither consume the evidence nor issue cleanup. |
| ProtocolBlockerTest | A timer won while delivery was uncertain. Restart preserved the winner, cancellation remained available and a ready continuation advanced only after the final repair. Numeric and encoding limits are 013 models. |
| CommandIdentityTest and RunnerIdentityTest | Competing starts yielded one claim. Separate executions could reuse an event ID and independent namespaces could share a provider. Ordered commands retained distinct keys across replay and partial acknowledgment. Claim, inbox, outbox and provider storage are in-memory fixtures. |

The [mapping](../../../relang-core/README.md#event-time-and-delivery-identities)
records current transport limitations. First emission time differs from the
pinned machine clock wording as recorded in [008](../../decisions/008-unified-execution.md#time-decision-for-061063).
The common engine belongs to 062 and the managed journal to 063. No changes
to syntax, guest diagnostics, snapshot fields, ABI or provider guarantees.

### Integrated checks on the expanded candidate

Concurrent builds interfered with class and report outputs. After isolated
reruns, a serialized `./gradlew --continue verifyFast --stacktrace` passed
with 1,818 core tests including 123 protocol and lifecycle tests and 44
GoldenRecoveryTest cases. No failures or skips. On GraalVM Community
25.6.5.1, `./gradlew --continue :relang-native:runnerTest` passed again.
Both structure audits and their 28 supporting regression tests passed.
Candidate digest excluding development records and specs
`5c1ea9d3566054145b2b6ef7fadcfb3095018c064bdd43c6708fa64bab589ee0`.
Full verification and review of the expanded scope remain pending.

## 2026-12-29 — Integrated verification

The shared macOS arm64 run of `./gradlew --continue verifyAll` with JDK 21
passed in 4m 23s. The candidate was published during the run as
`11d0f6b286f81e91ff9ee8436488fbbb4871d691`. The 726 input files match
the digest above. The follow-up through `b0aa73d` changed development records only.
Checked the build log and module XML under `build/test-results/test`.
Gradle executed 15 tasks and reused 63 up-to-date results.

| Suite | Passing |
| --- | ---: |
| Core | 1818 |
| Compiler | 18 |
| Language server | 47 |
| IntelliJ | 15 |
| Documentation | 69 |
| JVM conformance | 148 |

No JUnit skips, errors or failures. Both unpacked and installed VS Code
host checks, IntelliJ packaging and Writerside passed. Gradle skipped the
conditional Kotlin configuration error check and three optional searchable
options tasks. Native runner parity and journal recovery passed separately
on matching inputs. No full native or release qualification was requested.
No guest grammar, typing, lowering, diagnostic or editor behavior changed.

Review clarified preparation and recovery for host checkpoint replacements
and added the crash matrix to 063. The model tests do not qualify a durable
inbox. Worker clock reads and duplicate confirmation handling remain in 062.
The §8.1 discrepancy requires separate specification review. No specification
or wire change is included here.

## 2026-12-29 — Additional adapter review after b0aa73d

The full result above applies to the earlier implementation. Reopened
061 to address two Codex findings. Ran `./gradlew --continue :relang-core:test
--tests '*.ManagedProtocolTest'`. Six assertions failed before the fixes
for script and deferred root timestamps and reordered nested signal fields.
All 22 cases then passed. A further malformed nested list reproduced a null
element exception in JSON and protobuf before the adapter rejected it.
All 22 passed again with isolated core outputs. Conflicting values still
fail and an equal duplicate produces no commands.

`./gradlew --continue verifyFast` passed with 1,822 core tests, no failures
or skips. Input digest
`1f2ed8bc7b56d0e81929d998dac770531828e0f5f3b8749ec3188e9708be195e`.
Native parity, full verification and hosted review are pending on this revision.

## 2026-12-29 — Adapter verification before integrating #64

Tested `63e8fea26cd10b581f46441faa0fdb6cad3a2556` on macOS arm64 with JDK 21.
`./gradlew --continue :relang-native:runnerTest` passed on GraalVM Community
25.6.5.1, including byte-identical JVM and native transitions and journal
recovery. After clarifying Start emission in the core README and RFC 008,
ran `./gradlew --continue verifyAll` with the same source, artifacts and
toolchain. The core README is the only change outside development records.
The 726-file digest was stable before and after the full run
(`bcb47fd219dc049ff2ebee93d1da00a6cc4a1829ff02bce1b2a3881458798bec`).

Passed in 2m 18s with 29 executed tasks and 49 up-to-date. The XML reports
show 1,822 core, 18 compiler, 47 LSP, 15 IntelliJ and 69 documentation tests
with no failures, errors or skips. All 148 JVM conformance cases passed.
VS Code unpacked and installed, IntelliJ packaging and host tests, and
Writerside passed with the same four conditional Gradle skips listed above.
The earlier scope limits still apply. The snapshot projection checks
observable times. One clock throughout evaluation belongs to 062.

## 2026-12-29 — Final integration after #64

Merged target `1733230` into the candidate at `3bd8960` and retained
the two Start documentation edits described above. The grammar and
conformance inputs changed. On the same host and toolchains, repeated
`./gradlew --continue verifyFast verifyAll :relang-native:runnerTest`.
All passed in 5m 45s with 48 tasks executed and 36 up-to-date.
The 731-file digest before and after the run was
`19ac4ffc84e2b21c721227479599e19545faae49952522744351735b4d298f1d`.

JUnit XML reported 1,824 core, 18 compiler, 48 LSP, 15 IntelliJ and 71
documentation tests, zero skips or failures. All 150 JVM cases passed.
Both VS Code hosts, IntelliJ packaging, Writerside, byte-identical native
transitions and journal recovery passed. The same four conditional Gradle
tasks were skipped. Scope and limitations above are unchanged.
