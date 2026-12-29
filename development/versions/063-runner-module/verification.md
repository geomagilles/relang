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

## Native journal correction

On `ca6faa1`, native recovery rejected the inbox during reflective protobuf traversal.
The initial qualification failed conformance, compiled programs, interpreter and bytecode recovery.
The native interpreter tests included the new regression against the original binary.
Reproduced with `1 + 2;` and protobuf state output. With generated accessors, an isolated
native image saved 3, reopened a JVM-created journal containing a product and a list and passed
all 150 cases with `python3 -B conformance/check.py <probe>`.

The corrected candidate (748 inputs, `77d8344c406a1d6411752446a9838dda36cba8d5b2691e96a46e643a3dff8eba`)
passed `./gradlew --continue verifyFast` in 2m49s with 17 executed tasks, 28 up-to-date,
the same JUnit totals, zero skips or failures and 150 passing JVM cases. Packaged native checks,
full verification and the new hosted review remain pending.

## Evidence and retry review

Native qualification on `566a63b` passed 150 conformance cases, 13 compiled tests and
22 interpreter tests. The aggregate stopped when new review tests appeared after the
main classes had compiled. This run does not qualify the revised implementation.

The review batch covers parked guest events during provider reconciliation, an
interrupted match and a conflicting verdict, rejected first starts, timer replay
and journal size during idle polling. The 60 selected tests passed with no skips.
`./gradlew --continue verifyFast` passed in 2m51s, 15 tasks executed and 30 up-to-date.
750 inputs before and after the run, digest `0fdb5c2acb3762b49413c846347bc0cf6c5e857670081315bff607b9a345d33a`.
Runner 348, core 1570, docs 71, LSP 48, no JUnit failures or skips. JVM conformance 150/150.
Both structural audits and 28 Python tests passed. Full and native checks remain open.

## Publication fence review

`./gradlew --continue verifyNative` passed on `a7a44ad` in 10m05s, 25 tasks executed and
28 up-to-date. All 150 native conformance cases, 13 compiled, 22 interpreter and 15 bytecode
recovery tests passed without skips. The reference runner and native compiler checks passed.

After combining the key lookup and writer fence and protecting a pending withdrawal from
sibling verdicts, the 27 focused tests and `./gradlew --continue verifyFast` passed.
750 inputs, digest `215f5dadb706c6a0be4ddf00dd8b56d37d8640c380d59637b8bd80e8a4f4524a` before and after.
2m49s, 11 tasks executed and 34 up-to-date. Runner 350, core 1570, docs 71, LSP 48,
no JUnit failures or skips and 150 passing JVM cases. Native requalification and full checks pending.

## Deadline race review

`./gradlew --continue verifyNative` passed on `6665164` in 9m30s, 20 tasks executed and
33 up-to-date. All 150 native conformance cases, 13 compiled, 22 interpreter and 15 bytecode
recovery tests passed without skips.

The new sender cases failed on that revision at both 1500 and 2001 after admission at 2000.
After checking the inbox under the writer lock, all 39 tests in WorkerJournalReviewTest and
InboxCrashTest passed, including the opposite order in JSON and protobuf.
`./gradlew --continue verifyFast` passed in 2m47s, 12 tasks executed and 33 up-to-date.
750 inputs, digest `f41909ebb2cdff0f243180c942966728b0c1217559498059135b6fb2a2445146`
before and after. Runner 354, core 1570, docs 71, LSP 48 with no failures or skips.
Native requalification and full checks pending.

## 2026-12-29 · Final candidate

Tested `ed3bd350610f1c0600b3909723533ae38acf3523` on macOS arm64 with the toolchains above.
The 750 inputs retained digest `f41909ebb2cdff0f243180c942966728b0c1217559498059135b6fb2a2445146`
across fast, native and full verification. These results supersede the pending checks above.

- `./gradlew --continue verifyNative` passed in 9m31s (21 tasks executed, 32 up-to-date).
  Native conformance 150/150, compiled 13, interpreter 22 and runner bytecode recovery 15.
  Native compiler, reference runner and library checks passed.
- `./gradlew --continue verifyAll` passed in 2m06s (23 tasks executed, 69 up-to-date).
  JVM conformance 150/150. JUnit core 1570, runner 354, compiler 18, LSP 48,
  IntelliJ 15 and docs 71. No failures, errors or skips across either set of JUnit reports.
  Verified the unpacked and installed VS Code extension, TextMate, module isolation and Writerside.
- GitHub Verification passed and Claude confirmed the deadline fix with no remaining findings.
  Follow-up tracking changes require their own hosted checks. No release qualification.
  The journal covers local atomic replacement and process interruption. External providers
  must honor command identities or supply evidence to reconcile uncertain deliveries.
