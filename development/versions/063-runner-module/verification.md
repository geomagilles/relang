# 063 — Verification

## 2026-12-29 · Integrated candidate

Local macOS arm64, JDK 21, GraalVM CE 25.6.5.1+2.1. Base `1479f48`.
SHA-256 of the sorted path and content digests for 748 non-ignored inputs outside development and specs
before and after the final fast run was `b1e00cd88b6e2d7aea36feba47160b71b86362dbc5d3f9816f256938898b5f8d`.

- Before extraction, 320 selected core tests passed including launcher, worker lifecycle, engine and golden recovery.
- `./gradlew --continue verifyFast` passed in 2m46s. Gradle executed 15 tasks and reused 30.
  Core 1570, runner 325, LSP 48 and docs 71 JUnit tests, zero failures, errors or skips.
  JVM conformance passed all 150 cases. Graph isolation, installed launcher, TextMate, VS Code client
  and documentation example checks passed. The two structure audits and 28 Python tests passed.
- The initial runner test exposed missing closed-owner timer handling and an obsolete assertion about
  replaying an admitted confirmation. The new first-start test also reproduced a journal rewrite on
  incompatible read before the guard fix. The final run includes both codecs and the fixes.
- InboxCrashTest forces process exit around admission, preparation, replacement and finalization.
  Receipt 13:30, emission 14:00 and recovery 16:00 UTC retain the 15:00 deadline at revision 2.
  It also interrupts policy repair, cancellation, dispatch intent and late evidence after replacement.
  RejectedInputRecoveryTest and QueuedWorkerRecoveryTest exercise parking, retry and acknowledgment
  writes. GoldenRecoveryTest covers both orders yielding 705 with three unique dispatch keys.
  CheckpointJournalTest rejects malformed or unrelated records and synthetic versions 0 and 2.
- See the [encoding inventory](../../../relang-runner/README.md#managed-journal-format) and
  [reviewed amendment](../../decisions/008-unified-execution.md#managed-journal-amendment-for-063).
  The reference runner journal, semantic checkpoint schema, compiled format and C ABI stay unchanged.
  No language, syntax or typing changes. Existing parser, lowering, compiler and editor tests apply.

Hosted checks, PR review, full local verification and native qualification remain pending.
